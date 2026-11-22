#!/usr/bin/env python3
"""Type Zen's four confirmed sentences with stock HeliBoard 4.2 and print the field text."""
from __future__ import annotations

import subprocess
import time
import urllib.request
from pathlib import Path

APK = Path("/tmp/HeliBoard_4.2-release.apk")
URL = "https://github.com/HeliBorg/HeliBoard/releases/download/v4.2/HeliBoard_4.2-release.apk"
OURS = "app.securekeyboard.keyboard/helium314.keyboard.latin.LatinIME"
SENTENCES = [
    "Please remind me to call the bank fomoeow morning",
    "We should get coffee before the meeting starts",
    "Tedtnme when you land safely",
    "I left my keys on tge kitchen table",
]


def sh(script: str, timeout: int = 60) -> str:
    run = subprocess.run(["adb", "shell", script], capture_output=True, text=True, timeout=timeout)
    return (run.stdout or "") + (run.stderr or "")


def main() -> None:
    if not APK.is_file():
        urllib.request.urlretrieve(URL, APK)
    install = subprocess.run(["adb", "install", "-r", str(APK)], capture_output=True, text=True)
    print(install.stdout, install.stderr)
    listing = sh("ime list -a")
    print(listing)
    ime = ""
    for line in listing.splitlines():
        text = line.strip()
        if text.startswith("helium314.keyboard/") or "package=helium314.keyboard" in text:
            ime = text.split()[-1] if "/" not in text else text
            if "securekeyboard" in ime:
                ime = ""
                continue
            break
        if "/" in text and "helium314.keyboard" in text and "securekeyboard" not in text:
            ime = text.split(":")[-1].strip()
            break
    if not ime:
        print("HELI ime not found")
        return
    sh(f"ime enable {ime}; ime set {ime}")
    sh("settings put secure show_ime_with_hard_keyboard 1")
    # Reuse the tapbench host already installed by the main gate.
    from release_v110_gates import KEYS, focus_field, launch, read_text, type_word, norm
    KEYS.locate()
    for typed in SENTENCES:
        launch("plain", "")
        focus_field()
        type_word(typed, cancel_cap=False)
        got = read_text()
        print(f"HELI {typed!r} -> {norm(got)!r}")
        time.sleep(0.2)
    sh(f"ime enable {OURS}; ime set {OURS}")


if __name__ == "__main__":
    main()
