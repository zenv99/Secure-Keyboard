#!/usr/bin/env python3
"""Boot settle, ANR dismissal, and IME activation for the emulator jobs.

Pixel Launcher's "isn't responding" dialog must be closed. Tapping Wait leaves
that process hung and holding window focus, so the keyboard never gets a window.
"""
from __future__ import annotations

import re
import subprocess
import sys
import time


def sh(cmd: str, timeout: int = 60) -> str:
    run = subprocess.run(["adb", "shell", cmd], capture_output=True, text=True, timeout=timeout)
    return ((run.stdout or "") + (run.stderr or "")).replace("\r", "")


def settle_after_boot() -> None:
    deadline = time.time() + 180
    while time.time() < deadline:
        boot = sh("getprop sys.boot_completed").strip()
        anim = sh("getprop init.svc.bootanim").strip()
        print(f"BOOT boot_completed={boot or '-'} bootanim={anim or '-'}")
        if boot == "1" and anim == "stopped":
            break
        time.sleep(2)
    else:
        print("BOOT did not report completed and stopped")
    sh("settings put global window_animation_scale 0")
    sh("settings put global transition_animation_scale 0")
    sh("settings put global animator_duration_scale 0")
    sh("wm dismiss-keyguard")
    sh("input keyevent 82")
    time.sleep(4)
    dismiss_anr()
    print("BOOT settled")


def _dump_ui() -> str:
    sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true")
    return sh("cat /sdcard/ui.xml 2>/dev/null")


def dismiss_anr() -> bool:
    """Tap Close app. Wait is never used: it leaves the hung app in front."""
    xml = _dump_ui()
    if "isn't responding" not in xml and "Close app" not in xml:
        return False
    print("ANR dialog is showing")
    match = re.search(r'text="Close app"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not match:
        match = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*text="Close app"', xml)
    if not match:
        print("ANR dialog has no Close app button")
        return False
    left, top, right, bottom = (int(match.group(i)) for i in range(1, 5))
    sh(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
    time.sleep(1.0)
    print("DISMISS Close app")
    return True


def current_focus() -> str:
    for line in sh("dumpsys window").splitlines():
        if "mCurrentFocus" in line:
            return line.strip()
    return ""


def focus_is(package: str) -> bool:
    focus = current_focus()
    print(f"FOCUS {focus}")
    lowered = focus.lower()
    if "isn't responding" in lowered or "application not responding" in lowered:
        return False
    return package in focus


def select_ime(package: str) -> str:
    listing = sh("ime list -s")
    print("IME_LIST")
    print(listing.strip())
    chosen = ""
    for line in listing.splitlines():
        line = line.strip()
        if line.startswith(package + "/"):
            chosen = line
            break
    if not chosen:
        raise SystemExit(f"IME id for {package} is not in ime list -s")
    sh("ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME || true")
    sh(
        "ime disable com.google.android.tts/com.google.android.apps.speech.tts.googletts.settings.asr.voiceime.VoiceInputMethodService || true"
    )
    sh(f"ime enable '{chosen}'")
    sh(f"ime set '{chosen}'")
    sh(f"settings put secure default_input_method '{chosen}'")
    sh("settings put secure show_ime_with_hard_keyboard 1")
    current = sh("settings get secure default_input_method").strip()
    print(f"IME_DEFAULT {current}")
    if package not in current:
        raise SystemExit(f"keyboard was not selected: {current}")
    return chosen


def input_method_ready() -> bool:
    report = sh("dumpsys input_method")
    if "mInputShown=true" not in report:
        return False
    keys = 0
    for line in report.splitlines():
        if re.search(r"key code=(-?\d+) x=", line):
            keys += 1
    height = 0
    match = re.search(r"view x=-?\d+ y=-?\d+ w=\d+ h=(\d+)", report)
    if match:
        height = int(match.group(1))
    print(f"LAYOUT shown=true height={height} keys={keys}")
    return height > 0 and keys >= 26


def dump_keyboard_failure() -> None:
    windows = sh("dumpsys window windows")
    interesting = [
        line.strip() for line in windows.splitlines()
        if any(key in line for key in ("mCurrentFocus", "mFocusedApp", "InputMethod", "ime", "ANR"))
    ]
    print("WINDOW_FOCUS")
    print("\n".join(interesting[:80]))
    log = sh("logcat -d -t 250")
    rows = [
        line for line in log.splitlines()
        if any(key in line for key in ("InputMethod", "LatinIME", "AndroidRuntime", "ANR in"))
    ]
    print("LOG_IME")
    print("\n".join(rows[-80:]))


def wait_for_keyboard(package: str, seconds: float = 40) -> bool:
    """Dismiss ANRs until the host is focused and the IME layout is on screen."""
    deadline = time.time() + seconds
    while time.time() < deadline:
        dismiss_anr()
        if focus_is(package) and input_method_ready():
            return True
        time.sleep(1)
    dump_keyboard_failure()
    return False


def main() -> int:
    if len(sys.argv) < 2 or sys.argv[1] != "settle":
        print("usage: emulator_ready.py settle", file=sys.stderr)
        return 2
    settle_after_boot()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
