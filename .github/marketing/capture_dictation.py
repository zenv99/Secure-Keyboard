#!/usr/bin/env python3
"""Capture a clean marketing frame of the empty-field microphone button."""
from __future__ import annotations

import os
import re
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "securekeyboard-project" / "ci"))
from emulator_ready import dismiss_anr, select_ime, settle_after_boot, wait_for_keyboard  # noqa: E402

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


def open_empty_field() -> str:
    """Prefer a stock compose box. Fall back to a new contact name, which is empty."""
    messaging = (
        "com.google.android.apps.messaging",
        "com.android.messaging",
    )
    for package in messaging:
        if installed(package):
            sh("input keyevent 3")
            time.sleep(1)
            dismiss_anr()
            started = sh(
                "am start -a android.intent.action.SENDTO -d 'sms:' "
                f"--activity-clear-task -p {package}"
            )
            print("OPEN", package, started.strip().replace("\n", " ")[:200])
            time.sleep(2)
            dismiss_anr()
            return package
    print("OPEN no messaging app; using a new contact")
    sh("input keyevent 3")
    time.sleep(1)
    dismiss_anr()
    print(sh("am start -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact"))
    time.sleep(2)
    dismiss_anr()
    return "com.android.contacts"


def focus_empty_editor(package: str) -> None:
    xml = dump_ui()
    # Message body first, then any empty text field.
    patterns = (
        r'text="Text message"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*text="Text message"',
        r'text="Message"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        r'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*class="android.widget.EditText"',
    )
    for pattern in patterns:
        if tap_bounds(xml, pattern):
            print(f"FOCUS tapped an editor in {package}")
            time.sleep(1.2)
            return
    print(f"FOCUS no editor node in {package}; tapping the lower half")
    sh("input tap 540 1500")
    time.sleep(1.2)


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
    apk = Path(sys.argv[1])
    fallback = Path(sys.argv[2]) if len(sys.argv) > 2 else None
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
    # Open once so the app creates its data directory, then apply the light keyboard.
    open_empty_field()
    set_light_keyboard()
    used = open_empty_field()
    focus_empty_editor(used)
    if not wait_for_keyboard(PKG, 25):
        # The host package is the stock app, not the keyboard package.
        print("KEYBOARD wait on package did not match; checking the IME window")
        deadline = time.time() + 20
        while time.time() < deadline and not keyboard_shown():
            focus_empty_editor(used)
            time.sleep(1)
    print("KEYBOARD shown", keyboard_shown())
    focus = sh("dumpsys window | grep mCurrentFocus")
    print(focus.strip())
    if "isn't responding" in focus.lower():
        dismiss_anr()
    capture()
    # Record which surface was used next to the image for the job log only.
    print("FIELD_APP", used)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
