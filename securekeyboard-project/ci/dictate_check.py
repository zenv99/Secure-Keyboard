#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Hold Send and check that dictation appends. Also compare with published v1.0.9."""
from __future__ import annotations

import re
import subprocess
import sys
import time
from pathlib import Path

from release_v110_gates import (  # noqa: E402
    KEYS,
    PKG,
    calibration_passes,
    hold_on_send_appends,
    sh,
)

HOST_PKG = "app.securekeyboard.tapbench"


def prepare(apk: str) -> None:
    from emulator_ready import select_ime, settle_after_boot, wait_for_keyboard

    subprocess.run(["adb", "root"], capture_output=True, text=True)
    time.sleep(1)
    settle_after_boot()
    subprocess.run(["adb", "uninstall", PKG], capture_output=True, text=True)
    installed = subprocess.run(["adb", "install", "-r", "-d", apk], capture_output=True, text=True)
    text = (installed.stdout or "") + (installed.stderr or "")
    if "Success" not in text:
        raise SystemExit(text.strip() or "install failed")
    host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    if not host.is_file():
        subprocess.check_call(["bash", str(Path(__file__).resolve().parent / "build_tapbench.sh")])
    subprocess.run(["adb", "uninstall", HOST_PKG], capture_output=True, text=True)
    subprocess.check_call(["adb", "install", "-r", str(host)])
    select_ime(PKG)
    sh(f"pm grant {PKG} android.permission.RECORD_AUDIO")
    KEYS.locate()
    plain = f"am start -n {HOST_PKG}/.BenchActivity --es mode plain --ez clear true"
    sh(plain)
    if not wait_for_keyboard(HOST_PKG, 50, relaunch=plain):
        raise SystemExit("keyboard window did not appear")
    if not calibration_passes():
        print("DICTATE calibration failed; the hold uses the fallback Send coordinate")


def one_hold(label: str) -> dict:
    failures: list[str] = []
    hold_on_send_appends(failures)
    log = ""
    match = None
    # The field can already show a partial chunk while the final window is still
    # decoding. On the emulator that last window is several seconds of CPU.
    for _ in range(40):
        log = sh("logcat -d -s SecureKeyboard.Dictate:I")
        match = re.search(r"release-to-text ms=(\d+)", log)
        if match:
            break
        time.sleep(0.5)
    died = "voice service stopped unexpectedly (held=true)" in log
    appended = not failures
    ms = int(match.group(1)) if match else None
    print(f"DICTATE {label} appended={appended} died={died} ms={ms} failures={failures}")
    if ms is not None:
        print(f"DICTATE_MS {label} {ms}")
    return {"appended": appended, "died": died, "ms": ms}


def hold(apk: str) -> int:
    prepare(apk)
    result = one_hold("release")
    if not result["appended"]:
        print("DICTATE_FAIL text did not append")
        return 1
    if result["ms"] is None:
        print("DICTATE_FAIL release-to-text was not logged")
        return 1
    return 0


def compare_v109(old_apk: str, branch_apk: str) -> int:
    prepare(old_apk)
    old = one_hold("v1.0.9")
    prepare(branch_apk)
    branch = one_hold("branch")
    print(
        f"DICTATE_COMPARE v109_appended={old['appended']} v109_died={old['died']} "
        f"branch_appended={branch['appended']} branch_died={branch['died']}"
    )
    if not branch["appended"]:
        print("DICTATE_FAIL this build did not append text")
        return 1
    if branch["ms"] is None:
        print("DICTATE_FAIL release-to-text was not logged")
        return 1
    if old["appended"] and not branch["appended"]:
        print("DICTATE_REGRESSION v1.0.9 appended and this build did not")
        return 1
    if old["died"] and branch["died"]:
        print("DICTATE_X86 both builds lost the voice process")
    return 0


def main() -> int:
    if len(sys.argv) == 3 and sys.argv[1] == "hold":
        return hold(sys.argv[2])
    if len(sys.argv) == 4 and sys.argv[1] == "compare-v109":
        return compare_v109(sys.argv[2], sys.argv[3])
    print("usage: dictate_check.py hold APK | compare-v109 V109.apk BRANCH.apk", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
