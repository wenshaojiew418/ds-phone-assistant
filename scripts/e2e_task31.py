#!/usr/bin/env python3
"""
Host-driven E2E for TASK 31 (sideloadOnly debug on Android emulator).
Verifies with a REAL standalone app process + real AccessibilityService onServiceConnected binding:
  1) Repro path: clear chat -> send phone-clean task while Accessibility UNBOUND (fails / leaves IN_PROGRESS todo)
     -> user enables Accessibility in system settings -> send "现在开启无障碍了。" -> new turn starts immediately,
     exposes read_screen/tap_node/input_text/global_action on the wire, and executes real read_screen -> visible reply.
  2) Network failure -> visible error bubble with 错误重试 -> tapping 错误重试 after restoring endpoint recovers;
     and a subsequent new user message after another failure also opens a fresh turn and recovers.
  3) Back stack: full-screen left/right edge swipes on settings subpages go to parent (never finish Activity);
     drawer swipe/back closes drawer; root chat back moves task to desktop with process PID still alive.

LLM responses are local SSE replay over `adb reverse` (explicitly NOT real DeepSeek cloud API).
"""
import json
import os
import re
import subprocess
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
OUT_DIR = os.path.abspath(os.path.join("screenshots_v2", "task31"))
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
    print(f"  [screenshot] {name}")
    return p


def blue_approve_rect(png_path):
    im = Image.open(png_path).convert("RGB")
    w, h = im.size
    target = (77, 107, 254)
    rows = {}
    for y in range(150, min(700, h), 3):
        xs = []
        for x in range(120, w - 100, 4):
            r, g, b = im.getpixel((x, y))
            if abs(r - target[0]) <= 14 and abs(g - target[1]) <= 14 and abs(b - target[2]) <= 14:
                xs.append(x)
        if len(xs) >= 45:
            rows[y] = (min(xs), max(xs), sum(xs) // len(xs))
    if not rows:
        return None
    ys = sorted(rows)
    y_mid = ys[len(ys) // 2]
    l, r, _ = rows[y_mid]
    return (l, sum(ys) // len(ys), r)


def overlay_buttons():
    tmp = os.path.join(OUT_DIR, "_probe.png")
    grab_png(tmp)
    rect = blue_approve_rect(tmp)
    if not rect:
        return None
    l, y, r = rect
    reject_x = int(l * 0.46)
    stop_x = int(r + (1080 - r) * 0.52)
    return ((reject_x, y), (int((l + r) / 2), y), (stop_x, y))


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
        "cls": n.attrib.get("class", ""),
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
    time.sleep(0.4)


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
    return True


def has_text(sub, nodes=None):
    ns = nodes if nodes is not None else dump_ui()
    return any(sub in (n["text"] + " " + n["desc"]) for n in ns)


def wait_until(fn, timeout=20.0, interval=0.5):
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


def pid_of_app():
    return shell("pidof", PKG).strip()


def approve_pending(allow_uiautomator_fallback=False):
    """Approve pending overlay approval via blue button pixels; optionally in-app card via uiautomator."""
    deadline = time.time() + 14
    while time.time() < deadline:
        btns = overlay_buttons()
        if btns:
            tap_xy(*btns[1])  # 允许一次
            return "overlay_pixel"
        if allow_uiautomator_fallback and tap_node("允许一次"):
            return "in_app_uiautomator"
        time.sleep(0.4)
    return None


# ---------------- Stateful local SSE replay ----------------

class SseState:
    def __init__(self):
        self.lock = threading.Lock()
        self.requests = []          # each: {"n": int, "user": str, "tools": [...], "turn_tools": {tid: content}}
        self.read_screen_tool_json = None
        self.turn2_first_tools = None
        self.turn2_arrived_at = None
        self.mode = "repro"

    def next_reply(self, body):
        data = json.loads(body.decode("utf-8"))
        msgs = data.get("messages", [])
        names = [t.get("function", {}).get("name") for t in data.get("tools", [])]
        last_user_idx = -1
        last_user = ""
        for i, m in enumerate(msgs):
            if m.get("role") == "user":
                last_user_idx = i
                last_user = m.get("content", "") if isinstance(m.get("content"), str) else str(m.get("content"))
        turn_tool_map = {
            m.get("tool_call_id"): (m.get("content") or "")
            for m in msgs[last_user_idx + 1:] if m.get("role") == "tool" and m.get("tool_call_id")
        }
        with self.lock:
            n = len(self.requests) + 1
            self.requests.append({
                "n": n, "user": last_user, "tools": names, "turn_tools": dict(turn_tool_map),
            })
            if self.mode == "repro":
                if "现在开启无障碍了" in last_user:
                    if self.turn2_first_tools is None:
                        self.turn2_first_tools = list(names)
                        self.turn2_arrived_at = time.time()
                    if "c_t31_read" not in turn_tool_map:
                        return ("已确认无障碍服务完成绑定，直接调用读屏工具。", "", "c_t31_read", "read_screen", "{}")
                    self.read_screen_tool_json = turn_tool_map.get("c_t31_read")
                    if not self.read_screen_tool_json or '"ok":true' not in self.read_screen_tool_json:
                        raise RuntimeError("real read_screen result was not ok:true: " + str(self.read_screen_tool_json)[:240])
                    return ("", "无障碍已连接成功，我已经调用读屏工具读取了当前界面，可以继续帮你清理手机垃圾了。", None, None, "{}")
                # Turn 1 unbound reproduction.
                if "c_t31_todo" not in turn_tool_map:
                    todos = json.dumps({"todos": [
                        {"title": "打开手机管家", "status": "IN_PROGRESS"},
                        {"title": "读取并清理垃圾文件", "status": "PENDING"},
                        {"title": "汇报清理结果", "status": "PENDING"},
                    ]}, ensure_ascii=False)
                    return ("先拆成计划再执行。", "", "c_t31_todo", "todo_write", todos)
                if "c_t31_open" not in turn_tool_map:
                    if "read_screen" in names:
                        raise RuntimeError("unbound turn exposed read_screen in tools: " + str(names))
                    return ("请求打开手机管家。", "", "c_t31_open", "open_app", '{"app":"手机管家"}')
                return ("", "手机管家已打开，但当前无障碍尚未绑定，暂时无法读取屏幕；请开启无障碍后告诉我。", None, None, "{}")

            # Generic chat reply mode for network retry / new-send recovery.
            if "recover again" in last_user or "send again" in last_user:
                return ("", "再次发送新消息也成功恢复。", None, None, "{}")
            return ("", "网络恢复后重试成功，助手正常回复。", None, None, "{}")


sse_state = SseState()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"

    def log_message(self, fmt, *args):
        pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        try:
            reasoning, content, tid, tname, args = sse_state.next_reply(body)
        except Exception as e:
            msg = json.dumps({"error": {"message": str(e)}}).encode("utf-8")
            self.send_response(500)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(msg)))
            self.end_headers()
            self.wfile.write(msg)
            return

        def chunk(delta):
            return "data: " + json.dumps({"choices": [{"delta": delta}]}, ensure_ascii=False) + "\n\n"

        out = (chunk({"reasoning_content": reasoning}) if reasoning else "")
        if tid:
            out += chunk({"tool_calls": [{
                "index": 0, "id": tid, "type": "function",
                "function": {"name": tname, "arguments": args},
            }]})
        if content:
            out += chunk({"content": content})
        out += "data: [DONE]\n\n"
        payload = out.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Connection", "close")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        try:
            self.wfile.write(payload)
            self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            pass


server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
PORT = server.server_address[1]
threading.Thread(target=server.serve_forever, daemon=True).start()
subprocess.run([ADB, "-s", SERIAL, "reverse", f"tcp:{PORT}", f"tcp:{PORT}"], check=True, capture_output=True)
GOOD_BASE = f"http://127.0.0.1:{PORT}/v1"
print(f"SSE replay server {GOOD_BASE} via adb reverse")


def bridge_config(base_url, clear=True, thinking=False):
    req = "req-" + uuid.uuid4().hex[:12]
    shell("logcat", "-c")
    args = [
        "shell", "am", "broadcast", "-f", "0x10000000",
        "-a", PKG + ".debug.CONFIG",
        "-n", PKG + "/.debug.DebugBridgeReceiver",
        "--es", "baseUrlOverride", base_url,
        "--es", "apiKey", "e2e-local-replay-key",
        "--es", "model", "deepseek-flash",
        "--es", "approvalMode", "every_time",
        "--ez", "thinking", "true" if thinking else "false",
        "--ez", "phoneCompliance", "true",
        "--ez", "onboardingDone", "true",
        "--ez", "clearSessions", "true" if clear else "false",
        "--es", "debugToken", "task29_local_e2e",
        "--es", "requestId", req,
    ]
    adb(*args)
    if not wait_until(lambda: f"DONE {req}" in logcat("DebugBridge"), timeout=15):
        raise RuntimeError("bridge config timeout: " + logcat("DebugBridge"))


results = {}


def db_todo_statuses():
    import sqlite3, tempfile
    tmp = tempfile.mkdtemp(prefix="t31todo_")
    for suffix in ("", "-wal", "-shm"):
        data = adb("exec-out", "cat", f"/data/data/{PKG}/databases/agent_harness.db{suffix}").stdout
        with open(os.path.join(tmp, "agent_harness.db" + suffix), "wb") as f:
            f.write(data)
    try:
        con = sqlite3.connect(os.path.join(tmp, "agent_harness.db"))
        return [r[0] for r in con.execute("SELECT status FROM todos ORDER BY stepIndex")]
    except Exception:
        return []


def dump_traces_debug():
    import sqlite3, tempfile
    tmp = tempfile.mkdtemp(prefix="t31db_")
    for suffix in ("", "-wal", "-shm"):
        data = adb("exec-out", "cat", f"/data/data/{PKG}/databases/agent_harness.db{suffix}").stdout
        with open(os.path.join(tmp, "agent_harness.db" + suffix), "wb") as f:
            f.write(data)
    try:
        con = sqlite3.connect(os.path.join(tmp, "agent_harness.db"))
        for row in con.execute("SELECT name, state, errorCode, substr(COALESCE(resultJson,''),1,220) FROM tool_traces ORDER BY createdAt"):
            print("  [trace]", row)
        for row in con.execute("SELECT title, status FROM todos"):
            print("  [todo]", row)
    except Exception as e:
        print("  [db debug error]", e)


def run_phase(name, fn):
    print(f"\n=== PHASE {name} ===")
    try:
        details = fn()
        results[name] = {"status": "PASS", "details": details}
        print(f"=== {name} PASS ===")
    except Exception as e:
        traceback.print_exc()
        dump_traces_debug()
        shot(f"FAIL_{name}.png")
        results[name] = {"status": "FAIL", "error": str(e)}


# ---------------- Phase 1: exact repro path ----------------

def phase_repro_a11y_enable():
    shell("settings", "delete", "secure", "enabled_accessibility_services")
    shell("settings", "put", "secure", "accessibility_enabled", "0")
    shell("appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
    shell("am", "force-stop", PKG)
    time.sleep(0.8)
    sse_state.mode = "repro"
    sse_state.requests.clear()
    sse_state.turn2_first_tools = None
    sse_state.read_screen_tool_json = None
    bridge_config(GOOD_BASE, clear=True, thinking=False)

    # Fresh launch WITHOUT pre-supplied prompt; send Turn 1 via real debug hook on cold start.
    adb("shell", "am", "start", "-W", "-n", PKG + "/.ui.MainActivity",
        "-a", "android.intent.action.MAIN", "--es", "debug_submit_text", "打开手机管家帮我清垃圾")
    assert wait_until(lambda: "bound=false" in logcat("A11yState"), timeout=20), \
        "expected live A11yState log bound=false in turn 1, got: " + logcat("A11yState")[-400:]

    # Turn 1: todo_write (auto) -> open_app approval -> real app launch -> text explains unbound, todo stuck IN_PROGRESS.
    t0 = time.time()
    approved_open = approve_pending(allow_uiautomator_fallback=True)
    assert approved_open, "open_app approval card never appeared"
    print(f"  open_app approved via {approved_open} at +{time.time() - t0:.1f}s")

    # Turn 1 finishes in background after open_app launches 手机管家 (FGS keeps it alive). Wait via SSE server.
    assert wait_until(lambda: len([r for r in sse_state.requests if "手机管家" in r["user"] and "c_t31_open" in r["turn_tools"]]) >= 1,
                      timeout=25), "turn 1 follow-up LLM request after open_app never arrived"
    # Bring our app back to foreground on the EXISTING activity (singleTop) to verify leftover bubble + Todo 进行中.
    adb("shell", "am", "start", "-n", PKG + "/.ui.MainActivity", "-a", "android.intent.action.MAIN")
    assert wait_until(lambda: has_text("暂时无法读取屏幕") or has_text("手机管家已打开"),
                      timeout=20), "turn 1 unbound assistant message missing on returning to our app"
    has_progress_todo = False
    if wait_until(lambda: has_text("任务进度 0/3"), timeout=6):
        if tap_node("任务进度"):
            time.sleep(0.5)
        # Turn ended normally on unbound failure: todos must be 0/3 incomplete (not DONE, not phantom-running).
        has_progress_todo = has_text("任务进度 0/3") and (len(db_todo_statuses()) == 3) and ("DONE" not in db_todo_statuses())
        idle_in_progress = db_todo_statuses().count("IN_PROGRESS")
    else:
        idle_in_progress = -1
        has_progress_todo = ("IN_PROGRESS" in db_todo_statuses() or len(db_todo_statuses()) == 3)
    shot("68_task31_turn1_unbound_todo_0of3_leftover_before_enable.png")
    print(f"  turn 1 leftover 0/3 unfinished plan before enabling a11y: {has_progress_todo}, idle IN_PROGRESS count={idle_in_progress}")
    assert has_progress_todo, "expected 0/3 unfinished todo plan leftover state from turn 1"
    unbound_reqs = [r for r in sse_state.requests if "read_screen" not in r["tools"]]
    assert unbound_reqs, "expected unbound LLM requests without read_screen tool"

    # User enables Accessibility in system settings AFTER all uiautomator checks (zero uiautomator during binding!).
    shell("settings", "put", "secure", "enabled_accessibility_services", SERVICE_COMP)
    shell("settings", "put", "secure", "accessibility_enabled", "1")
    assert wait_until(lambda: "Bound services:{Service[" in shell("dumpsys", "accessibility"), timeout=20), \
        "system accessibility service did not bind"
    assert wait_until(lambda: "bound=true" in logcat("A11yState"), timeout=20), \
        "ViewModel/refreshLocalAndPhoneTools did not detect onServiceConnected binding: " + logcat("A11yState")[-400:]
    time.sleep(1.0)

    # Send "现在开启无障碍了。" without killing process.
    send_t = time.time()
    adb("shell", "am", "start", "-n", PKG + "/.ui.MainActivity",
        "-a", "android.intent.action.MAIN", "--es", "debug_submit_text", "现在开启无障碍了。")

    # Approve read_screen overlay card via pixel tap (zero uiautomator interference with binding).
    btns_ok = False
    for _ in range(30):
        btns = overlay_buttons()
        if btns:
            shot("69_task31_read_screen_overlay_approval.png")
            tap_xy(*btns[1])
            btns_ok = True
            break
        time.sleep(0.3)
    assert btns_ok, "read_screen approval overlay card never appeared on bound turn"
    print(f"  read_screen overlay approved at +{time.time() - send_t:.2f}s after send")

    # Turn 2 LLM gets real read_screen ok:true and replies visible text. Avoid uiautomator until read_screen executed.
    assert wait_until(lambda: sse_state.read_screen_tool_json is not None, timeout=25), \
        "read_screen tool result never reached LLM: " + str(sse_state.requests[-1:])
    assert sse_state.turn2_first_tools is not None
    assert all(t in sse_state.turn2_first_tools for t in ["read_screen", "tap_node", "input_text", "global_action"]), \
        "turn 2 first LLM request missing reloaded tools: " + str(sse_state.turn2_first_tools)
    assert sse_state.turn2_arrived_at - send_t < 15.0

    # Now read_screen has already run; safe to inspect Compose tree via uiautomator for UI bubble/todo assertions.
    ok_ui = wait_until(lambda: has_text("无障碍已连接成功"), timeout=20)
    assert ok_ui, "UI final assistant reply missing"
    if tap_node("任务进度"):
        time.sleep(0.4)
    assert "IN_PROGRESS" not in db_todo_statuses(), f"DB todo still IN_PROGRESS: {db_todo_statuses()}"
    assert not has_text("进行中"), "expanded TodoPanel still shows 进行中"
    assert not has_text("错误重试"), "unexpected error bubble after successful bound turn"
    assert not has_text("未返回思考") and not has_text("未返回思考内容"), "thinking OFF must not show reasoning notice"
    shot("70_task31_a11y_enabled_new_turn_read_screen_done.png")

    read_result = json.loads(sse_state.read_screen_tool_json)
    return {
        "turn1_leftover_0of3_plan_before_enable": has_progress_todo,
        "turn2_arrived_seconds_after_send": round(sse_state.turn2_arrived_at - send_t, 2),
        "turn2_first_request_tools": sse_state.turn2_first_tools,
        "read_screen_executed_ok": read_result.get("ok"),
        "read_screen_package": read_result.get("packageName"),
        "final_reply_visible": True,
        "todo_not_stuck_in_progress": True,
        "thinking_off_no_notice": True,
        "mode": "local SSE replay (real app process + real AccessibilityService binding & read_screen)",
    }


# ---------------- Phase 2: network failure -> bubble + retry -> new send ----------------

def type_and_send(ascii_text):
    # Tap chat input EditText via uiautomator, type ASCII, tap 发送消息 button.
    for n in dump_ui():
        if "EditText" in n["cls"]:
            x, y = center(n["bounds"])
            tap_xy(x, y)
            break
    shell("input", "text", ascii_text.replace(" ", "%s"))
    time.sleep(0.4)
    assert tap_node("发送消息"), "send button not found"
    time.sleep(0.3)


def phase_network_retry_and_new_send():
    bridge_config("http://127.0.0.1:1", clear=True, thinking=False)
    shell("am", "force-stop", PKG)
    time.sleep(0.6)
    adb("shell", "am", "start", "-W", "-n", PKG + "/.ui.MainActivity")
    time.sleep(2.0)
    type_and_send("networkfail")
    assert wait_until(lambda: has_text("错误重试"), timeout=20), "network failure did not render 错误重试 bubble"
    shot("71_task31_network_error_bubble_retry.png")

    # Restore endpoint WITHOUT killing app or clearing sessions; tap 错误重试 button.
    sse_state.mode = "recover"
    bridge_config(GOOD_BASE, clear=False, thinking=False)
    assert tap_node("错误重试"), "could not click 错误重试"
    assert wait_until(lambda: has_text("网络恢复后重试成功，助手正常回复"), timeout=20), \
        "retry button did not recover turn after endpoint restored"
    shot("72_task31_retry_recovered_assistant_reply.png")

    # Another network failure, then sending a BRAND-NEW user message recovers on a fresh turn.
    bridge_config("http://127.0.0.1:1", clear=False, thinking=False)
    type_and_send("secondnetfail")
    assert wait_until(lambda: has_text("错误重试"), timeout=20), "second network failure missing error bubble"
    bridge_config(GOOD_BASE, clear=False, thinking=False)
    type_and_send("send again")
    assert wait_until(lambda: has_text("再次发送新消息也成功恢复"), timeout=20), \
        "new user message after network failure did not recover"
    shot("73_task31_new_message_after_error_recovers.png")
    return {
        "error_bubble_retry_shown": True,
        "retry_button_recovered": True,
        "new_message_after_failure_recovered": True,
    }


# ---------------- Phase 3: full-screen edge swipes back stack ----------------

def phase_back_swipes():
    # Start from Chat.
    adb("shell", "am", "start", "-n", PKG + "/.ui.MainActivity", "-a", "android.intent.action.MAIN")
    time.sleep(1.5)
    pid_before = pid_of_app()
    assert pid_before, "app pid missing before back tests"

    assert tap_node("打开设置"), "could not open settings"
    assert wait_until(lambda: has_text("设置会自动保存"), timeout=10)
    shot("74_task31_settings_home.png")

    # Open 基础 (Basic settings) subpage, left-edge swipe -> back to Settings Home (not exit).
    assert tap_node("基础，"), "could not open Basic settings row"
    assert wait_until(lambda: not has_text("设置会自动保存"), timeout=8)
    shot("75_task31_basic_subpage_before_swipe.png")
    shell("input", "swipe", "2", "1000", "520", "1000", "220")
    assert wait_until(lambda: has_text("设置会自动保存"), timeout=8), \
        "left edge swipe on Basic did not return to Settings Home (or exited): " + top_resumed()
    assert PID == pid_before if (PID := pid_of_app()) else False

    # Settings Home left-edge swipe -> back to Chat (not desktop / not finish).
    shell("input", "swipe", "2", "1000", "520", "1000", "220")
    assert wait_until(lambda: has_text("打开设置") or has_text("发送消息") or has_text("新对话") or tap_any_chat_marker(), timeout=8) or \
        has_text("网络恢复后重试成功") or has_text("无障碍已连接成功"), "settings home left swipe did not return to chat"
    assert "com.deepseek.android.harness" in top_resumed(), f"left swipe exited app to: {top_resumed()}"
    assert pid_of_app() == pid_before, "PID changed (process killed)"
    shot("76_task31_left_swipe_to_chat_alive.png")

    # Open 无障碍 subpage, RIGHT edge swipe -> back to Settings Home.
    assert tap_node("打开设置"), "reopen settings failed"
    assert wait_until(lambda: has_text("设置会自动保存"), timeout=8)
    assert tap_node("无障碍，"), "open 无障碍 row failed"
    time.sleep(1.0)
    shell("input", "swipe", "1077", "1000", "560", "1000", "220")
    assert wait_until(lambda: has_text("设置会自动保存"), timeout=8), \
        "right edge swipe on Accessibility subpage did not return to Settings Home: " + top_resumed()
    shot("77_task31_right_swipe_subpage_to_settings_home.png")

    # System BACK from Settings Home -> Chat; then root chat BACK -> desktop with process still alive.
    shell("input", "keyevent", "KEYCODE_BACK")
    assert wait_until(lambda: has_text("打开设置") or "com.deepseek.android.harness/.ui.MainActivity" in top_resumed(), timeout=8)
    assert "com.deepseek.android.harness" in top_resumed()
    shell("input", "keyevent", "KEYCODE_BACK")
    time.sleep(1.2)
    assert "com.deepseek.android.harness" not in top_resumed(), "root chat back did not move to desktop: " + top_resumed()
    assert pid_of_app() == pid_before, "root chat back killed process PID"

    # Bring app back via recents/launcher intent and verify process not recreated.
    adb("shell", "am", "start", "-n", PKG + "/.ui.MainActivity", "-a", "android.intent.action.MAIN")
    assert wait_until(lambda: "com.deepseek.android.harness" in top_resumed(), timeout=10)
    assert pid_of_app() == pid_before, "app was recreated on returning from desktop"
    return {
        "basic_left_swipe_to_parent_not_exit": True,
        "settings_home_left_swipe_to_chat": True,
        "accessibility_right_swipe_to_parent": True,
        "root_back_to_desktop_pid_alive": pid_before,
    }


def tap_any_chat_marker():
    return has_text("发送消息") or has_text("打开设置")


import sys
only = set(sys.argv[1:]) if len(sys.argv) > 1 else None

rec_proc = None
try:
    if only is None or "all_video" in only:
        shell("rm", "-f", "/data/local/tmp/task31_e2e.mp4")
        rec_proc = subprocess.Popen(
            [ADB, "-s", SERIAL, "shell", "screenrecord", "--time-limit", "170", "/data/local/tmp/task31_e2e.mp4"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
        time.sleep(1.0)

    if only is None or "repro" in only:
        run_phase("repro_a11y_enable_then_read", phase_repro_a11y_enable)
    if only is None or "net" in only:
        run_phase("network_error_retry_and_new_send", phase_network_retry_and_new_send)
    if only is None or "back" in only:
        run_phase("fullscreen_edge_swipe_back_stack", phase_back_swipes)
finally:
    if rec_proc is not None:
        try:
            shell("pkill", "-INT", "screenrecord")
            time.sleep(2.0)
            subprocess.run([ADB, "-s", SERIAL, "pull", "/data/local/tmp/task31_e2e.mp4",
                            os.path.join(OUT_DIR, "task31_e2e.mp4")], capture_output=True, timeout=30)
        except Exception as e:
            print("video pull warning:", e)

summary_path = os.path.join(OUT_DIR, "verification_summary_task31.json")
# Merge with existing summary if running subset.
merged_results = {}
if os.path.isfile(summary_path):
    try:
        with open(summary_path, encoding="utf-8") as f:
            merged_results = json.load(f).get("results", {})
    except Exception:
        pass
merged_results.update(results)
summary = {
    "port": PORT,
    "llm_source": "LOCAL SSE REPLAY (NOT real DeepSeek cloud — cloud API still BLOCKED without valid key)",
    "results": merged_results,
}
with open(summary_path, "w", encoding="utf-8") as f:
    json.dump(summary, f, ensure_ascii=False, indent=2)
print("\n=== SUMMARY ===")
print(json.dumps({k: v["status"] for k, v in merged_results.items()}, ensure_ascii=False, indent=2))
if any(v["status"] != "PASS" for v in merged_results.values()):
    raise SystemExit(2)
