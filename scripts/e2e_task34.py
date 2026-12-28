#!/usr/bin/env python3
"""
Host-driven E2E for TASK 34 on Android emulator with REAL standalone App process,
REAL AccessibilityService, REAL Shizuku server (root daemon) and real Shizuku binder execution.

Model responses are local SSE replay over `adb reverse` (explicitly NOT DeepSeek cloud API).
"""
import json
import os
import re
import sqlite3
import subprocess
import tempfile
import threading
import time
import traceback
import uuid
import xml.etree.ElementTree as ET
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from PIL import Image

ADB = r"D:\Android\Sdk\platform-tools\adb.exe"
SERIAL = "emulator-5554"
PKG = "com.deepseek.android.harness"
SERVICE_COMP = PKG + "/" + PKG + ".phone.HarnessAccessibilityService"
BUTLER_PKG = "com.example.phonebutler"
OUT_DIR = os.path.abspath(os.path.join("screenshots_v2", "task34"))
os.makedirs(OUT_DIR, exist_ok=True)


def adb(*args, timeout=30):
    return subprocess.run([ADB, "-s", SERIAL, *args], capture_output=True, timeout=timeout)


def shell(*args, timeout=30):
    return adb("shell", *args, timeout=timeout).stdout.decode("utf-8", errors="replace")


def logcat(tag):
    return shell("logcat", "-d", "-s", f"{tag}:I", "*:S")


def grab_png(path):
    data = adb("exec-out", "screencap", "-p", timeout=20).stdout
    with open(path, "wb") as f:
        f.write(data)
    return path


def shot(name):
    p = os.path.join(OUT_DIR, name)
    grab_png(p)
    print(f"  [screenshot] {name}", flush=True)
    return p


def blue_approve_rect(png_path, y_max=700):
    im = Image.open(png_path).convert("RGB")
    w, h = im.size
    target = (77, 107, 254)
    rows = {}
    for y in range(80, min(y_max, h), 3):
        xs = []
        for x in range(120, w - 80, 4):
            r, g, b = im.getpixel((x, y))
            if abs(r - target[0]) <= 14 and abs(g - target[1]) <= 14 and abs(b - target[2]) <= 14:
                xs.append(x)
        if len(xs) >= 40:
            rows[y] = (min(xs), max(xs))
    if not rows:
        return None
    ys = sorted(rows)
    y_mid = ys[len(ys) // 2]
    l, r = rows[y_mid]
    return (l, sum(ys) // len(ys), r)


def overlay_buttons():
    tmp = os.path.join(OUT_DIR, "_probe.png")
    grab_png(tmp)
    rect = blue_approve_rect(tmp, 700)
    if not rect:
        return None
    l, y, r = rect
    return ((int(l * 0.46), y), (int((l + r) / 2), y), (int(r + (1080 - r) * 0.52), y))


def dump_ui():
    raw = adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=25).stdout
    text = raw.decode("utf-8", errors="replace")
    idx = text.find("<?xml")
    end = text.rfind("</hierarchy>")
    if idx < 0 or end < 0:
        return []
    root = ET.fromstring(text[idx:end + len("</hierarchy>")])
    return [{
        "text": n.attrib.get("text", ""),
        "desc": n.attrib.get("content-desc", ""),
        "bounds": n.attrib.get("bounds", ""),
    } for n in root.iter("node")]


def center(bounds):
    m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", bounds or "")
    if not m:
        return None
    l, t, r, b = map(int, m.groups())
    return ((l + r) / 2, (t + b) / 2)


def tap_xy(x, y):
    shell("input", "tap", str(int(x)), str(int(y)))


def tap_node(query, exact=False):
    cands = []
    for n in dump_ui():
        t, d = n["text"], n["desc"]
        ok = (t == query or d == query) if exact else (query in t or query in d)
        if ok and center(n["bounds"]):
            cands.append(n)
    if not cands:
        return False
    x, y = center(cands[0]["bounds"])
    tap_xy(x, y)
    time.sleep(0.45)
    return True


def has_text(sub, nodes=None):
    ns = nodes if nodes is not None else dump_ui()
    return any(sub in (n["text"] + " " + n["desc"]) for n in ns)


def wait_until(fn, timeout=20.0, interval=0.4):
    end = time.time() + timeout
    while time.time() < end:
        try:
            if fn():
                return True
        except Exception:
            pass
        time.sleep(interval)
    return False


def top_resumed():
    out = shell("dumpsys", "activity", "activities")
    for ln in out.splitlines():
        if "topResumedActivity" in ln or "mResumedActivity" in ln:
            return ln.strip()
    return ""


def fgs_running():
    out = shell("dumpsys", "activity", "services", PKG)
    return "PhoneActionForegroundService" in out and "isForeground=true" in out


def send_via_intent(text):
    adb("shell", "am", "start", "-n", PKG + "/.ui.MainActivity", "-a", "android.intent.action.VIEW",
        "--es", "debug_submit_text", text)
    time.sleep(0.8)


def fresh_start(base_url, mode, bind_a11y=True):
    shell("am", "force-stop", PKG)
    time.sleep(0.8)
    bridge_config(base_url, clear=True, mode=mode)
    if bind_a11y:
        shell("settings", "put", "secure", "enabled_accessibility_services", SERVICE_COMP)
        shell("settings", "put", "secure", "accessibility_enabled", "1")
    adb("shell", "am", "start", "-n", PKG + "/.ui.MainActivity", "-a", "android.intent.action.MAIN")
    time.sleep(2.5)


# ---------------- SSE replay ----------------

class ReplayState:
    def __init__(self):
        self.lock = threading.Lock()
        self.mode = "idle"
        self.requests = []
        self.flags = {}

    def next_reply(self, body):
        data = json.loads(body.decode("utf-8"))
        msgs = data.get("messages", [])
        names = [t.get("function", {}).get("name") for t in data.get("tools", [])]
        call_names = {}
        for m in msgs:
            if m.get("role") == "assistant" and m.get("tool_calls"):
                for tc in m["tool_calls"]:
                    call_names[tc.get("id")] = (tc.get("function") or {}).get("name")
        last_user_idx, last_user = -1, ""
        for i, m in enumerate(msgs):
            if m.get("role") == "user":
                last_user_idx = i
                last_user = m.get("content", "") if isinstance(m.get("content"), str) else str(m.get("content"))
        # Ordered tool results after last user message: list of (name, toolCallId, content_str)
        results = []
        for m in msgs[last_user_idx + 1:]:
            if m.get("role") == "tool":
                tid = m.get("tool_call_id")
                results.append((call_names.get(tid, ""), tid, m.get("content") or ""))

        with self.lock:
            self.requests.append({"user": last_user, "tools": list(names), "mode": self.mode, "t": time.time()})

        def by_name(tname):
            return [c for (n, _, c) in results if n == tname]

        def rejected_seens():
            for (_, _, c) in results:
                try:
                    j = json.loads(c)
                    if j.get("code") == "APPROVAL_REJECTED" and j.get("approved") is False and len(j) == 2:
                        self.flags["last_rejection_exact"] = True
                        return True
                except Exception:
                    pass
            return False

        if self.mode == "a11y_task":
            assert "read_screen" in names and "tap_xy" in names and "swipe" in names and "open_app" in names, \
                f"expected bound accessibility tools on wire, got {names}"
            self.flags["bound_tools_exposed"] = True
            if not by_name("open_app"):
                return ("tool", "t34_open", "open_app", json.dumps({"app": "设置"}, ensure_ascii=False), "先打开手机「设置」，我会先征求你的允许。")
            if rejected_seens():
                self.flags["rejection_received_in_model"] = True
                return ("plain", None, None, "已按你的拒绝停止本次调整，没有改动任何字体设置；我们可以继续聊别的，或换个方式再试。", None)
            reads = by_name("read_screen")
            if not reads:
                return ("tool", "t34_read", "read_screen", "{}", "已打开设置，接下来读取当前屏幕内容。")
            r0 = json.loads(reads[0])
            if not r0.get("ok"):
                raise RuntimeError("real read_screen failed: " + reads[0][:300])
            self.flags["read_screen_real_ok"] = True
            self.flags["read_screen_pkg"] = r0.get("packageName", "")
            self.flags["read_screen_node_count"] = len(r0.get("nodes", []))
            if not by_name("swipe"):
                return ("tool", "t34_swipe", "swipe",
                        json.dumps({"startX": 540, "startY": 1500, "endX": 540, "endY": 900, "durationMs": 300}),
                        "准备上滑找到字体大小选项，请你确认这次滑动。")
            # swipe executed? should not happen because user rejects swipe
            return ("plain", None, None, "滑动已完成，你可以告诉我是否继续。", None)

        if self.mode == "shizuku_exec":
            # Sub-steps tracked via query markers in user text or results
            if "查询最近任务列表" in last_user:
                res = by_name("shizuku_shell")
                if not res:
                    return ("tool", "t34_q1", "shizuku_shell",
                            json.dumps({"command": "dumpsys activity lru", "timeoutMs": 8000}), "先用 Shell 只读查询系统任务列表。")
                j = json.loads(res[0])
                if not (j.get("ok") and j.get("exitCode") == 0 and j.get("stdout")):
                    raise RuntimeError("real Shizuku LOW shell did not succeed: " + res[0][:300])
                self.flags["shizuku_low_real_ok"] = True
                self.flags["shizuku_low_uid_exit"] = j.get("exitCode")
                return ("plain", None, None, "已通过 Shizuku 成功执行只读命令 dumpsys activity lru，拿到真实系统输出（exitCode=0）。", None)

            if "结束后台管家" in last_user:
                res = by_name("shizuku_shell")
                if not res:
                    return ("tool", "t34_m1", "shizuku_shell",
                            json.dumps({"command": f"am force-stop {BUTLER_PKG}", "timeoutMs": 8000}),
                            "准备结束后台正在运行的手机管家进程，请确认这次命令。")
                j = json.loads(res[0])
                if j.get("code") == "APPROVAL_REJECTED":
                    return ("plain", None, None, "已取消结束进程。", None)
                if not (j.get("ok") and j.get("exitCode") == 0):
                    raise RuntimeError("real Shizuku MEDIUM shell am force-stop failed: " + res[0][:300])
                self.flags["shizuku_medium_real_ok"] = True
                return ("plain", None, None, "已通过 Shizuku 执行 am force-stop 结束后台进程，命令退出码为 0。", None)

            if "清理管家数据" in last_user:
                if rejected_seens():
                    self.flags["high_rejection_exact"] = True
                    return ("plain", None, None, "已按你的拒绝停止：没有执行清空数据命令，应用数据保持不变。你可以继续发消息。", None)
                res = by_name("shizuku_shell")
                if not res:
                    return ("tool", "t34_h1", "shizuku_shell",
                            json.dumps({"command": f"pm clear {BUTLER_PKG}", "timeoutMs": 8000}),
                            "这一步风险较高：会清除手机管家的全部本地数据，请你仔细核对并二次确认。")
                # Should not be reached because user rejects at step 2
                return ("plain", None, None, "命令已执行。", None)

        if self.mode == "shizuku_unauth":
            res = by_name("shizuku_shell")
            if not res:
                return ("tool", "t34_u1", "shizuku_shell",
                        json.dumps({"command": "ls -la /sdcard", "timeoutMs": 5000}), "尝试用 Shizuku 列出存储目录。")
            j = json.loads(res[0])
            if j.get("ok"):
                raise RuntimeError("shizuku shell unexpectedly succeeded in unauthorized phase: " + res[0][:200])
            self.flags["shizuku_unauth_code"] = j.get("code")
            return ("plain", None, None,
                    f"Shizuku 当前不可用（返回 {j.get('code')}），没有执行任何命令。你可以先在设置「手机操控」页授权 Shizuku，或者我现在改走无障碍读屏路径继续操作。", None)

        return ("plain", None, None, "收到。", None)


state = ReplayState()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        kind = state.next_reply(body)
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        try:
            def chunk(delta):
                return ("data: " + json.dumps({"choices": [{"delta": delta}]}, ensure_ascii=False) + "\n\n").encode("utf-8")

            pieces = []
            if kind[0] == "tool":
                _, tid, tname, args, preface = kind
                if preface:
                    for i in range(0, len(preface), 4):
                        pieces.append({"content": preface[i:i + 4]})
                pieces.append({"tool_calls": [{"index": 0, "id": tid, "type": "function", "function": {"name": tname, "arguments": args}}]})
            else:
                text = kind[3]
                for i in range(0, len(text), 4):
                    pieces.append({"content": text[i:i + 4]})
            for p in pieces:
                self.wfile.write(chunk(p))
                self.wfile.flush()
                time.sleep(0.035)
            self.wfile.write(b'data: {"choices":[{"delta":{},"finish_reason":"stop"}]}\n\ndata: [DONE]\n\n')
            self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            pass


server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
PORT = server.server_address[1]
threading.Thread(target=server.serve_forever, daemon=True).start()
subprocess.run([ADB, "-s", SERIAL, "reverse", f"tcp:{PORT}", f"tcp:{PORT}"], check=True, capture_output=True)
GOOD_BASE = f"http://127.0.0.1:{PORT}/v1"
print(f"SSE replay server {GOOD_BASE}", flush=True)


def bridge_config(base_url, clear=True, mode="every_time"):
    req = "req-" + uuid.uuid4().hex[:12]
    shell("logcat", "-c")
    args = [
        "shell", "am", "broadcast", "-f", "0x10000000",
        "-a", PKG + ".debug.CONFIG",
        "-n", PKG + "/.debug.DebugBridgeReceiver",
        "--es", "baseUrlOverride", base_url,
        "--es", "apiKey", "e2e-local-replay-key",
        "--es", "model", "deepseek-flash",
        "--es", "approvalMode", mode,
        "--ez", "thinking", "false",
        "--ez", "phoneCompliance", "true",
        "--ez", "onboardingDone", "true",
        "--ez", "clearSessions", "true" if clear else "false",
        "--es", "debugToken", "task29_local_e2e",
        "--es", "requestId", req,
    ]
    adb(*args)
    if not wait_until(lambda: f"DONE {req}" in logcat("DebugBridge"), timeout=15):
        raise RuntimeError("bridge config timeout")


results = {}


def read_trace_rows():
    tmp = tempfile.mkdtemp(prefix="t34db_")
    for suffix in ("", "-wal", "-shm"):
        b = adb("exec-out", "cat", f"/data/data/{PKG}/databases/agent_harness.db{suffix}").stdout
        if b:
            with open(os.path.join(tmp, "agent_harness.db" + suffix), "wb") as f:
                f.write(b)
    con = sqlite3.connect(os.path.join(tmp, "agent_harness.db"))
    rows = list(con.execute("SELECT name, state, errorCode, substr(COALESCE(resultJson,''),1,200) FROM tool_traces ORDER BY createdAt"))
    con.close()
    return rows


def phase_crossapp_a11y():
    # Ensure Shizuku permission irrelevant here; focus on Accessibility + FGS + overlay approval
    shell("appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
    shell("pm", "enable", PKG + "/.phone.HarnessAccessibilityService")
    shell("settings", "put", "secure", "enabled_accessibility_services", SERVICE_COMP)
    shell("settings", "put", "secure", "accessibility_enabled", "1")
    assert wait_until(lambda: "Bound services:{Service[" in shell("dumpsys", "accessibility"), timeout=20), \
        "AccessibilityService did not bind in system"

    fresh_start(GOOD_BASE, "every_time", bind_a11y=True)

    state.mode = "a11y_task"
    state.flags.clear()
    # Zero uiautomator during entire flow to never disturb AccessibilityService binding!
    send_via_intent("打开设置把字体调大一点")

    # 1) open_app medium overlay approval card appears
    assert wait_until(lambda: overlay_buttons() is not None, timeout=25), "open_app approval overlay card not shown"
    time.sleep(0.6)
    shot("01_medium_approval_overlay_open_app.png")
    # Approve via blue button pixel tap (input tap does NOT disturb AccessibilityService)
    btns = overlay_buttons()
    tap_xy(*btns[1])

    # 2) Settings opens, FGS keeps loop running, read_screen executes automatically while app in background
    assert wait_until(lambda: "com.android.settings" in top_resumed(), timeout=15), "Settings app not foreground after open_app"
    assert wait_until(lambda: state.flags.get("read_screen_real_ok") is True, timeout=30), \
        f"real read_screen did not succeed while background. flags={state.flags}"
    assert fgs_running(), "PhoneActionForegroundService is not foreground while task continues cross-app"
    time.sleep(0.5)
    shot("02_crossapp_settings_read_screen_executed_under_fgs.png")
    print(f"  [verify] read_screen pkg={state.flags.get('read_screen_pkg')} nodes={state.flags.get('read_screen_node_count')} FGS={fgs_running()}", flush=True)

    # 3) swipe approval overlay on top of Settings -> user taps 拒绝
    assert wait_until(lambda: overlay_buttons() is not None, timeout=15), "swipe overlay approval not shown on Settings"
    time.sleep(0.5)
    shot("03_crossapp_swipe_overlay_approval_before_reject.png")
    btns = overlay_buttons()
    tap_xy(*btns[0])  # 拒绝

    # 4) Returns to our App, rejection JSON exact, natural language stop + conversation continues normally
    assert wait_until(lambda: "com.deepseek.android.harness" in top_resumed(), timeout=15), "did not return to app after reject"
    # Let stream finish, then uiautomator is safe to inspect final screen
    time.sleep(5.0)
    shot("04_rejected_stopped_reply_and_idle_input_restored.png")
    assert state.flags.get("rejection_received_in_model") is True, f"model did not receive exact rejection JSON: {state.flags}"
    assert state.flags.get("rejection_received_in_model") and has_text("已按你的拒绝停止"), "stop message not visible"
    assert not fgs_running(), "FGS should be closed after rejection"
    assert state.flags.get("bound_tools_exposed"), "model request did not expose accessibility tools on wire"
    return {k: v for k, v in state.flags.items() if k in (
        "bound_tools_exposed", "read_screen_real_ok", "read_screen_pkg", "read_screen_node_count",
        "rejection_received_in_model", "last_rejection_exact",
    )}


def phase_shizuku_real():
    # Shizuku server must already be running and permission granted via pm grant
    shell("appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
    fresh_start(GOOD_BASE, "sensitive_only", bind_a11y=True)
    # Ensure phonebutler running so MEDIUM force-stop test is observable
    shell("monkey", "-p", BUTLER_PKG, "-c", "android.intent.category.LAUNCHER", "1")
    time.sleep(1.5)
    adb("shell", "am", "start", "-n", PKG + "/.ui.MainActivity", "-a", "android.intent.action.MAIN")
    assert wait_until(lambda: has_text("打开设置") or has_text("直接执行"), timeout=15), "chat page not ready"
    time.sleep(1.0)

    # 1) LOW read-only shell executes automatically in sensitive_only mode via REAL Shizuku
    state.mode = "shizuku_exec"
    state.flags.clear()
    send_via_intent("先用 shell 查询最近任务列表")
    assert wait_until(lambda: state.flags.get("shizuku_low_real_ok") is True, timeout=30), \
        f"real Shizuku LOW shell did not succeed. flags={state.flags}"
    assert wait_until(lambda: has_text("已通过 Shizuku 成功执行"), timeout=15), "assistant reply for LOW shell not visible"
    time.sleep(0.6)
    shot("05_shizuku_real_readonly_shell_executed.png")

    # 2) MEDIUM state change shell: am force-stop with approval card (medium card screenshot)
    send_via_intent("结束后台管家")
    assert wait_until(lambda: has_text("需要你确认后再执行"), timeout=25), "medium shell in-app approval card not shown"
    time.sleep(0.6)
    shot("06_medium_approval_card_shizuku_shell.png")
    assert has_text("am force-stop " + BUTLER_PKG) and has_text("准备做什么"), "medium card missing actual command text"
    assert not has_text("始终允许"), "unexpected always-allow button"
    assert tap_node("允许一次"), "medium card 允许一次 button not tapped"
    assert wait_until(lambda: state.flags.get("shizuku_medium_real_ok") is True, timeout=25), \
        f"MEDIUM shell was not really executed after approval: {state.flags}"
    assert wait_until(lambda: shell("pidof", BUTLER_PKG).strip() == "", timeout=10), \
        "phonebutler process still running after real Shizuku am force-stop"
    assert wait_until(lambda: has_text("命令退出码为 0") or has_text("退出码为 0"), timeout=15), "MEDIUM success reply missing"

    # 3) HIGH risk shell: pm clear -> strong warning + two-step confirm; first tap must NOT execute, then reject
    send_via_intent("清理管家数据")
    assert wait_until(lambda: has_text("高风险操作 · 强警告"), timeout=25), "high risk approval card not shown"
    time.sleep(0.8)
    shot("07_high_risk_approval_card_step1_strong_warning.png")
    assert has_text("pm clear " + BUTLER_PKG) and has_text("高风险保护"), "high card missing actual command or warning"
    # First tap 允许一次 -> enters step 2, still no execution
    assert tap_node("允许一次（高风险第一步）") or tap_node("允许一次", exact=True), "high risk step1 button not found"
    time.sleep(0.8)
    shot("08_high_risk_approval_card_step2_second_confirm.png")
    assert has_text("二次确认（第 2 步"), "did not enter second confirmation step"
    # Check trace state still AWAITING_APPROVAL (not executed after step 1)
    rows = read_trace_rows()
    pm_clear_rows = [r for r in rows if r[0] == "shizuku_shell" and r[1] == "AWAITING_APPROVAL"]
    assert pm_clear_rows, f"trace left AWAITING_APPROVAL after step1? traces={rows}"
    # Reject at step 2 -> exact rejection + conversation continues
    assert tap_node("拒绝", exact=True), "reject button not found on high card"
    assert wait_until(lambda: state.flags.get("high_rejection_exact") is True, timeout=20), \
        "model did not receive exact rejection after high card reject"
    assert wait_until(lambda: has_text("没有执行清空数据命令"), timeout=20), "post-reject assistant message missing"
    time.sleep(0.6)
    shot("09_high_risk_rejected_then_conversation_continues.png")
    return {k: v for k, v in state.flags.items() if k in (
        "shizuku_low_real_ok", "shizuku_low_uid_exit", "shizuku_medium_real_ok",
        "high_rejection_exact", "last_rejection_exact",
    )}


def phase_shizuku_fail_closed_and_recovery():
    # Revoke Shizuku runtime permission AND stop server if still granting via internal cache -> verify structured fail-closed.
    shell("pm", "revoke", PKG, "moe.shizuku.manager.permission.API_V23")
    time.sleep(0.8)
    # Check if binder still grants; if permission revoked properly returns PERMISSION_NOT_GRANTED. Otherwise kill server to test dropped service.
    fresh_start(GOOD_BASE, "sensitive_only", bind_a11y=False)
    state.mode = "shizuku_unauth"
    state.flags.clear()
    send_via_intent("用 Shizuku 查一下存储目录")
    ok = wait_until(lambda: state.flags.get("shizuku_unauth_code") is not None, timeout=30)
    if not ok:
        # Service may still cache grant until restart; kill Shizuku server to force genuine dropped-service fail-closed.
        pids = shell("pidof shizuku_server").strip().split()
        for p in pids:
            if p:
                shell("kill", p)
        time.sleep(1.5)
        fresh_start(GOOD_BASE, "sensitive_only", bind_a11y=False)
        state.flags.clear()
        send_via_intent("用 Shizuku 查一下存储目录")
        assert wait_until(lambda: state.flags.get("shizuku_unauth_code") is not None, timeout=30), \
            "shizuku fail-closed error never returned to model"

    code = state.flags.get("shizuku_unauth_code")
    assert code and code.startswith("SHIZUKU_"), f"expected explicit SHIZUKU_* error code, got {code}"
    assert wait_until(lambda: has_text("没有执行任何命令"), timeout=15), "guidance assistant message missing after Shizuku failure"
    time.sleep(0.8)
    shot("10_shizuku_fail_closed_guidance_and_chat_usable.png")
    return {"fail_closed_code": code}

    # (Restart of Shizuku server happens in caller finally)


phases = {
    "crossapp_a11y": phase_crossapp_a11y,
    "shizuku_real": phase_shizuku_real,
    "shizuku_fail_closed": phase_shizuku_fail_closed_and_recovery,
}

import sys
only = set(sys.argv[1].split(",")) if len(sys.argv) > 1 else set(phases.keys())

for name, fn in phases.items():
    if name not in only:
        continue
    print(f"\n=== PHASE {name} ===", flush=True)
    try:
        details = fn()
        results[name] = {"status": "PASS", "details": details}
        print(f"=== {name} PASS: {details} ===", flush=True)
    except Exception as e:
        traceback.print_exc()
        shot(f"FAIL_{name}.png")
        results[name] = {"status": "FAIL", "error": str(e)}

# Restore Shizuku server & permission cleanly, leave Accessibility bound, non-root later outside script
try:
    lib = shell("ls /data/app/~~*/moe.shizuku.privileged.api-*/lib/x86_64/libshizuku.so").strip().splitlines()[0].strip()
    if lib and not shell("pidof shizuku_server").strip():
        shell("chmod", "755", lib)
        shell(lib, timeout=15)
        time.sleep(2)
    shell("pm", "grant", PKG, "moe.shizuku.manager.permission.API_V23")
    shell("settings", "put", "secure", "enabled_accessibility_services", SERVICE_COMP)
    shell("settings", "put", "secure", "accessibility_enabled", "1")
except Exception as e:
    print("restore warning:", e)

summary = {
    "note": "真实独立 App 进程 + 真实 AccessibilityService + 真实 Shizuku 服务端执行；LLM 决策来自宿主机本地 SSE 回放（非 DeepSeek 云端 API）",
    "versionCode": 15,
    "results": results,
}
open(os.path.join(OUT_DIR, "verification_summary_task34.json"), "w", encoding="utf-8").write(
    json.dumps(summary, ensure_ascii=False, indent=2))
print("\n=== SUMMARY ===")
for k, v in results.items():
    print(k, v["status"], v.get("error", ""))
