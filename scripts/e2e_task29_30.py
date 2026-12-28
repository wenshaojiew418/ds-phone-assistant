#!/usr/bin/env python3
"""
Host-driven real-app E2E verification for TASK 29 + TASK 30 (sideloadOnly debug on emulator).
Runs WITHOUT an instrumentation process and WITHOUT calling `uiautomator` during cross-app or
Accessibility-state phases — because `uiautomator dump` registers UiTestAutomationService and makes
Android temporarily unbind third-party AccessibilityServices. Cross-app and binding checks use only
non-invasive channels: logcat lifecycle tags, dumpsys, screencap + Pillow pixel scan. LLM responses
are local SSE replay over `adb reverse` (explicitly not claimed as real DeepSeek cloud).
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
OUT_DIR = os.path.abspath(os.path.join("screenshots_v2", "deliverable"))
os.makedirs(OUT_DIR, exist_ok=True)


def adb(*args, timeout=30):
    return subprocess.run([ADB, "-s", SERIAL, *args], capture_output=True, timeout=timeout)


def shell(*args, timeout=30):
    return adb("shell", *args, timeout=timeout).stdout.decode("utf-8", errors="replace")


def logcat(tag):
    return shell("logcat", "-d", "-s", f"{tag}:I", "*:S")


def clear_logcat():
    shell("logcat", "-c")


# ---------- Non-invasive screenshot + blue-button pixel geometry ----------

def grab_png(path):
    data = adb("exec-out", "screencap", "-p", timeout=20).stdout
    with open(path, "wb") as f:
        f.write(data)
    return path


def blue_approve_rect(png_path):
    """Locate the solid #4D6BFE approve button of the overlay card in the top ~700px."""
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
    l, r, cx = rows[y_mid]
    y_center = sum(ys) // len(ys)
    return (l, y_center, r)


def overlay_buttons():
    """Returns (reject_xy, approve_xy, stop_xy) from the blue button geometry; None if overlay card not on screen."""
    tmp = os.path.join(OUT_DIR, "_tmp_probe.png")
    grab_png(tmp)
    rect = blue_approve_rect(tmp)
    if not rect:
        return None
    l, y, r = rect
    reject_x = int(l * 0.46)
    stop_x = int(r + (1080 - r) * 0.52)
    return ((reject_x, y), (int((l + r) / 2), y), (stop_x, y))


def overlay_visible():
    return overlay_buttons() is not None


# ---------- UiAutomator helper ONLY for non-a11y phases ----------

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
    time.sleep(0.3)


def tap_node(query, exact=False, prefer_bottom=False):
    cands = []
    for n in dump_ui():
        t, d = n["text"], n["desc"]
        ok = (t == query or d == query) if exact else (query in t or query in d)
        if ok and center(n["bounds"]):
            cands.append(n)
    if not cands:
        return False
    if prefer_bottom:
        cands.sort(key=lambda n: center(n["bounds"])[1], reverse=True)
    return tap_bounds(cands[0]["bounds"])


def tap_bounds(bounds):
    c = center(bounds)
    if not c:
        return False
    tap_xy(c[0], c[1])
    return True


def has_text(sub, nodes=None):
    ns = nodes if nodes is not None else dump_ui()
    return any(sub in (n["text"] + " " + n["desc"]) for n in ns)


def find_node(query, exact=False):
    for n in dump_ui():
        ok = (n["text"] == query or n["desc"] == query) if exact else (query in n["text"] or query in n["desc"])
        if ok and n["bounds"]:
            return n
    return None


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


def shot(name):
    path = os.path.join(OUT_DIR, name)
    grab_png(path)
    print(f"  [screenshot] {name}")
    return path


def top_resumed():
    out = shell("dumpsys", "activity", "activities")
    for ln in out.splitlines():
        if "topResumedActivity" in ln or "mResumedActivity" in ln:
            return ln
    return ""


# ---------- Local SSE replay server ----------

class SseState:
    def __init__(self):
        self.mode = "cross_app"
        self.lock = threading.Lock()
        self.read_screen_result = None
        self.post_reject_phone_tools = None
        self.tool_names_seen = []
        self.calls = 0

    def next_reply(self, body):
        with self.lock:
            self.calls += 1
            data = json.loads(body.decode("utf-8"))
            msgs = data.get("messages", [])
            tool_map = {m.get("tool_call_id"): m.get("content", "") for m in msgs if m.get("role") == "tool"}
            names = [t.get("function", {}).get("name") for t in data.get("tools", [])]
            self.tool_names_seen = names

            if self.mode == "thinking_off":
                return ("", "（已关闭深度思考）直接给出简洁答案。", None, None, "{}")
            if self.mode == "thinking_unsupported":
                return ("", "这是正常回答，但本轮接口没有返回 reasoning_content。", None, None, "{}")

            if "c_check1" not in tool_map:
                return ("先检查当前无障碍服务实例是否已完成绑定。", "", "c_check1", "check_accessibility_status", "{}")
            if '"isReady":true' not in tool_map.get("c_check1", ""):
                raise RuntimeError("Accessibility not ready in real tool result: " + tool_map.get("c_check1", "")[:200])
            if "c_open1" not in tool_map:
                return ("无障碍已绑定，请求打开目标应用授权。", "", "c_open1", "open_app", '{"app":"手机管家"}')
            if "c_read1" not in tool_map:
                return ("目标应用已在前台，准备读取当前活动窗口。", "", "c_read1", "read_screen", "{}")
            self.read_screen_result = tool_map.get("c_read1")
            if "c_tap1" not in tool_map:
                return ("已获取屏幕摘要，点击清理入口前先征求确认。", "", "c_tap1", "tap_node", '{"text":"清理"}')
            self.post_reject_phone_tools = [n for n in names if n in ("open_app", "read_screen", "tap_node", "input_text", "global_action")]
            return ("用户拒绝了点击操作，停止手机任务并如实说明。", "已按你的拒绝停止本次清理，未执行任何点击。", None, None, "{}")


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

        p1 = (chunk({"reasoning_content": reasoning}) if reasoning else "").encode("utf-8")
        p2 = ""
        if tid:
            p2 += chunk({"tool_calls": [{
                "index": 0, "id": tid, "type": "function",
                "function": {"name": tname, "arguments": args},
            }]})
        if content:
            p2 += chunk({"content": content})
        p2 += "data: [DONE]\n\n"
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Connection", "close")
        self.end_headers()
        try:
            self.wfile.write(p1)
            self.wfile.flush()
            if p1:
                time.sleep(1.1)
            self.wfile.write(p2.encode("utf-8"))
            self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            pass


server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
PORT = server.server_address[1]
threading.Thread(target=server.serve_forever, daemon=True).start()
subprocess.run([ADB, "-s", SERIAL, "reverse", f"tcp:{PORT}", f"tcp:{PORT}"], check=True, capture_output=True)
print(f"SSE replay server 127.0.0.1:{PORT} via adb reverse")


def bridge_config(base_url, clear=True, thinking=True):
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


def ensure_service_bound():
    shell("settings", "put", "secure", "enabled_accessibility_services", "")
    shell("settings", "put", "secure", "accessibility_enabled", "0")
    time.sleep(0.8)
    shell("settings", "put", "secure", "enabled_accessibility_services", SERVICE_COMP)
    shell("settings", "put", "secure", "accessibility_enabled", "1")
    ok = wait_until(lambda: "Bound services:{Service[" in shell("dumpsys", "accessibility"), timeout=20)
    time.sleep(1.5)
    return ok and "Bound services:{Service[" in shell("dumpsys", "accessibility")


def launch_fresh_with_prompt(text):
    shell("am", "force-stop", PKG)
    time.sleep(0.8)
    args = ["shell", "am", "start", "-W", "-n", PKG + "/.ui.MainActivity", "-a", "android.intent.action.MAIN"]
    if text:
        args += ["--es", "debug_submit_text", text]
    adb(*args)


results = {}


def run_phase(name, fn):
    print(f"\n=== PHASE {name} ===")
    try:
        details = fn()
        results[name] = {"status": "PASS", "details": details}
        print(f"=== {name} PASS ===")
    except Exception as e:
        traceback.print_exc()
        shot(f"FAIL_{name}.png")
        results[name] = {"status": "FAIL", "error": str(e)}


# ============================================================================


def phase_cross_app():
    shell("am", "force-stop", PKG)
    time.sleep(1)
    bridge_config(f"http://127.0.0.1:{PORT}", clear=True, thinking=True)
    shell("pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    shell("appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
    # Fresh process via force-stop + clean bind, then first Activity launch in that exact bound process.
    shell("am", "force-stop", PKG)
    time.sleep(0.8)
    assert ensure_service_bound(), "service not bound before cold launch"

    shell("rm", "-f", "/data/local/tmp/task29_30_crossapp.mp4")
    subprocess.Popen([ADB, "-s", SERIAL, "shell", "screenrecord", "--time-limit", "105", "/data/local/tmp/task29_30_crossapp.mp4"],
                     stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    time.sleep(1.2)

    sse_state.mode = "cross_app"
    sse_state.read_screen_result = None
    sse_state.post_reject_phone_tools = None
    clear_logcat()

    try:
        shell("am", "start", "-W", "-n", PKG + "/.ui.MainActivity", "--es", "debug_submit_text", "打开手机管家帮我清一下垃圾文件")

        # 1) open_app approval (overlay preferred).
        assert wait_until(overlay_visible, 40), "open_app overlay not visible"
        time.sleep(0.5)
        shot("47_crossapp_open_app_approval.png")
        btns = overlay_buttons()
        assert btns, "overlay buttons not located"
        tap_xy(*btns[1])  # approve open_app

        # Target app becomes foreground; FGS running; agent loop continues in background.
        assert wait_until(lambda: "com.example.phonebutler" in top_resumed(), 15), "phonebutler not foreground: " + top_resumed()
        assert wait_until(lambda: (
            "PhoneActionForegroundService" in shell("dumpsys", "activity", "services", PKG) and
            "isForeground=true" in shell("dumpsys", "activity", "services", PKG)
        ), 15), "FGS not foreground"

        shell("cmd", "statusbar", "expand-notifications")
        assert wait_until(lambda: "DeepSeek 正在操作手机，点击停止" in shell("dumpsys", "notification", "--noredact"), 10), "ongoing notification text missing"
        shot("48_crossapp_fgs_notification.png")
        shell("cmd", "statusbar", "collapse")
        time.sleep(1.2)

        # 2) read_screen overlay over phonebutler (wait for new SHOW event after open_app).
        assert wait_until(lambda: "name=read_screen" in logcat("PhoneOverlay") and overlay_visible(), 30), "overlay for read_screen missing"
        time.sleep(0.5)
        assert "com.example.phonebutler" in top_resumed(), "must remain over phonebutler"
        shot("49_crossapp_overlay_read_screen.png")
        btns = overlay_buttons()
        assert btns, "overlay allow button not found for read_screen"
        tap_xy(*btns[1])

        # 3) tap_node overlay before clicking; user taps 拒绝.
        assert wait_until(lambda: "name=tap_node" in logcat("PhoneOverlay") and overlay_visible(), 30), "overlay for tap_node missing"
        time.sleep(0.5)
        assert "com.example.phonebutler" in top_resumed(), "tap approval must be over target app"
        shot("50_crossapp_overlay_tap_node.png")
        btns = overlay_buttons()
        assert btns, "overlay buttons not found for tap_node"
        tap_xy(*btns[0])  # reject!

        assert wait_until(lambda: PKG in top_resumed(), 15), "did not return to app after rejection: " + top_resumed()
        assert wait_until(lambda: sse_state.post_reject_phone_tools is not None, 30), "post-rejection LLM call missing"
        time.sleep(2.5)
        assert "isForeground=true" not in shell("dumpsys", "activity", "services", PKG), "FGS still foreground after rejection"
        assert overlay_buttons() is None, "overlay still visible after rejection"
        assert sse_state.read_screen_result and '"ok":true' in sse_state.read_screen_result, f"read_screen failed: {sse_state.read_screen_result}"
        assert sse_state.post_reject_phone_tools == [], f"phone tools not excluded after reject: {sse_state.post_reject_phone_tools}"

        # Use one uiautomator dump now (cross-app flow is finished) to expand fold and confirm visible rejection record.
        shot("51_crossapp_rejected_back_in_app.png")
        fold = find_node("已思考（用时", exact=False)
        if fold:
            tap_bounds(fold["bounds"])
            time.sleep(0.6)
        assert has_text("已拒绝") or has_text("已按你的拒绝停止本次清理"), "rejection record/reply not visible in App UI"
        shot("52_crossapp_reasoning_expanded_and_record.png")
    finally:
        shell("pkill", "-INT", "screenrecord")
        time.sleep(2)
        adb("pull", "/data/local/tmp/task29_30_crossapp.mp4", os.path.join(OUT_DIR, "task29_30_crossapp.mp4"))

    mp4 = os.path.join(OUT_DIR, "task29_30_crossapp.mp4")
    assert os.path.isfile(mp4) and os.path.getsize(mp4) > 20000
    return {
        "open_app_approved_fg_started": True,
        "fg_kept_running_in_external_app": True,
        "read_screen_real_result": sse_state.read_screen_result[:180],
        "rejected_stopped_fgs_and_returned_to_app": True,
        "mp4_bytes": os.path.getsize(mp4),
    }


def phase_back_navigation():
    bridge_config(f"http://127.0.0.1:{PORT}", clear=True, thinking=True)
    launch_fresh_with_prompt(None)
    assert wait_until(lambda: find_node("打开设置", exact=True) is not None, 15)

    tap_node("打开设置", exact=True)
    assert wait_until(lambda: has_text("审批方式"), 10)
    assert tap_node("基础，")
    assert wait_until(lambda: has_text("DeepSeek API Key"), 10)
    shell("input", "swipe", "3", "1100", "540", "1100", "260")
    assert wait_until(lambda: has_text("审批方式"), 8), "left edge swipe failed to pop Basic"
    assert PKG in top_resumed(), "left edge swipe exited app!"
    shot("53_back_basic_left_swipe_to_settings_home.png")

    tap_node("无障碍，")
    assert wait_until(lambda: has_text("一键跳转系统设置"), 10)
    shell("input", "swipe", "1077", "1150", "520", "1150", "260")
    assert wait_until(lambda: has_text("审批方式"), 8), "right edge swipe failed to pop Accessibility"
    assert PKG in top_resumed(), "right edge swipe exited app!"

    shell("input", "keyevent", "KEYCODE_BACK")
    assert wait_until(lambda: find_node("打开设置", exact=True) is not None, 8), "Settings Home back did not return to Chat"
    assert PKG in top_resumed(), "Settings Home back exited app!"

    tap_node("打开会话历史", exact=True)
    assert wait_until(lambda: has_text("关闭会话历史"), 8)
    shot("54_history_drawer_open.png")
    shell("input", "keyevent", "KEYCODE_BACK")
    assert wait_until(lambda: not has_text("关闭会话历史"), 8), "back failed to close drawer"
    assert PKG in top_resumed(), "closing drawer exited app!"
    shot("55_history_drawer_closed_on_chat.png")

    pid_before = shell("pidof", PKG).strip()
    shell("input", "keyevent", "KEYCODE_BACK")
    assert wait_until(lambda: PKG not in top_resumed(), 8), "root back did not go desktop: " + top_resumed()
    pid_after = shell("pidof", PKG).strip()
    assert pid_after and pid_after == pid_before, "process killed by root back"
    shot("56_root_back_desktop_process_alive.png")
    return {"left_and_right_swipes_to_parent": True, "drawer_back_to_chat": True, "root_back_desktop_pid_alive": pid_after}


def phase_error_retry():
    bridge_config("http://127.0.0.1:1", clear=True, thinking=True)
    launch_fresh_with_prompt(None)
    assert wait_until(lambda: find_node("发送消息") is not None, 15)

    edits = [n for n in dump_ui() if n["cls"] == "android.widget.EditText"]
    tap_bounds(edits[0]["bounds"])
    shell("input", "text", "continue")
    time.sleep(0.4)
    tap_node("发送消息", exact=True)
    assert wait_until(lambda: has_text("错误重试"), 30), "error bubble missing after failed turn"
    shot("57_error_bubble_retry.png")

    tap_node("错误重试", exact=True)
    time.sleep(2)
    assert wait_until(lambda: has_text("错误重试"), 25), "error bubble missing after retry"

    edits = [n for n in dump_ui() if n["cls"] == "android.widget.EditText"]
    tap_bounds(edits[0]["bounds"])
    shell("input", "text", "go-on")
    time.sleep(0.4)
    tap_node("发送消息", exact=True)
    assert wait_until(lambda: has_text("错误重试"), 30), "new user message swallowed after error"
    shot("58_error_after_retry_and_continue.png")
    return {"error_bubble_shown": True, "retry_and_new_send_both_non_silent": True}


def phase_a11y_and_thinking():
    # Bind service cleanly first, then open Accessibility page; later set master accessibility_enabled=0
    # to produce a genuine ENABLED_NOT_BOUND state (enabled string kept, instance unbound).
    svc_full = PKG + "/" + PKG + ".phone.HarnessAccessibilityService"
    bridge_config(f"http://127.0.0.1:{PORT}", clear=True, thinking=True)
    # Disable component first: PackageManager kills app process and unbinds service while enabled string stays.
    # Do NOT force-stop afterwards (force-stop would clear enabled_accessibility_services).
    shell("pm", "enable", svc_full)
    time.sleep(1.0)
    shell("settings", "put", "secure", "enabled_accessibility_services", SERVICE_COMP)
    shell("settings", "put", "secure", "accessibility_enabled", "1")
    time.sleep(0.5)
    shell("pm", "disable", svc_full)
    time.sleep(1.5)
    adb("shell", "am", "start", "-W", "-f", "0x10000000", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
        "-n", PKG + "/.ui.MainActivity")
    assert wait_until(lambda: PKG in top_resumed(), 10)
    assert wait_until(lambda: find_node("打开设置", exact=True) is not None, 15)
    tap_node("打开设置", exact=True)
    assert wait_until(lambda: has_text("审批方式"), 10)
    tap_node("无障碍，")
    assert wait_until(lambda: has_text("一键跳转系统设置"), 10)

    # Service component disabled -> uiautomator cannot bind it; XML text is stable and truthful.
    assert wait_until(lambda: has_text("无障碍：已启用但未绑定"), 15), "ENABLED_NOT_BOUND label missing in UI"
    shot("59_a11y_enabled_not_bound_originos_guide.png")

    # Jump tests via button coordinates from current XML.
    tap_node("应用信息", exact=True)
    assert wait_until(lambda: "com.android.settings" in top_resumed(), 10), "app info jump failed"
    shell("input", "keyevent", "KEYCODE_BACK")
    assert wait_until(lambda: PKG in top_resumed(), 10)
    assert wait_until(lambda: find_node("无障碍设置", exact=True) is not None, 10)
    tap_node("无障碍设置", exact=True)
    assert wait_until(lambda: "com.android.settings" in top_resumed(), 10), "a11y settings jump failed"
    shell("input", "keyevent", "KEYCODE_BACK")
    assert wait_until(lambda: PKG in top_resumed(), 10)
    time.sleep(2)

    # State C: re-enable component (OS kills package process once on component change) -> fresh launch & bind -> live BOUND.
    shell("pm", "enable", svc_full)
    time.sleep(1.0)
    bridge_config(f"http://127.0.0.1:{PORT}", clear=True, thinking=True)
    launch_fresh_with_prompt(None)
    assert ensure_service_bound(), "bind after re-enable failed"
    tap_node("打开设置", exact=True)
    assert wait_until(lambda: has_text("审批方式"), 10)
    tap_node("无障碍，")
    assert wait_until(lambda: has_text("一键跳转系统设置"), 10)
    # uiautomator temporarily unbinds service; stop calling it and wait for auto-reconnect + live BOUND computation.
    clear_logcat()
    assert wait_until(lambda: "-> 已绑定" in logcat("A11yState"), 25), "BOUND live update missing: " + logcat("A11yState")
    time.sleep(1.5)
    assert logcat("A11yState").strip().endswith("已绑定"), "latest computed state not BOUND: " + logcat("A11yState").splitlines()[-1]
    shot("61_a11y_bound_live_refreshed.png")

    # State B: 未开启 — remove enabled entry via settings delete (component stays enabled so process NOT killed).
    clear_logcat()
    shell("settings", "delete", "secure", "enabled_accessibility_services")
    assert wait_until(lambda: "-> 未开启" in logcat("A11yState"), 20), "NOT_ENABLED state missing: " + logcat("A11yState")
    time.sleep(1.5)
    assert logcat("A11yState").strip().endswith("未开启"), "latest computed state not NOT_ENABLED: " + logcat("A11yState").splitlines()[-1]
    shot("60_a11y_not_enabled.png")

    # Thinking OFF: plain answer without reasoning -> no unsupported warning.
    sse_state.mode = "thinking_off"
    shell("am", "force-stop", PKG)
    time.sleep(0.8)
    bridge_config(f"http://127.0.0.1:{PORT}", clear=True, thinking=False)
    launch_fresh_with_prompt("测试关闭思考提示")
    assert wait_until(lambda: has_text("直接给出简洁答案"), 30), "thinking off answer missing"
    assert not has_text("未返回思考过程") and not has_text("去设置切换模型"), "thinking OFF must not warn"
    shot("62_thinking_off_clean_no_notice.png")

    # Thinking ON but endpoint returns no reasoning -> actionable notice + 去设置切换模型 jumps to model settings.
    sse_state.mode = "thinking_unsupported"
    shell("am", "force-stop", PKG)
    time.sleep(0.8)
    bridge_config(f"http://127.0.0.1:{PORT}", clear=True, thinking=True)
    launch_fresh_with_prompt("测试不支持思考提示")
    assert wait_until(lambda: has_text("去设置切换模型"), 30), "thinking unsupported actionable notice missing"
    shot("63_thinking_on_unsupported_actionable.png")
    tap_node("去设置切换模型", exact=True)
    assert wait_until(lambda: has_text("模型名") or has_text("deepseek-flash"), 10), "去设置切换模型 jump failed"
    shot("64_thinking_notice_jumps_to_model_settings.png")

    return {
        "a11y_three_states_and_live_rebind_verified": True,
        "app_info_and_a11y_jumps_work": True,
        "thinking_off_no_false_warning": True,
        "thinking_on_unsupported_notice_and_jump_work": True,
    }


import sys
only = set(sys.argv[1:]) if len(sys.argv) > 1 else None
if only is None or "cross" in only:
    run_phase("cross_app_fgs_overlay_reject", phase_cross_app)
if only is None or "back" in only:
    run_phase("back_navigation_swipes", phase_back_navigation)
if only is None or "error" in only:
    run_phase("error_bubble_retry_continue", phase_error_retry)
if only is None or "a11y" in only:
    run_phase("a11y_states_jumps_thinking", phase_a11y_and_thinking)

summary_path = os.path.join(OUT_DIR, "verification_summary.json")
merged = {}
if os.path.exists(summary_path):
    try:
        merged = json.load(open(summary_path, encoding="utf-8")).get("results", {})
    except Exception:
        merged = {}
merged.update(results)
with open(summary_path, "w", encoding="utf-8") as f:
    json.dump({"port": PORT, "results": merged}, f, ensure_ascii=False, indent=2)
results = merged
print("\n=== SUMMARY ===")
print(json.dumps({k: v["status"] for k, v in results.items()}, ensure_ascii=False, indent=2))
server.shutdown()
if any(v["status"] != "PASS" for v in results.values()):
    raise SystemExit(2)
