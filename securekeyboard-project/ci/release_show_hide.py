#!/usr/bin/env python3
"""The signed release keyboard must not open or close on its own.

v1.0.7 behavior: the system shows the keyboard when the user taps a text field.
Nothing in this build calls requestShowSelf after an app hides the window.
"""
from __future__ import annotations

import os
import re
import subprocess
import sys
import time
from pathlib import Path

CERT = "33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4"
IME = "app.securekeyboard.keyboard/helium314.keyboard.latin.LatinIME"
HOST = "app.securekeyboard.tapbench/.BenchActivity"


def sh(script: str) -> str:
    run = subprocess.run(["adb", "shell", script], capture_output=True, text=True, timeout=90)
    return (run.stdout or "") + (run.stderr or "")


def shown() -> bool:
    text = sh("dumpsys input_method")
    return "mInputShown=true" in text


def launch(clear: bool) -> None:
    extra = " --ez clear true" if clear else ""
    sh(f"am start -n {HOST} --ez quiet true --ez pair true{extra}")
    time.sleep(0.7)


def tap_desc(desc: str) -> bool:
    sh("uiautomator dump /sdcard/ui.xml")
    xml = sh("cat /sdcard/ui.xml")
    match = re.search(rf'content-desc="{desc}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not match:
        match = re.search(rf'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*content-desc="{desc}"', xml)
    if not match:
        print(f"UI missing {desc}")
        return False
    left, top, right, bottom = (int(match.group(i)) for i in range(1, 5))
    sh(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
    return True


def check(failures: list[str], label: str, want: bool) -> None:
    time.sleep(0.4)
    is_shown = shown()
    print(f"SHOW_HIDE {label} shown={is_shown} want={want}")
    if is_shown != want:
        failures.append(f"{label}: shown={is_shown}")


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: release_show_hide.py RELEASE.apk", file=sys.stderr)
        return 2
    apk = Path(sys.argv[1]).resolve()
    signer = os.environ.get("ANDROID_HOME", "/home/ubuntu/android-sdk") + "/build-tools/37.0.0/apksigner"
    cert = subprocess.run([signer, "verify", "--print-certs", str(apk)], capture_output=True, text=True)
    blob = (cert.stdout + cert.stderr).lower().replace(":", "")
    if CERT not in blob:
        print(cert.stdout + cert.stderr)
        print("REFUSING: not the Secure Keyboard release certificate")
        return 1
    host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    if not host.exists():
        subprocess.check_call(["bash", str(Path(__file__).resolve().parent / "build_tapbench.sh")])
    sh("pm uninstall app.securekeyboard.keyboard.debug")
    install = subprocess.run(["adb", "install", "-r", str(apk)], capture_output=True, text=True)
    print(install.stdout.strip())
    if "Success" not in install.stdout:
        print(install.stderr)
        return 1
    subprocess.run(["adb", "uninstall", "app.securekeyboard.tapbench"], capture_output=True)
    subprocess.check_call(["adb", "install", "-r", str(host)])
    sh(f"ime enable {IME}")
    sh(f"ime set {IME}")
    sh("ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME")
    sh(f"settings put secure default_input_method {IME}")
    sh("settings put secure show_ime_with_hard_keyboard 1")

    failures: list[str] = []
    launch(clear=True)
    check(failures, "launch", False)
    tap_desc("focus-browser")
    check(failures, "focus without a tap", False)
    sh("input keyevent 3")
    time.sleep(0.4)
    launch(clear=False)
    check(failures, "after home", False)
    sh("cmd statusbar expand-notifications")
    time.sleep(0.4)
    sh("cmd statusbar collapse")
    launch(clear=False)
    check(failures, "after notifications", False)
    sh("settings put system accelerometer_rotation 0")
    sh("settings put system user_rotation 1")
    time.sleep(0.6)
    launch(clear=False)
    check(failures, "after rotation", False)
    sh("settings put system user_rotation 0")
    sh("input keyevent 26")
    time.sleep(0.6)
    sh("input keyevent 224")
    sh("wm dismiss-keyguard")
    time.sleep(0.7)
    launch(clear=False)
    check(failures, "after unlock", False)
    sh("am start -a android.settings.SETTINGS")
    time.sleep(0.7)
    launch(clear=False)
    check(failures, "after app switch", False)
    if not tap_desc("bench-field"):
        failures.append("text field was not on screen")
    else:
        time.sleep(1.0)
        check(failures, "after a tap in the field", True)
        tap_desc("restart-input")
        time.sleep(0.5)
        check(failures, "while the field stays focused", True)
    sh("settings put system user_rotation 0")
    sh("input keyevent 224")
    sh("wm dismiss-keyguard")
    sh("cmd statusbar collapse")
    if failures:
        print("SHOW_HIDE_FAIL " + "; ".join(failures))
        return 1
    print("SHOW_HIDE_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
