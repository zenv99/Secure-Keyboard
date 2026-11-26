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


def _anr_focus(focus: str | None = None) -> bool:
    text = (focus if focus is not None else current_focus()).lower()
    return "isn't responding" in text or "application not responding" in text


def focused_package(focus: str) -> str:
    match = re.search(r"\bu\d+\s+(\S+)", focus)
    if not match:
        return ""
    return match.group(1).split("/")[0]


def _close_bounds(xml: str) -> tuple[int, int, int, int] | None:
    patterns = (
        r'text="Close app"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*text="Close app"',
        r'content-desc="Close app"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*content-desc="Close app"',
    )
    for pattern in patterns:
        match = re.search(pattern, xml)
        if match:
            return tuple(int(match.group(i)) for i in range(1, 5))  # type: ignore[return-value]
    return None


def dismiss_anr(xml: str | None = None) -> bool:
    """Tap Close app, then stop a launcher that is still holding the screen.

    The dialog does not always become mCurrentFocus. On this emulator the focus
    line stays on NexusLauncherActivity while the dialog is up, and Wait leaves
    that process hung in front of the test. A dump runs only when focus is the
    launcher or the dialog, so a visible keyboard is left alone.
    """
    focus = current_focus()
    if xml is None:
        if "app.securekeyboard.tapbench" in focus and not _anr_focus(focus):
            return False
        if not _anr_focus(focus) and "launcher" not in focus.lower():
            return False
        xml = _dump_ui()
    bounds = _close_bounds(xml)
    package = focused_package(focus)
    if bounds is None:
        if "isn't responding" in xml and "launcher" in package:
            print("ANR dialog has no Close app button")
            print(f"FORCE_STOP {package}")
            sh(f"am force-stop {package}")
            time.sleep(0.8)
            return True
        return False
    print("ANR dialog is showing")
    left, top, right, bottom = bounds
    sh(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
    time.sleep(0.8)
    print("DISMISS Close app")
    if "launcher" in package:
        print(f"FORCE_STOP {package}")
        sh(f"am force-stop {package}")
        time.sleep(0.8)
    return True


def focus_lines() -> list[str]:
    """Every mCurrentFocus and mFocusedApp line. The first one is not always display 0."""
    text = sh("dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'")
    return [line.strip() for line in text.splitlines() if "mCurrentFocus" in line or "mFocusedApp" in line]


def current_focus() -> str:
    lines = focus_lines()
    for line in lines:
        if "mCurrentFocus" in line and "app.securekeyboard.tapbench" in line:
            return line
    for line in lines:
        if "mCurrentFocus" in line:
            return line
    return lines[0] if lines else ""


def focus_is(package: str) -> bool:
    focus = current_focus()
    print(f"FOCUS {focus}")
    lowered = focus.lower()
    if "isn't responding" in lowered or "application not responding" in lowered:
        return False
    return package in focus


def select_ime(package: str) -> str:
    # A just-installed keyboard is not enabled, so `ime list -s` hides it.
    # `-a` includes it. The package manager can take a moment to register the service.
    chosen = ""
    listing = ""
    for _ in range(20):
        listing = sh("ime list -a -s")
        for line in listing.splitlines():
            line = line.strip()
            if line.startswith(package + "/"):
                chosen = line
                break
        if chosen:
            break
        time.sleep(1)
    print("IME_LIST")
    print(listing.strip())
    if not chosen:
        print(sh(f"pm path {package}"))
        print(sh(f"dumpsys package {package} | grep -E 'LatinIME|enabled=' | head -30"))
        raise SystemExit(f"IME id for {package} is not in ime list -a -s")
    sh("ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME || true")
    sh(
        "ime disable com.google.android.tts/com.google.android.apps.speech.tts.googletts.settings.asr.voiceime.VoiceInputMethodService || true"
    )
    for _ in range(3):
        sh(f"ime enable '{chosen}'")
        sh(f"ime set '{chosen}'")
        sh(f"settings put secure default_input_method '{chosen}'")
        sh("settings put secure show_ime_with_hard_keyboard 1")
        current = sh("settings get secure default_input_method").strip()
        print(f"IME_DEFAULT {current}")
        if package in current:
            return chosen
        time.sleep(1)
    raise SystemExit(f"keyboard was not selected: {current}")


def input_method_report() -> str:
    return sh("dumpsys input_method")


def input_method_status(report: str | None = None) -> str:
    report = input_method_report() if report is None else report
    bits = []
    for line in report.splitlines():
        if any(key in line for key in ("mCurMethodId", "mInputShown", "mServedView", "mImeWindowVis")):
            bits.append(line.strip())
    return " | ".join(bits[:8])


def input_method_ready(report: str | None = None) -> bool:
    report = input_method_report() if report is None else report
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


def field_center(desc: str = "bench-field") -> tuple[int, int] | None:
    xml = _dump_ui()
    match = re.search(rf'content-desc="{desc}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not match:
        match = re.search(rf'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*content-desc="{desc}"', xml)
    if not match:
        return None
    left, top, right, bottom = (int(match.group(i)) for i in range(1, 5))
    return (left + right) // 2, (top + bottom) // 2


def dump_keyboard_failure() -> None:
    windows = sh("dumpsys window windows")
    interesting = [
        line.strip() for line in windows.splitlines()
        if any(key in line for key in ("mCurrentFocus", "mFocusedApp", "InputMethod", "ime", "ANR"))
    ]
    print("WINDOW_FOCUS")
    print("\n".join(interesting[:80]))
    print("INPUT_METHOD")
    print(input_method_status())
    log = sh("logcat -d -t 400")
    rows = [
        line for line in log.splitlines()
        if any(key in line for key in ("InputMethod", "LatinIME", "AndroidRuntime", "ANR in", "SecureKeyboard.Gate2"))
    ]
    print("LOG_IME")
    print("\n".join(rows[-80:]))


def wait_for_keyboard(host_package: str, seconds: float = 40, relaunch: str | None = None) -> bool:
    """Wait until the IME layout is on screen and an ANR dialog does not have focus.

    A launcher line in the first mCurrentFocus dump is not a failure once
    dumpsys input_method shows the host field and a real key layout. Relaunching
    on that line restarts input every second and the layout never settles.
    """
    point: tuple[int, int] | None = None
    last_launch = time.time()
    shown_since = 0.0
    deadline = time.time() + seconds
    while time.time() < deadline:
        lines = focus_lines()
        blob = " ".join(lines)
        print("FOCUS " + " || ".join(lines[:6]))
        if _anr_focus(blob):
            dismiss_anr()
            point = None
            time.sleep(1)
            continue
        report = input_method_report()
        if input_method_ready(report) and not _anr_focus(blob):
            if host_package in blob or host_package in report or "EditText" in report:
                return True
        # The v1.0.9 measurement build does not dump key rectangles. Once the
        # host is focused and the IME has stayed shown, the probe can start.
        if (
            "mInputShown=true" in report
            and host_package in blob
            and not _anr_focus(blob)
            and ("EditText" in report or "mServedView" in report)
        ):
            if shown_since == 0.0:
                shown_since = time.time()
            elif time.time() - shown_since >= 3:
                print("LAYOUT shown=true no-key-dump accepting host")
                return True
        else:
            shown_since = 0.0
        if "mInputShown=true" not in report:
            print(f"IME_WAIT {input_method_status(report)}")
            if relaunch and host_package not in blob and time.time() - last_launch > 6:
                if "launcher" in blob.lower():
                    dismiss_anr()
                sh(relaunch)
                last_launch = time.time()
                print("RELAUNCH host")
                point = None
                time.sleep(1)
                continue
            if point is None:
                point = field_center() or (540, 420)
            sh(f"input tap {point[0]} {point[1]}")
            print(f"TAP field {point[0]} {point[1]}")
            time.sleep(1.5)
        else:
            print(f"IME_WAIT {input_method_status(report)}")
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
