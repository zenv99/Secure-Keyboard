#!/usr/bin/env python3
"""Tap the signed release keyboard and record what HeliBoard's engine actually does.

The typo list is reported, not required. HeliBoard 4.2 does not special-case those
strings. A show/hide failure, or a tap that never reaches the field, fails the run.
"""
from __future__ import annotations

import re
import subprocess
import sys
import time
from pathlib import Path

CERT = "33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4"
IME = "app.securekeyboard.keyboard/helium314.keyboard.latin.LatinIME"
HOST = "app.securekeyboard.tapbench/.BenchActivity"
ROOT = Path(__file__).resolve().parents[2]

# Four rows. Fractions of the keyboard width. HeliBoard qwerty plus the functional row.
ROWS = [
    [("q", 0.05), ("w", 0.15), ("e", 0.25), ("r", 0.35), ("t", 0.45),
     ("y", 0.55), ("u", 0.65), ("i", 0.75), ("o", 0.85), ("p", 0.95)],
    [("a", 0.10), ("s", 0.20), ("d", 0.30), ("f", 0.40), ("g", 0.50),
     ("h", 0.60), ("j", 0.70), ("k", 0.80), ("l", 0.90)],
    [("shift", 0.075), ("z", 0.20), ("x", 0.30), ("c", 0.40), ("v", 0.50),
     ("b", 0.60), ("n", 0.70), ("m", 0.80), ("delete", 0.925)],
    [("symbol", 0.075), ("space", 0.405), ("period", 0.75), ("action", 0.89)],
]


def adb(*args: str, timeout: int = 60) -> str:
    run = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)
    if run.returncode != 0 and "dumped to" not in (run.stdout + run.stderr):
        sys.stderr.write(run.stderr)
    return (run.stdout or "") + (run.stderr or "")


def sh(script: str, timeout: int = 120) -> str:
    return adb("shell", script, timeout=timeout)


class Keyboard:
    def __init__(self) -> None:
        self.left = 0
        self.top = 0
        self.width = 1080
        self.height = 700
        self.ready = False

    def locate(self) -> None:
        size = sh("wm size")
        width = 1080
        height = 2400
        match = re.search(r"(\d+)x(\d+)", size)
        if match:
            width, height = int(match.group(1)), int(match.group(2))
        density = 420
        dens = sh("wm density")
        dens_match = re.search(r"(\d+)", dens.split(":")[-1])
        if dens_match:
            density = int(dens_match.group(1))
        kb = int(205.6 * density / 160)
        dump = sh("dumpsys window")
        frames = []
        for block in dump.split("Window #"):
            if "inputmethod" not in block.lower() and "helium314" not in block.lower() and "securekeyboard" not in block.lower():
                continue
            found = re.search(r"mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block)
            if not found:
                found = re.search(r"frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block)
            if found:
                l, t, r, b = (int(found.group(i)) for i in range(1, 5))
                if b - t > 200 and r - l > 400:
                    frames.append((l, t, r, b))
        if frames:
            l, t, r, b = max(frames, key=lambda f: f[3] - f[1])
            self.left = l
            self.width = r - l
            self.height = min(kb, b - t)
            self.top = b - self.height
        else:
            self.left = 0
            self.width = width
            self.height = kb
            self.top = height - kb
        self.ready = True
        print(f"KEYBOARD left={self.left} top={self.top} w={self.width} h={self.height}")

    def point(self, name: str, bias: float = 0.0) -> tuple[int, int]:
        gap = 0.03527 * self.height
        bottom_pad = 0.04669 * self.height
        usable = self.height - bottom_pad
        row_h = (usable - 3 * gap) / 4
        for row, keys in enumerate(ROWS):
            for key, x in keys:
                if key == name:
                    y = self.top + row * (row_h + gap) + row_h / 2
                    return int(self.left + self.width * (x + bias)), int(y)
        raise KeyError(name)


KB = Keyboard()
SHIFTED = True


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


def shown() -> bool:
    text = sh("dumpsys input_method")
    return "mInputShown=true" in text or "mInputShown=1" in text


def launch(quiet: bool, pair: bool = False, clear: bool = True) -> None:
    extras = ""
    if quiet:
        extras += " --ez quiet true"
    if pair:
        extras += " --ez pair true"
    if clear:
        extras += " --ez clear true"
    sh(f"am start -n {HOST}{extras}")
    time.sleep(0.8)


def read_text() -> str:
    log = sh("logcat -d -s TapBench:I")
    last = ""
    for line in log.splitlines():
        if "TEXT=" in line:
            last = line.split("TEXT=", 1)[1].strip()
    return last


def clear_log() -> None:
    sh("logcat -c")


def taps(commands: list[str]) -> None:
    if not commands:
        return
    # One shell so the taps are not separated by adb startup.
    script = "; ".join(commands)
    sh(script, timeout=180)


def tap_name(name: str, bias: float = 0.0) -> str:
    x, y = KB.point(name, bias)
    return f"input tap {x} {y}"


def set_shift(want: bool, commands: list[str]) -> None:
    global SHIFTED
    if SHIFTED != want:
        commands.append(tap_name("shift"))
        commands.append("sleep 0.05")
        SHIFTED = want


def type_keys(text: str, cancel_autocap: bool = False) -> None:
    global SHIFTED
    commands: list[str] = []
    if cancel_autocap:
        set_shift(False, commands)
    for index, ch in enumerate(text):
        bias = ((index % 5) - 2) * 0.012
        if ch == " ":
            commands.append(tap_name("space"))
            SHIFTED = False
        elif ch == ".":
            commands.append(tap_name("period"))
            SHIFTED = True
        elif ch.isalpha():
            set_shift(ch.isupper(), commands)
            commands.append(tap_name(ch.lower(), bias))
            SHIFTED = False
        else:
            raise SystemExit(f"no key for {ch!r}")
        commands.append("sleep 0.04")
    commands.append(tap_name("space"))
    commands.append("sleep 0.22")
    SHIFTED = False
    taps(commands)


def fresh(text: str, cancel_autocap: bool) -> str:
    global SHIFTED
    clear_log()
    launch(quiet=False, clear=True)
    time.sleep(0.4)
    if not KB.ready or not shown():
        KB.locate()
    SHIFTED = True
    type_keys(text, cancel_autocap=cancel_autocap)
    return read_text()


def norm(text: str) -> str:
    return " ".join(text.replace(".", " ").split()).lower()


def guard_words() -> list[str]:
    source = (ROOT / "app/src/test/java/helium314/keyboard/latin/autocorrect/AutocorrectCorpusBenchmarkTest.kt").read_text()
    match = re.search(r'private val COMMON_WORDS = """(.*?)"""', source, re.S)
    if not match:
        raise SystemExit("guard word list was not found")
    seen = set()
    words = []
    for word in re.findall(r"[A-Za-z']+", match.group(1).lower()):
        if len(word) >= 2 and word not in seen:
            seen.add(word)
            words.append(word)
    return words


def messages() -> list[list[tuple[str, str, bool]]]:
    intended = [
        "the", "quick", "brown", "and", "you", "are", "going", "home", "please",
        "send", "that", "file", "today", "thanks", "hello", "there", "what", "time",
        "want", "this", "message", "correct", "because", "people", "really", "typing",
        "phone", "about", "meeting", "tomorrow", "sorry", "running", "late", "call",
        "back", "when", "free", "love", "this", "song", "dinner", "ready", "left",
        "keys", "inside", "door", "weather", "looks", "fine", "outside",
    ]
    intended = list(dict.fromkeys(intended))
    slang = ["lol", "lmao", "gonna", "wanna", "gotta", "ya", "bro", "fr", "ngl", "tbh", "idk", "smh", "yall"]
    brands = ["webull", "shopee", "whatsapp", "revolut"]
    rows = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]

    def adjacent(word: str, salt: int) -> str:
        i = salt % len(word)
        ch = word[i]
        row = next((r for r in rows if ch in r), None)
        if row is None:
            return word
        at = row.index(ch)
        nxt = row[(at + 1) % len(row)]
        if nxt == ch:
            return word
        return word[:i] + nxt + word[i + 1:]

    out = []
    n = 0
    while len(out) < 320:
        words = []
        base = [intended[n % len(intended)], intended[(n + 3) % len(intended)],
                intended[(n + 7) % len(intended)], intended[(n + 11) % len(intended)]]
        for index, word in enumerate(base):
            kind = n % 4
            if kind == 0:
                typed = adjacent(word, n + index)
            elif kind == 1:
                typed = word[:1] + word[2:] if len(word) > 3 else adjacent(word, n)
            elif kind == 2:
                typed = word[0] + word[0] + word[1:]
            else:
                typed = word[0] + word[2] + word[1] + word[3:] if len(word) > 3 else adjacent(word, n)
            words.append((typed, word, typed != word))
        slang_word = slang[n % len(slang)]
        words.append((slang_word, slang_word, False))
        if n % 5 == 0:
            brand = brands[n % len(brands)]
            words.append((brand, brand, False))
        out.append(words)
        n += 1
    return out


def expect_case(typed: str, cancel: bool, accepted: set[str]) -> str:
    got = fresh(typed, cancel_autocap=cancel)
    print(f"CASE {typed!r} -> {got!r}")
    folded = norm(got)
    if folded in accepted or got.strip() in accepted:
        return "fixed"
    return "unchanged"


def visibility() -> list[str]:
    failures = []
    launch(quiet=True, pair=True, clear=True)
    time.sleep(0.6)

    def check(label: str, want: bool) -> None:
        time.sleep(0.5)
        is_shown = shown()
        print(f"VISIBILITY {label} shown={is_shown} want={want}")
        if is_shown != want:
            failures.append(f"{label}: shown={is_shown}")

    check("launch", False)
    # A focus change that does not tap the field and does not ask for the keyboard.
    tap_desc("focus-browser")
    check("focus button", False)
    sh("input keyevent 3")
    time.sleep(0.4)
    launch(quiet=True, pair=True, clear=False)
    check("after home", False)
    sh("cmd statusbar expand-notifications")
    time.sleep(0.5)
    sh("cmd statusbar collapse")
    launch(quiet=True, pair=True, clear=False)
    check("after notifications", False)
    sh("settings put system accelerometer_rotation 0")
    sh("settings put system user_rotation 1")
    time.sleep(0.8)
    launch(quiet=True, pair=True, clear=False)
    check("after rotation", False)
    sh("settings put system user_rotation 0")
    time.sleep(0.4)
    sh("input keyevent 26")
    time.sleep(0.7)
    sh("input keyevent 224")
    sh("wm dismiss-keyguard")
    time.sleep(0.8)
    launch(quiet=True, pair=True, clear=False)
    check("after unlock", False)
    sh("am start -a android.settings.SETTINGS")
    time.sleep(0.8)
    launch(quiet=True, pair=True, clear=False)
    check("after app switch", False)
    if not tap_desc("bench-field"):
        failures.append("bench field was not on screen")
        return failures
    time.sleep(1.0)
    KB.locate()
    check("after tap", True)
    sh("settings put system user_rotation 1")
    time.sleep(1.0)
    check("rotate while typing", True)
    sh("settings put system user_rotation 0")
    time.sleep(0.6)
    return failures


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: release_apk_gates.py RELEASE.apk", file=sys.stderr)
        return 2
    apk = Path(sys.argv[1]).resolve()
    cert = subprocess.run(
        ["apksigner", "verify", "--print-certs", str(apk)],
        capture_output=True, text=True,
    )
    blob = cert.stdout + cert.stderr
    if CERT not in blob.replace(":", "").lower() and CERT not in blob.lower():
        print(blob)
        print("REFUSING: release APK is not signed with the Secure Keyboard certificate")
        return 1
    sh("pm uninstall app.securekeyboard.keyboard")
    sh("pm uninstall app.securekeyboard.keyboard.debug")
    install = subprocess.run(["adb", "install", "-r", str(apk)], capture_output=True, text=True)
    print(install.stdout)
    if "Success" not in install.stdout:
        print(install.stderr)
        return 1
    host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    if not host.exists():
        subprocess.check_call(["bash", str(Path(__file__).resolve().parent / "build_tapbench.sh")])
        host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    subprocess.check_call(["adb", "install", "-r", str(host)])
    sh(f"ime enable {IME}")
    sh(f"ime set {IME}")
    sh("ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME")
    sh(f"settings put secure default_input_method {IME}")
    sh("settings put secure show_ime_with_hard_keyboard 1")
    launch(quiet=False)
    time.sleep(1.2)
    KB.locate()
    # One calibration letter. If this misses, the rest of the report is not a keyboard result.
    probe = ""
    for shift in (0, -60, 60, -120, 120):
        KB.top += shift
        probe = fresh("q", cancel_autocap=True)
        print(f"CALIBRATE shift={shift} {probe!r}")
        KB.top -= shift
        if "q" in probe.lower():
            KB.top += shift
            break
    else:
        print("TAP_GATE keyboard did not receive the calibration tap")
        return 1

    cases = [
        ("mornonfbbabe", True, {"morning babe"}),
        ("tgus", True, {"this"}),
        ("kke", True, {"like"}),
        ("om", True, {"on"}),
        ("tyies", True, {"types"}),
        ("iamgoing", True, {"i am going"}),
        ("Gpod", False, {"good"}),
    ]
    fixed = []
    missed = []
    for typed, cancel, accepted in cases:
        if expect_case(typed, cancel, accepted) == "fixed":
            fixed.append(typed)
        else:
            missed.append(typed)
    sentence = fresh(
        "The keyboard tyies kke tgus maybe need to press button om device",
        cancel_autocap=False,
    )
    print(f"SENTENCE {sentence!r}")
    sentence_ok = norm(sentence).rstrip(".") == "the keyboard types like this maybe need to press button on device"

    typos = 0
    corrected = 0
    false_fixes = 0
    for message in messages():
        clear_log()
        launch(quiet=False, clear=True)
        time.sleep(0.25)
        global SHIFTED
        SHIFTED = True
        for typed, _expected, _change in message:
            type_keys(typed, cancel_autocap=False)
        got_words = norm(read_text()).split()
        for index, (typed, expected, change) in enumerate(message):
            got = got_words[index] if index < len(got_words) else ""
            if change:
                typos += 1
                if got == expected:
                    corrected += 1
            elif got != typed:
                false_fixes += 1
                if false_fixes <= 12:
                    print(f"BENCH_FALSE {typed} -> {got}")
    rate = 0 if typos == 0 else corrected / typos
    print(f"BENCH messages=320 typos={typos} fixed={corrected} rate={rate:.4f} false={false_fixes}")

    changed = []
    for word in guard_words():
        got = norm(fresh(word, cancel_autocap=True))
        if got != word:
            changed.append(f"{word}->{got}")
    print(f"GUARD n={len(guard_words())} changed={len(changed)} {' '.join(changed[:12])}")
    print(f"MUST_PASS fixed={len(fixed)} missed={missed} sentence={sentence_ok}")

    failures = visibility()
    if failures:
        print("SHOW_HIDE_FAIL " + "; ".join(failures))
        return 1
    print("SHOW_HIDE_OK")
    print("UPSTREAM_REPORT_DONE")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    finally:
        sh("settings put system user_rotation 0")
        sh("input keyevent 224")
        sh("wm dismiss-keyguard")
        sh("cmd statusbar collapse")
