#!/usr/bin/env python3
"""Real taps on the signed release APK: X send, Zen's typos, and slang."""
from __future__ import annotations

import os
import re
import subprocess
import sys
import time
from pathlib import Path

IME = "app.securekeyboard.keyboard/helium314.keyboard.latin.LatinIME"
HOST = "app.securekeyboard.tapbench/.BenchActivity"
CERT = "33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4"
ROWS = [
    [("q", 0.05), ("w", 0.15), ("e", 0.25), ("r", 0.35), ("t", 0.45),
     ("y", 0.55), ("u", 0.65), ("i", 0.75), ("o", 0.85), ("p", 0.95)],
    [("a", 0.10), ("s", 0.20), ("d", 0.30), ("f", 0.40), ("g", 0.50),
     ("h", 0.60), ("j", 0.70), ("k", 0.80), ("l", 0.90)],
    [("shift", 0.075), ("z", 0.20), ("x", 0.30), ("c", 0.40), ("v", 0.50),
     ("b", 0.60), ("n", 0.70), ("m", 0.80)],
    [("space", 0.405)],
]
SLANG = [
    "lol", "lmao", "lmfao", "rofl", "omg", "omw", "brb", "btw", "imo", "imho",
    "idk", "idc", "smh", "tbh", "ngl", "istg", "irl", "rn", "af", "bc", "cuz",
    "tho", "gonna", "wanna", "gotta", "kinda", "sorta", "ya", "yall", "yeah",
    "yea", "yup", "nah", "ok", "okay", "bro", "fam", "fr", "sus", "lit", "vibe",
    "cap", "slay", "yeet", "lowkey", "highkey", "aint",
]


def sh(script: str, timeout: int = 90) -> str:
    run = subprocess.run(["adb", "shell", script], capture_output=True, text=True, timeout=timeout)
    return (run.stdout or "") + (run.stderr or "")


class Keys:
    def __init__(self) -> None:
        self.left = 0
        self.top = 1600
        self.width = 1080
        self.height = 700

    def locate(self) -> None:
        density = 420
        dens = sh("wm density")
        match = re.search(r"(\d+)\s*$", dens.strip().split(":")[-1])
        if match:
            density = int(match.group(1))
        size = sh("wm size")
        screen_h = 2400
        screen_w = 1080
        sm = re.search(r"(\d+)x(\d+)", size)
        if sm:
            screen_w, screen_h = int(sm.group(1)), int(sm.group(2))
        self.height = int(205.6 * density / 160)
        self.width = screen_w
        self.top = screen_h - self.height
        self.left = 0
        print(f"KEYS top={self.top} h={self.height} w={self.width}")

    def tap(self, name: str) -> str:
        gap = 0.03527 * self.height
        pad = 0.04669 * self.height
        row_h = (self.height - pad - 3 * gap) / 4
        for row, keys in enumerate(ROWS):
            for key, x in keys:
                if key == name:
                    y = int(self.top + row * (row_h + gap) + row_h / 2)
                    return f"input tap {int(self.left + self.width * x)} {y}"
        raise KeyError(name)


KEYS = Keys()
SHIFTED = True


def launch(mode: str, seed: str | None, quiet: bool = False) -> None:
    extra = f" --es mode {mode}"
    if seed:
        extra += f" --es seed {seed}"
    else:
        extra += " --ez clear true"
    if quiet:
        extra += " --ez quiet true"
    sh(f"am force-stop app.securekeyboard.tapbench")
    sh("logcat -c")
    sh(f"am start -n {HOST}{extra}")
    time.sleep(1.0)


def read_text() -> str:
    log = sh("logcat -d -s TapBench:I")
    last = ""
    for line in log.splitlines():
        if "TEXT=" in line:
            last = line.split("TEXT=", 1)[1].strip()
    return last


def tap_desc(desc: str) -> bool:
    sh("uiautomator dump /sdcard/ui.xml")
    xml = sh("cat /sdcard/ui.xml")
    match = re.search(rf'content-desc="{desc}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not match:
        match = re.search(rf'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*content-desc="{desc}"', xml)
    if not match:
        print(f"UI missing {desc}")
        return False
    l, t, r, b = (int(match.group(i)) for i in range(1, 5))
    sh(f"input tap {(l + r) // 2} {(t + b) // 2}")
    return True


def type_word(text: str, cancel_cap: bool) -> None:
    global SHIFTED
    SHIFTED = True
    cmds = []
    if cancel_cap:
        cmds.append(KEYS.tap("shift"))
        cmds.append("sleep 0.05")
        SHIFTED = False
    for ch in text:
        if ch == " ":
            cmds.append(KEYS.tap("space"))
            SHIFTED = False
            continue
        want = ch.isupper()
        if SHIFTED != want:
            cmds.append(KEYS.tap("shift"))
            cmds.append("sleep 0.04")
            SHIFTED = want
        cmds.append(KEYS.tap(ch.lower()))
        cmds.append("sleep 0.04")
        SHIFTED = False
    cmds.append(KEYS.tap("space"))
    cmds.append("sleep 0.35")
    sh("; ".join(cmds), timeout=60)


def norm(text: str) -> str:
    return " ".join(text.replace(".", " ").split()).lower()


def send_case(mode: str, seed: str, expect: str) -> str:
    launch(mode, seed)
    time.sleep(0.6)
    if not tap_desc("Send"):
        return f"{mode}: Send button missing, field={read_text()!r}"
    time.sleep(0.6)
    got = read_text()
    print(f"SEND {mode} seed={seed!r} got={got!r}")
    if got != expect:
        return f"{mode}: got {got!r} want {expect!r}"
    return ""


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: release_v110_gates.py RELEASE.apk", file=sys.stderr)
        return 2
    apk = sys.argv[1]
    signer = os.environ.get("ANDROID_HOME", "/home/ubuntu/android-sdk") + "/build-tools/37.0.0/apksigner"
    cert = subprocess.run([signer, "verify", "--print-certs", apk], capture_output=True, text=True)
    if CERT not in (cert.stdout + cert.stderr).lower().replace(":", ""):
        print("REFUSING: wrong certificate")
        return 1
    sh("pm uninstall app.securekeyboard.keyboard.debug")
    install = subprocess.run(["adb", "install", "-r", apk], capture_output=True, text=True)
    if "Success" not in install.stdout:
        print(install.stdout, install.stderr)
        return 1
    host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    if not host.exists():
        subprocess.check_call(["bash", str(Path(__file__).resolve().parent / "build_tapbench.sh")])
    subprocess.check_call(["adb", "install", "-r", str(host)])
    sh(f"ime enable {IME}; ime set {IME}")
    sh("ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME")
    sh(f"settings put secure default_input_method {IME}")
    sh("settings put secure show_ime_with_hard_keyboard 1")
    KEYS.locate()

    failures = []
    for mode, seed, expect in (
        ("x-compose", "hello", "hello"),
        ("x-dm", "hey", ""),
        ("whatsapp", "ping", ""),
        ("sms", "yo", ""),
        ("plain", "note", "note"),
    ):
        problem = send_case(mode, seed, expect)
        if problem:
            failures.append(problem)

    typos = {
        "mornonfbbabe": "morning babe",
        "tgus": "this",
        "kke": "like",
        "om": "on",
        "tyies": "types",
        "iamgoing": "i am going",
    }
    for typed, expected in typos.items():
        launch("plain", "")
        type_word(typed, cancel_cap=True)
        got = norm(read_text())
        print(f"TYPO {typed} -> {got!r}")
        if got != expected:
            failures.append(f"{typed}: got {got!r} want {expected!r}")
    launch("plain", "")
    type_word("Gpod", cancel_cap=False)
    got = norm(read_text())
    print(f"TYPO Gpod -> {got!r}")
    if got != "good":
        failures.append(f"Gpod: got {got!r}")
    launch("plain", "")
    type_word("The keyboard tyies kke tgus maybe need to press button om device", cancel_cap=False)
    sentence = norm(read_text())
    print(f"SENTENCE {sentence!r}")
    want = "the keyboard types like this maybe need to press button on device"
    if sentence != want:
        failures.append(f"sentence: got {sentence!r}")

    changed = []
    for word in SLANG:
        launch("plain", "")
        type_word(word, cancel_cap=True)
        got = norm(read_text())
        if got != word:
            changed.append(f"{word}->{got}")
    print(f"SLANG n={len(SLANG)} changed={len(changed)} {' '.join(changed[:8])}")
    if changed:
        failures.append(f"slang changed: {changed[:8]}")

    if failures:
        print("V110_FAIL")
        for item in failures:
            print(" -", item)
        return 1
    print("V110_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
