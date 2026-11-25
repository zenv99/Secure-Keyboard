#!/usr/bin/env python3
"""Capture a clean marketing frame of the empty-field microphone button."""
from __future__ import annotations

import os
import re
import subprocess
import sys
import threading
import time
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "securekeyboard-project" / "ci"))
from emulator_ready import dismiss_anr, select_ime, settle_after_boot  # noqa: E402

CERT = "33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4"
PKG = "app.securekeyboard.keyboard"
OUT = Path("secure-keyboard-real-dictation.png")
FULL = Path("secure-keyboard-full-height.png")


def sh(cmd: str, timeout: int = 60) -> str:
    run = subprocess.run(["adb", "shell", cmd], capture_output=True, text=True, timeout=timeout)
    return ((run.stdout or "") + (run.stderr or "")).replace("\r", "")


def adb(*args: str, timeout: int = 120) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)


def dump_ui() -> str:
    sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true")
    return sh("cat /sdcard/ui.xml 2>/dev/null")


def light_theme_and_demo_bar() -> None:
    sh("cmd uimode night no")
    sh("settings put secure ui_night_mode 1")
    sh("settings put global sysui_demo_allowed 1")
    time.sleep(1)
    for extra in (
        "command enter",
        "command clock -e hhmm 0941",
        "command battery -e plugged false -e level 100",
        "command network -e wifi show -e level 4 -e fully true",
        "command network -e mobile show -e datatype none -e level 4 -e fully true",
        "command notifications -e visible false",
        "command status -e volume hide -e bluetooth hide -e location hide -e alarm hide -e sync hide -e tty hide -e eri hide -e mute hide -e speakerphone hide",
    ):
        sh(f"am broadcast -a com.android.systemui.demo -e {extra}")
    time.sleep(1)


def installed(package: str) -> bool:
    return "package:" in sh(f"pm path {package}")


def install_apk(apk: Path) -> None:
    adb("uninstall", PKG)
    result = adb("install", "-r", "-d", str(apk))
    text = (result.stdout or "") + (result.stderr or "")
    print(text.strip())
    if "Success" not in text:
        raise SystemExit(f"install failed for {apk}")


def install_best(primary: Path, fallback: Path | None) -> Path:
    try:
        install_apk(primary)
        print("INSTALLED", primary)
        return primary
    except SystemExit as exc:
        print(exc)
        if fallback is None or not fallback.is_file():
            raise
        print("FALLBACK", fallback)
        install_apk(fallback)
        print("INSTALLED", fallback)
        return fallback


def set_light_keyboard() -> None:
    """The product defaults to a dark keyboard. The marketing frame uses the light colors."""
    prefs = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="theme_colors">light</string>
    <boolean name="theme_auto_day_night" value="false" />
</map>
"""
    local = Path("/tmp/kb-light-prefs.xml")
    local.write_text(prefs)
    adb("root")
    time.sleep(1)
    pushed = adb("push", str(local), "/data/local/tmp/kb-light-prefs.xml")
    print((pushed.stdout or "") + (pushed.stderr or ""))
    name = f"{PKG}_preferences.xml"
    for root in (f"/data/user_de/0/{PKG}", f"/data/user/0/{PKG}"):
        sh(
            f"if [ -d {root} ]; then mkdir -p {root}/shared_prefs; "
            f"cp /data/local/tmp/kb-light-prefs.xml {root}/shared_prefs/{name}; "
            f"uid=$(stat -c %u {root}); gid=$(stat -c %g {root}); "
            f"chown $uid:$gid {root}/shared_prefs {root}/shared_prefs/{name}; "
            f"chmod 660 {root}/shared_prefs/{name}; fi"
        )
    sh(f"am force-stop {PKG}")
    time.sleep(1)


def enable_keyboard() -> None:
    select_ime(PKG)
    sh("settings put secure show_ime_with_hard_keyboard 1")
    print("IME", sh("settings get secure default_input_method").strip())


def tap_bounds(xml: str, pattern: str) -> bool:
    match = re.search(pattern, xml)
    if not match:
        return False
    left, top, right, bottom = (int(match.group(i)) for i in range(1, 5))
    sh(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
    return True


def tap_text(xml: str, text: str) -> bool:
    escaped = re.escape(text)
    patterns = (
        rf'text="{escaped}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        rf'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*text="{escaped}"',
        rf'content-desc="{escaped}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        rf'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*content-desc="{escaped}"',
    )
    return any(tap_bounds(xml, pattern) for pattern in patterns)


def dismiss_setup_dialogs() -> bool:
    """Clear Chrome or Messages first-run buttons. Leave the page itself alone."""
    xml = dump_ui()
    for label in (
        "Accept & continue",
        "Accept and continue",
        "Use without an account",
        "No thanks",
        "Don't sign in",
        "Skip",
        "Got it",
        "Continue",
        "Don't allow",
        "Not now",
        "Keep Google",
    ):
        if tap_text(xml, label):
            print("DISMISS", label)
            time.sleep(1.0)
            return True
    dismiss_anr()
    return False


def serve_note() -> str:
    """A one-page note the emulator reaches through adb reverse, not a data: URL.

    A data: URL put through `adb shell` is cut at the first '<' or ';', and Chrome
    then stays on the launcher. The page is plain text so the IME is the alphabet.
    """
    root = Path("/tmp/sk-note")
    root.mkdir(exist_ok=True)
    (root / "note.html").write_text(
        "<!DOCTYPE html><html><head><meta name=viewport content='width=device-width,initial-scale=1'></head>"
        "<body style='margin:0;background:#ffffff;font-family:sans-serif'>"
        "<p style='margin:28px 20px 12px;font-size:22px;color:#111'>Note</p>"
        "<input autofocus enterkeyhint='done' inputmode='text' style='display:block;box-sizing:border-box;"
        "width:90%;margin:12px auto;height:140px;font-size:20px;padding:12px'></body></html>"
    )
    handler = lambda *args, **kwargs: SimpleHTTPRequestHandler(*args, directory=str(root), **kwargs)
    server = ThreadingHTTPServer(("127.0.0.1", 8765), handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    reversed_port = adb("reverse", "tcp:8765", "tcp:8765")
    print("REVERSE", ((reversed_port.stdout or "") + (reversed_port.stderr or "")).strip())
    return "http://127.0.0.1:8765/note.html"


def textarea_center(xml: str) -> tuple[int, int] | None:
    """The page textarea, not Chrome's address bar. The bar sits above y=400."""
    boxes: list[tuple[int, int, int, int]] = []
    for pattern in (
        r'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*class="android.widget.EditText"',
    ):
        for match in re.finditer(pattern, xml):
            box = tuple(int(match.group(i)) for i in range(1, 5))
            if box not in boxes:
                boxes.append(box)
    # The address bar sits near the top. The note field is the editor under it.
    below = [box for box in boxes if box[1] >= 180]
    if not below:
        return None
    left, top, right, bottom = max(below, key=lambda box: (box[3] - box[1]) * (box[2] - box[0]))
    return (left + right) // 2, (top + bottom) // 2


def alphabet_on_screen() -> bool:
    """An empty field auto-caps, so the top-left letter is Q (81), not q (113).

    The phone/email layout has neither. The first dumpsys after the window is
    shown often reports height=0, because LatinIME schedules a layout pass and
    returns before it runs. Callers poll.
    """
    report = sh("dumpsys input_method")
    shown = "mInputShown=true" in report
    start = report.find("SK_LAYOUT begin")
    end = report.find("SK_LAYOUT end")
    body = report[start:end] if start >= 0 and end > start else ""
    codes = re.findall(r"key code=(-?\d+)", body)
    letters = "113" in codes or "81" in codes
    print(f"LAYOUT shown={shown} n={len(codes)} letters={letters} head={body[:160]!r}")
    return shown and letters


def wait_alphabet(seconds: float = 10) -> bool:
    """Poll the IME dump only. A UI dump here would hide the keyboard."""
    deadline = time.time() + seconds
    while time.time() < deadline:
        if alphabet_on_screen():
            return True
        time.sleep(1.0)
    return False


def open_chrome_note() -> tuple[str, tuple[int, int]]:
    url = serve_note()
    sh("input keyevent 3")
    time.sleep(0.4)
    dismiss_anr()
    started = sh(f"am start -a android.intent.action.VIEW -d {url} -p com.android.chrome")
    print("OPEN chrome", started.strip().replace("\n", " ")[:300])
    center = (540, 780)
    for _ in range(12):
        time.sleep(1.0)
        if dismiss_setup_dialogs():
            continue
        xml = dump_ui()
        found = textarea_center(xml)
        if found is not None:
            center = found
        # A dump hides the IME. Tap after the dump, then wait until the key faces exist.
        sh(f"input tap {center[0]} {center[1]}")
        if wait_alphabet(10):
            return "com.android.chrome", center
        print("FOCUS chrome page not on the alphabet yet")
    return "com.android.chrome", center


def open_messages_compose() -> tuple[str, tuple[int, int]] | None:
    """Compose to a fictional 555 number. The To field is a phone keyboard; the message field is not."""
    sh("am start -a android.intent.action.SENDTO -d sms:5550100123")
    time.sleep(2.0)
    center: tuple[int, int] | None = None
    for _ in range(10):
        if dismiss_setup_dialogs():
            continue
        xml = dump_ui()
        recipient = "phone number" in xml or "New conversation" in xml
        if recipient and "5550100123" not in xml and "555-010-0123" not in xml:
            tap_text(xml, "Type a name, phone number, or email")
            sh("input text 5550100123")
            time.sleep(1.0)
            continue
        if tap_text(xml, "Send to 5550100123") or tap_text(xml, "Send to 555-010-0123"):
            print("FOCUS opened the thread for 5550100123")
            time.sleep(1.5)
            continue
        found = None
        for pattern in (
            r'resource-id="com.google.android.apps.messaging:id/compose_message_text"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
            r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*resource-id="com.google.android.apps.messaging:id/compose_message_text"',
            r'text="Text message"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
            r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*text="Text message"',
        ):
            match = re.search(pattern, xml)
            if match:
                box = tuple(int(match.group(i)) for i in range(1, 5))
                found = ((box[0] + box[2]) // 2, (box[1] + box[3]) // 2)
                break
        if found is None:
            time.sleep(0.6)
            continue
        center = found
        sh(f"input tap {center[0]} {center[1]}")
        if wait_alphabet(10):
            return "com.google.android.apps.messaging", center
        texts = re.findall(r'text="([^"]{1,40})"', xml)
        print("MESSAGES texts", texts[:12])
    return None


def focus_alphabet_field() -> tuple[str, tuple[int, int]]:
    package, center = open_chrome_note()
    if alphabet_on_screen():
        return package, center
    print("FOCUS chrome missed the alphabet; trying the Messages compose field")
    messages = open_messages_compose()
    if messages is not None:
        return messages
    raise SystemExit("alphabet keyboard did not appear; refusing a phone-layout or launcher shot")


def keyboard_shown() -> bool:
    report = sh("dumpsys input_method")
    return "mInputShown=true" in report and PKG in report


def screencap() -> bytes:
    # Do not dump the UI here. A dump hides the keyboard.
    raw = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=30)
    if raw.returncode != 0 or not raw.stdout.startswith(b"\x89PNG"):
        raise SystemExit(f"screencap failed {raw.returncode} bytes={len(raw.stdout)}")
    return raw.stdout


def capture() -> None:
    light_theme_and_demo_bar()
    time.sleep(0.8)
    OUT.write_bytes(screencap())
    print(f"WROTE {OUT.resolve()} bytes={OUT.stat().st_size}")
    # Same portrait frame, saved again so the full keyboard height is in the artifact.
    time.sleep(0.5)
    FULL.write_bytes(screencap())
    print(f"WROTE {FULL.resolve()} bytes={FULL.stat().st_size}")


def version_of(apk: Path) -> str:
    sdk = Path(os.environ.get("ANDROID_HOME", "/usr/local/lib/android/sdk"))
    aapt = sorted(sdk.glob("build-tools/*/aapt"))
    if not aapt:
        return "unknown"
    badging = subprocess.run([str(aapt[-1]), "dump", "badging", str(apk)], capture_output=True, text=True)
    line = next((row for row in badging.stdout.splitlines() if row.startswith("package:")), "")
    native = next((row for row in badging.stdout.splitlines() if row.startswith("native-code")), "")
    print(line)
    print(native)
    return line


def report_navigation() -> None:
    """Log the real system inset. 0 is 3-button, 2 is gesture."""
    print("NAV_MODE", sh("settings get secure navigation_mode").strip())
    print(sh("dumpsys window windows | grep -E 'mSystemGesturesInsets|mNavigationBarInsets|nav=' | head -20").strip())


def main() -> int:
    global OUT, FULL
    apk = Path(sys.argv[1])
    fallback = Path(sys.argv[2]) if len(sys.argv) > 2 and sys.argv[2] not in ("", "-") else None
    if len(sys.argv) > 3:
        OUT = Path(sys.argv[3])
        FULL = OUT.with_name(OUT.stem + "-full.png")
    if not apk.is_file():
        raise SystemExit(f"missing apk {apk}")
    print("APK", apk)
    version_of(apk)
    settle_after_boot()
    report_navigation()
    light_theme_and_demo_bar()
    chosen = install_best(apk, fallback)
    print("PACKAGE", sh(f"dumpsys package {PKG} | grep -E 'versionCode|versionName' | head -4"))
    print("USING", chosen)
    enable_keyboard()
    # Start the IME once so its data directory exists, then copy the light theme in.
    sh(f"am start -n {PKG}/helium314.keyboard.settings.SettingsActivity")
    time.sleep(1.5)
    set_light_keyboard()
    used, center = focus_alphabet_field()
    # The last confirmation may have followed a UI dump, which hides the IME. Tap again
    # and capture with no dump in between.
    sh(f"input tap {center[0]} {center[1]}")
    if not wait_alphabet(8):
        raise SystemExit("alphabet keyboard was not showing at capture")
    focus = sh("dumpsys window | grep mCurrentFocus")
    print(focus.strip())
    if "isn't responding" in focus.lower():
        dismiss_anr()
        raise SystemExit("anr had focus at capture")
    capture()
    print("FIELD_APP", used)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
