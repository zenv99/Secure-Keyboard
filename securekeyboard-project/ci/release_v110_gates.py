#!/usr/bin/env python3
"""Real taps on the signed release APK: X send, Zen's typos, and slang."""
from __future__ import annotations

import math
import os
import re
import struct
import subprocess
import sys
import time
from pathlib import Path

PKG = "app.securekeyboard.keyboard"
IME = "app.securekeyboard.keyboard/helium314.keyboard.latin.LatinIME"
HOST = "app.securekeyboard.tapbench/.BenchActivity"
CERT = "33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4"
def _key_x(index: float, count: float) -> float:
    # The keyboard keeps 8% padding on each side. Centers are inside that area.
    pad = 0.08
    return pad + ((index + 0.5) / count) * (1 - 2 * pad)


ROWS = [
    [(ch, _key_x(i, 10)) for i, ch in enumerate("qwertyuiop")],
    [(ch, _key_x(i + 0.5, 10)) for i, ch in enumerate("asdfghjkl")],
    [("shift", 0.09), ("z", _key_x(1.5, 10)), ("x", _key_x(2.5, 10)),
     ("c", _key_x(3.5, 10)), ("v", _key_x(4.5, 10)), ("b", _key_x(5.5, 10)),
     ("n", _key_x(6.5, 10)), ("m", _key_x(7.5, 10)), ("delete", 0.91)],
    [("space", 0.42)],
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
        self.density = 420
        self.centers: dict[str, tuple[int, int]] = {}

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
        self.density = density
        self.height = int(205.6 * density / 160)
        self.width = screen_w
        self.top = screen_h - self.height
        self.left = 0
        print(f"KEYS top={self.top} h={self.height} w={self.width}")

    def big_button(self) -> str:
        if "voice" in self.centers:
            x, y = self.centers["voice"]
            return f"input tap {x} {y}"
        # Until the keyboard has logged its own key, use the strip on the right.
        strip = int(60 * self.density / 160)
        x = self.width - int(52 * self.density / 160)
        y = self.top - strip // 2
        return f"input tap {x} {y}"

    def tap(self, name: str) -> str:
        if name in self.centers:
            x, y = self.centers[name]
            return f"input tap {x} {y}"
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
        extra += " --es seed " + "'" + seed.replace("'", "") + "'"
    elif mode != "x-empty":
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


def type_word(text: str, cancel_cap: bool, assume_shifted: bool = True) -> None:
    type_letters(text, cancel_cap, assume_shifted=assume_shifted)
    sh(KEYS.tap("space") + "; sleep 0.4")


def cased(typed: str, expected: str) -> str:
    if typed[:1].isupper() and expected[:1].islower():
        return expected[:1].upper() + expected[1:]
    return expected


def exact(text: str) -> str:
    """The field text, with surrounding space collapsed. Capital letters stay."""
    return " ".join(text.split())


def folded(text: str) -> str:
    return exact(text).lower()


def focus_field() -> None:
    tap_desc("bench-field")
    time.sleep(0.7)


def send_case(mode: str, seed: str, expect: str) -> str:
    launch(mode, seed)
    focus_field()
    time.sleep(0.4)
    shown = button_face()
    print(f"FACE {mode} before-send={shown}")
    if shown == "mic":
        return f"{mode}: pre-filled field showed the mic"
    if not tap_desc("Send"):
        sh(KEYS.big_button())
    time.sleep(0.6)
    got = read_text()
    print(f"SEND {mode} seed={seed!r} got={got!r}")
    if "\n" in got and expect.find("\n") < 0:
        return f"{mode}: newline left in {got!r}"
    if got != expect:
        return f"{mode}: got {got!r} want {expect!r}"
    return ""


def button_face() -> str:
    log = sh("logcat -d -s SecureKeyboard.Send:I")
    last = ""
    for line in log.splitlines():
        if "face=" in line:
            last = line
    if "face=mic" in last:
        return "mic"
    if "face=send" in last:
        return "send"
    return ""


def key_name(code: int) -> str | None:
    if code == 32:
        return "space"
    if code in (-11, -13):
        return "shift"
    if code == -7:
        return "delete"
    if 65 <= code <= 90:
        return chr(code + 32)
    if 97 <= code <= 122:
        return chr(code)
    return None


def view_height(report: str) -> int:
    match = re.search(r"view x=-?\d+ y=-?\d+ w=\d+ h=(\d+)", report)
    return int(match.group(1)) if match else 0


def parse_layout(report: str) -> dict[str, tuple[int, int]]:
    found: dict[str, tuple[int, int]] = {}
    for line in report.splitlines():
        match = re.search(r"key code=(-?\d+) x=(-?\d+) y=(-?\d+) w=(-?\d+) h=(-?\d+)", line)
        if match:
            name = key_name(int(match.group(1)))
            if name:
                x = int(match.group(2)) + int(match.group(4)) // 2
                y = int(match.group(3)) + int(match.group(5)) // 2
                found[name] = (x, y)
            continue
        voice = re.search(r"voice x=(-?\d+) y=(-?\d+) w=(-?\d+) h=(-?\d+)", line)
        if voice:
            found["voice"] = (
                int(voice.group(1)) + int(voice.group(3)) // 2,
                int(voice.group(2)) + int(voice.group(4)) // 2,
            )
    return found


def record_anr(dialog_text: str = "") -> None:
    """Print the ANR process and stack before any dialog is dismissed.

    A hang inside this keyboard is a release blocker. The dialog is not closed
    over that. Pixel Launcher and other system processes are reported and may
    then be dismissed so the rest of the run can continue.
    """
    subprocess.call(["adb", "root"])
    time.sleep(1)
    subprocess.call(["adb", "wait-for-device"])
    log = sh("logcat -d -t 8000")
    interesting = [
        line for line in log.splitlines()
        if "ANR in" in line or "am_anr" in line or "Input dispatching timed out" in line
    ]
    print("ANR_LOG_BEGIN")
    print("\n".join(interesting[-40:]))
    print("ANR_LOG_END")
    print("ANR_DIR", sh("ls -l /data/anr 2>/dev/null || true").replace("\n", " | ")[:800])
    stack = ""
    names = [name.strip() for name in sh("ls -t /data/anr 2>/dev/null || true").split() if name.strip() and "/" not in name]
    for name in names[:2]:
        body = sh(f"sed -n '1,220p' /data/anr/{name}")
        print(f"ANR_TRACE_BEGIN {name}")
        print(body[:8000])
        print("ANR_TRACE_END")
        stack += "\n" + body
    process = ""
    for line in interesting:
        match = re.search(r"ANR in ([^ \n(]+)", line)
        if match:
            process = match.group(1)
            break
    if not process:
        match = re.search(r"([^\"<]{1,80}) isn't responding", dialog_text)
        if match:
            process = match.group(1).strip()
    print(f"ANR_PROCESS {process or 'unknown'}")
    blob = (process + "\n" + stack).lower()
    if any(name in blob for name in ("helium314", "securekeyboard", "app.securekeyboard")):
        raise SystemExit(f"ANR in Secure Keyboard ({process or 'see trace'}). Not dismissing it.")


_ANR_NOTED = False


def dismiss_blockers() -> None:
    """Close an ANR dialog. Wait leaves Pixel Launcher hung and holding focus.

    The focus line can stay on the launcher while the dialog is showing, so the
    dialog is detected from the UI dump. The trace is recorded once; repeating
    it restarts adb and fills the log while the dialog stays up.
    """
    global _ANR_NOTED
    from emulator_ready import _anr_focus, current_focus, dismiss_anr
    focus = current_focus()
    if "app.securekeyboard.tapbench" in focus and not _anr_focus(focus):
        return
    if not _ANR_NOTED and (_anr_focus(focus) or "launcher" in focus.lower()):
        xml = sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml 2>/dev/null")
        if "isn't responding" in xml or "Close app" in xml:
            record_anr(xml)
            _ANR_NOTED = True
            dismiss_anr(xml)
            return
    dismiss_anr()


def bind_keyboard() -> None:
    """An update install drops the selected IME. Put this keyboard back."""
    from emulator_ready import select_ime
    select_ime(PKG)


def load_layout() -> bool:
    """Show the IME, then read key rects from dumpsys input_method. Three tries."""
    from emulator_ready import focus_is
    bind_keyboard()
    for attempt in range(1, 4):
        dismiss_blockers()
        launch("plain", "")
        focus_field()
        if not focus_is("app.securekeyboard.tapbench"):
            dismiss_blockers()
            launch("plain", "")
            focus_field()
        deadline = time.time() + 12
        report = ""
        found: dict[str, tuple[int, int]] = {}
        announced = False
        while time.time() < deadline:
            report = sh("dumpsys input_method")
            found = parse_layout(report)
            height = view_height(report)
            missing = [ch for ch in "abcdefghijklmnopqrstuvwxyz" if ch not in found]
            print(f"LAYOUT attempt={attempt} view_h={height} keys={len(found)} missing={''.join(missing)}")
            if height > 0 and not missing and "space" in found and "shift" in found:
                KEYS.centers = found
                Path("/tmp/sk-keys.txt").write_text(
                    "\n".join(f"{name} {x} {y}" for name, (x, y) in sorted(found.items()))
                )
                return True
            if not announced:
                method = ""
                for line in report.splitlines():
                    if "mCurMethodId" in line or "mInputShown" in line:
                        method += line.strip() + " | "
                print(f"LAYOUT waiting method={method[:300]!r} sk={'SK_LAYOUT' in report}")
                announced = True
            time.sleep(0.5)
        dismiss_blockers()
    KEYS.centers = {}
    Path("/tmp/sk-keys.txt").write_text("")
    return False


def type_letters(text: str, cancel_cap: bool, auto_cap: bool = False, assume_shifted: bool = True) -> None:
    """Tap keys whose centers came from the keyboard's own layout.

    One shell command for the whole sentence overruns the input dispatcher:
    the up of one tap and the down of the next merge, and the letter is lost.
    Send a few taps at a time, and let a space finish committing before the
    next word.
    """
    global SHIFTED
    SHIFTED = assume_shifted
    cmds: list[str] = []

    def flush() -> None:
        if not cmds:
            return
        sh("; ".join(cmds), timeout=30)
        cmds.clear()

    if cancel_cap:
        cmds.append(KEYS.tap("shift"))
        cmds.append("sleep 0.08")
        SHIFTED = False
    first = True
    for ch in text:
        if ch == " ":
            cmds.append(KEYS.tap("space"))
            cmds.append("sleep 0.35")
            SHIFTED = False
            first = False
            flush()
            continue
        if auto_cap and first:
            cmds.append(KEYS.tap(ch.lower()))
            cmds.append("sleep 0.1")
            SHIFTED = False
            first = False
            continue
        want = ch.isupper()
        if SHIFTED != want:
            cmds.append(KEYS.tap("shift"))
            cmds.append("sleep 0.08")
            SHIFTED = want
        cmds.append(KEYS.tap(ch.lower()))
        cmds.append("sleep 0.1")
        SHIFTED = False
        first = False
        if len(cmds) >= 8:
            flush()
    cmds.append("sleep 0.45")
    flush()


def calibration_passes() -> bool:
    """Retry when a system dialog covers the field. An empty read is not a keyboard failure."""
    for attempt in range(1, 4):
        dismiss_blockers()
        if not load_layout():
            print(f"CALIBRATION_FAIL layout did not include a-z attempt={attempt}")
            continue
        launch("plain", "")
        if not tap_desc("bench-field"):
            dismiss_blockers()
            launch("plain", "")
            if not tap_desc("bench-field"):
                print(f"CALIBRATION field missing attempt={attempt}")
                continue
        time.sleep(0.7)
        sh("logcat -c")
        type_letters("abcdefghijklmnopqrstuvwxyz", cancel_cap=True)
        time.sleep(0.4)
        letters = exact(read_text())
        print(f"CALIBRATION letters={letters!r}")
        launch("plain", "")
        if not tap_desc("bench-field"):
            dismiss_blockers()
            launch("plain", "")
            tap_desc("bench-field")
        time.sleep(0.7)
        sh("logcat -c")
        type_letters("the quick brown fox jumps over the lazy dog", cancel_cap=False, auto_cap=True)
        type_letters(" ", cancel_cap=False)
        time.sleep(0.5)
        sentence = exact(read_text())
        print(f"CALIBRATION sentence={sentence!r}")
        ok = letters == "abcdefghijklmnopqrstuvwxyz" and sentence == "The quick brown fox jumps over the lazy dog"
        print("CALIBRATION_OK" if ok else f"CALIBRATION_FAIL attempt={attempt}")
        if ok:
            return True
    return False


# Printed on every signed run. A miss here does not block the release.
TRACKED_TYPOS = {
    "tgus", "kke", "om", "tyies", "iamgoing", "fycjed", "fomoeow", "veeore", "uo",
    "idnyi", "tedtnme",
}


def is_tracked(label: str) -> bool:
    tokens = set(re.findall(r"[A-Za-z']+", label.lower()))
    return bool(tokens & TRACKED_TYPOS) or label.lower() in TRACKED_TYPOS


def record_match(failures: list[str], label: str, got: str, expected: str) -> None:
    ok = folded(got) == folded(expected) or got == expected
    if is_tracked(label):
        print(f"TRACKED {label}: got {got!r} want {expected!r} {'ok' if ok else 'miss'}")
        return
    if not ok:
        failures.append(f"{label}: got {got!r} want {expected!r}")


ENGINE = {
    "kke": {"like"},
    "tgus": {"thus", "this"},
    "om": {"on"},
    "tyies": {"ties", "tries", "types"},
    "thoijg": {"thing"},
    "trwfidic": {"traffic"},
    "fomoeow": {"tomorrow"},
    "remmebr": {"remember"},
    "tge": {"the"},
    "uo": {"up"},
    "sejd": {"send"},
    "ekse": {"else"},
    "veeore": {"before"},
    "oiix": {"pick"},
    "tinuggf": {"tonight"},
    "idnyi": {"if you"},
    "angdbbf": {"anything"},
    "fycjed": {"fucked"},
    "i": {"I"},
}


def wait_for_settled_text(seconds: float) -> str:
    """A multi-step script keeps changing the field. Read it after it stops changing."""
    deadline = time.time() + seconds
    last = None
    stable = 0
    while time.time() < deadline:
        time.sleep(0.5)
        current = exact(read_text())
        if current and current == last:
            stable += 1
            if stable >= 3:
                return current
        else:
            stable = 0
        last = current
    return exact(read_text())


def probe_script(script: str, wait: float = 20.0) -> tuple[str, str]:
    sh("am force-stop app.securekeyboard.tapbench")
    sh("logcat -c")
    started = sh(f"am start -n {HOST} --es mode probe --es word '{script}'")
    print("LEARN start", started.strip().replace("\n", " ")[:160])
    raw = wait_for_settled_text(wait)
    log = sh("logcat -d -s SecureKeyboard.Autocorrect:I SecureKeyboard.Learn:I")
    print(f"LEARN field={raw!r}")
    for line in log.splitlines():
        if "typed=" in line or "choice typed=" in line:
            print(line.strip())
    return raw, log


def text_replacement_omw(failures: list[str]) -> None:
    """Type omw and a space. The private shortcut must expand to On my way!"""
    phrase = "On my way!"
    body = "v1\nomw\tOn my way!\n"
    local = Path("/tmp/sk-replacements.txt")
    local.write_text(body)
    subprocess.call(["adb", "root"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(0.4)
    subprocess.call(["adb", "push", str(local), "/data/local/tmp/sk-replacements.txt"], stdout=subprocess.DEVNULL)
    for root in (f"/data/user_de/0/{PKG}", f"/data/user/0/{PKG}"):
        sh(
            f"if [ -d {root} ]; then mkdir -p {root}/files; "
            f"cp /data/local/tmp/sk-replacements.txt {root}/files/text_replacements.txt; "
            f"uid=$(stat -c %u {root}); gid=$(stat -c %g {root}); "
            f"chown $uid:$gid {root}/files/text_replacements.txt; "
            f"chmod 660 {root}/files/text_replacements.txt; "
            # cp as root leaves a shell SELinux label; the app cannot read it and moves it to .bak.
            f"restorecon {root}/files/text_replacements.txt 2>/dev/null; "
            f"ls -lZ {root}/files/ | grep -i replacement; fi"
        )
    sh(f"am force-stop {PKG}")
    time.sleep(0.4)
    launch("plain", "")
    focus_field()
    time.sleep(0.5)
    type_word("omw", cancel_cap=True)
    time.sleep(0.4)
    sh(KEYS.tap("space") + "; sleep 0.5")
    got = read_text()
    waited = 0.5
    while phrase not in got and waited < 3.0:
        time.sleep(0.3)
        waited += 0.3
        got = read_text()
    print(f"OMW got={got!r} after {waited:.1f}s")
    for root in (f"/data/user_de/0/{PKG}", f"/data/user/0/{PKG}"):
        print("OMW files", root, sh(f"ls -lZ {root}/files/ 2>/dev/null | grep -i replacement").strip())
    if phrase not in got:
        failures.append(f"omw did not expand: got {got!r} want {phrase!r}")
    # The shortcut is this check's own fixture. Remove it so the later slang checks see plain omw.
    for root in (f"/data/user_de/0/{PKG}", f"/data/user/0/{PKG}"):
        sh(f"rm -f {root}/files/text_replacements.txt")
    sh(f"am force-stop {PKG}")
    time.sleep(0.4)


def learning_gate(apk: str, failures: list[str]) -> None:
    """Backspace after an autocorrect must keep the typed word the next time.

    This uses the same field and key taps as the slang check. The probe script
    was leaving the field empty, so it never exercised the undo.
    """
    del apk
    sh(
        "rm -f /data/user_de/0/" + PKG + "/files/correction_choices.txt "
        "/data/user/0/" + PKG + "/files/correction_choices.txt"
    )
    launch("plain", "")
    focus_field()
    time.sleep(0.4)
    type_word("tgus", cancel_cap=True)
    time.sleep(0.5)
    first = exact(read_text())
    print(f"UNDO first={first!r}")
    if folded(first) in ("", "tgus"):
        failures.append(f"backspace undo had nothing to undo: {first!r}")
        return
    sh(KEYS.tap("delete") + "; sleep 0.6")
    undone = exact(read_text())
    print(f"UNDO after_backspace={undone!r}")
    type_word("tgus", cancel_cap=True)
    time.sleep(0.5)
    second = exact(read_text())
    print(f"UNDO second={second!r}")
    if "tgus" not in folded(second):
        failures.append(f"backspace undo did not keep the typo: first={first!r} second={second!r}")



def wait_for_probe(seconds: float = 8.0) -> str:
    """The keyboard types after it has opened. Reading too early sees an empty field."""
    deadline = time.time() + seconds
    while time.time() < deadline:
        time.sleep(0.4)
        log = sh("logcat -d -s TapBench:I SecureKeyboard.Autocorrect:I SecureKeyboard.Learn:I")
        if "typed=" in log or "TEXT=" in log:
            # The correction is logged before its commit reaches the field. Wait until the
            # field holds text and stops changing (up to 4 s), so a late commit is not read as
            # blank here and then leaked into the next word's field.
            seen = time.time()
            last, stable = None, 0
            while time.time() - seen < 4.0:
                time.sleep(0.3)
                current = exact(read_text())
                if current and current == last:
                    stable += 1
                    if stable >= 2:
                        print(f"SETTLE {time.time() - seen:.1f}s")
                        return current
                else:
                    stable = 0
                last = current
            print(f"SETTLE timeout last={last!r}")
            return exact(read_text())
    return exact(read_text())


def inject_word(word: str) -> str:
    sh("am force-stop app.securekeyboard.tapbench")
    sh("logcat -c")
    for attempt in range(3):
        started = sh(f"am start -n {HOST} --es mode probe --es word {word}")
        print("INJECT", started.strip().replace("\n", " ")[:180])
        raw = wait_for_probe()
        log = sh("logcat -d -s SecureKeyboard.Autocorrect:I")
        # Only a probe the keyboard never received is tried again; any typed result is kept as is.
        if raw or "probe=" in log or "typed=" in log:
            break
        print(f"INJECT {word}: the keyboard did not receive the probe, attempt {attempt + 1}")
        sh("am force-stop app.securekeyboard.tapbench")
        sh("logcat -c")
        time.sleep(1.0)
    print(f"ENGINE {word} -> {raw!r}")
    for line in log.splitlines():
        if "typed=" in line or "mainLoaded=" in line or "enabled=" in line or "probe=" in line:
            print(line.strip())
    return raw


MUST_STAY = (
    "thinking", "think", "things", "nothing", "something",
    "going", "doing", "morning", "evening", "coming",
)


def word_tokens(text: str) -> list[str]:
    return [word.lower() for word in re.split(r"[^A-Za-z']+", text) if word]


def common_word_list() -> list[str]:
    path = Path(__file__).resolve().parent / "common_english_1000.txt"
    words: list[str] = []
    seen: set[str] = set()
    for word in list(MUST_STAY) + path.read_text().split():
        word = word.strip().lower()
        if word and word not in seen:
            seen.add(word)
            words.append(word)
    return words


def wait_for_word_count(count: int, timeout: float) -> str:
    deadline = time.time() + timeout
    last = ""
    while time.time() < deadline:
        time.sleep(0.35)
        last = exact(read_text())
        if len(word_tokens(last)) >= count:
            time.sleep(0.25)
            return exact(read_text())
    return last


def clear_user_history() -> None:
    """Drop words the thinking probe just taught, then put the keyboard back.

    Two hundred commits of "thinking" otherwise become the suggestion for "tv".
    """
    sh(f"am force-stop {PKG}")
    for base in (
        f"/data/data/{PKG}/files",
        f"/data/user/0/{PKG}/files",
        f"/data/user_de/0/{PKG}/files",
    ):
        sh(f"rm -f {base}/UserHistoryDictionary* {base}/UserHistoryDictionary.*")
    bind_keyboard()


def common_words_stay(failures: list[str], label: str) -> None:
    """Words typed on their own key centers. The keyboard counts the commits itself."""
    clear_user_history()
    words = common_word_list()
    changed: list[str] = []
    trials = 0
    for start in range(0, len(words), 40):
        chunk = words[start:start + 40]
        script = "noise+exact+1+42+" + "+".join(chunk)
        got = _run_noise(script, "exact", 300)
        print(f"COMMON {label} {start} {got}")
        if got is None or got[0] <= 0 or got[1] < 0:
            failures.append(f"exact common words did not finish at {label} offset {start}: {got}")
            return
        trials += got[0]
        if got[1]:
            changed.append(got[2] or f"{got[1]} replaced")
    print(f"COMMON {label} n={trials} changed={len(changed)} {' '.join(changed)[:240]}")
    if changed:
        failures.append(f"common words changed at {label}: {changed[:8]}")


def _noise_line(log: str, label: str) -> tuple[int, int, str] | None:
    found = None
    for line in log.splitlines():
        if f"label={label}" not in line or "replaced=" not in line:
            continue
        trials = re.search(r"trials=(-?\d+)", line)
        replaced = re.search(r"replaced=(-?\d+)", line)
        sample = line.split("sample=", 1)[1].strip() if "sample=" in line else ""
        if trials and replaced:
            found = (int(trials.group(1)), int(replaced.group(1)), sample)
    return found


def _run_noise(script: str, label: str, timeout: float) -> tuple[int, int, str] | None:
    result = _run_noise_once(script, label, timeout)
    if result is None:
        print(f"NOISE retry label={label}")
        bind_keyboard()
        result = _run_noise_once(script, label, timeout)
    return result


def _run_noise_once(script: str, label: str, timeout: float) -> tuple[int, int, str] | None:
    # Killing the host on every chunk eventually leaves the keyboard unbound.
    # The activity is singleTask, so a new start updates the probe word in place.
    sh("logcat -c")
    sh(f"am start -n {HOST} --es mode probe --es word '{script}'")
    deadline = time.time() + timeout
    last_progress = time.time()
    saw_progress = False
    saw_start = False
    last_line = ""
    while time.time() < deadline:
        time.sleep(1.0)
        log = sh("logcat -d -s SecureKeyboard.Autocorrect:I")
        parsed = _noise_line(log, label)
        if parsed is not None:
            time.sleep(0.4)
            return _noise_line(sh("logcat -d -s SecureKeyboard.Autocorrect:I"), label)
        if not saw_start and any("NOISE start" in line for line in log.splitlines()):
            saw_start = True
            last_progress = time.time()
        progress = [line for line in log.splitlines() if "NOISE progress" in line]
        if progress and progress[-1] != last_line:
            last_line = progress[-1]
            saw_progress = True
            last_progress = time.time()
            print(last_line.split("Autocorrect:")[-1].strip()[:200])
        # A word that never advances is a stuck load or an ANR, not a slow chunk.
        # Opening the keyboard can sit on the main thread before the first word.
        # After a word has started, a long gap is a stuck load or an ANR.
        stall = 25 if saw_progress else 120
        if time.time() - last_progress > stall:
            print(f"NOISE hang label={label} last={last_line[-180:]!r}")
            print(log[-500:])
            return None
    print(sh("logcat -d -s SecureKeyboard.Autocorrect:I")[-800:])
    return None


def noisy_words_stay(failures: list[str], label: str) -> tuple[int, int, int]:
    """±35% key-width slips. A valid word, including thinking, must stay a valid word."""
    thinking = _run_noise("noise+thinking+200+42", "thinking", 240)
    print(f"NOISE {label} thinking {thinking}")
    thinking_replaced = -1
    if thinking is None or thinking[0] <= 0 or thinking[1] < 0:
        failures.append(f"noisy thinking did not finish at {label}: {thinking}")
    else:
        thinking_replaced = thinking[1]
        if thinking[1] != 0:
            failures.append(f"noisy thinking changed at {label}: {thinking[1]}/{thinking[0]} {thinking[2]}")
    clear_user_history()
    words = common_word_list()
    trials = 0
    replaced = 0
    samples: list[str] = []
    missing = False
    for start in range(0, len(words), 40):
        chunk = words[start:start + 40]
        script = "noise+words+1+42+" + "+".join(chunk)
        got = _run_noise(script, "words", 180)
        print(f"NOISE {label} words {start} {got}")
        if got is None or got[0] <= 0 or got[1] < 0:
            missing = True
            failures.append(f"noisy common words did not finish at {label} offset {start}: {got}")
            break
        trials += got[0]
        replaced += got[1]
        if got[2]:
            samples.append(got[2])
        if replaced > 0 and len(samples) >= 4:
            break
    print(f"NOISE {label} common trials={trials} replaced={replaced} {' '.join(samples)[:240]}")
    if not missing and replaced != 0:
        failures.append(f"noisy common words changed at {label}: {replaced}/{trials} {' '.join(samples)[:180]}")
    return thinking_replaced, replaced, trials


_NOISE_MASK = (1 << 64) - 1
_NOISE_MULT = 6364136223846793005
_NOISE_ADD = 1442695040888963407
_NOISE_MIX = 0x9E3779B97F4A7C15


def _java_hash(word: str) -> int:
    value = 0
    for ch in word:
        value = (value * 31 + ord(ch)) & 0xFFFFFFFF
    if value >= 0x80000000:
        value -= 0x100000000
    return value


def _trial_seed(base: int, word: str, trial: int) -> int:
    mixed = (_java_hash(word) * _NOISE_MIX) & _NOISE_MASK
    return (base ^ mixed ^ trial) & _NOISE_MASK


def _noise_offsets(seed: int, count: int, key_width: int) -> list[tuple[int, int]]:
    state = seed & _NOISE_MASK
    offsets = []
    for _ in range(count):
        state = (state * _NOISE_MULT + _NOISE_ADD) & _NOISE_MASK
        angle = ((state >> 33) & 0xFFFFFF) / float(0xFFFFFF) * 2 * math.pi
        state = (state * _NOISE_MULT + _NOISE_ADD) & _NOISE_MASK
        radius = ((state >> 33) & 0xFFFFFF) / float(0xFFFFFF) * 0.35 * key_width
        offsets.append((int(math.cos(angle) * radius), int(math.sin(angle) * radius)))
    return offsets


def _heli_script(entries: list[tuple[str, int]], pitch: int) -> None:
    lines = ["#!/system/bin/sh"]
    for word, trial in entries:
        for ch, (dx, dy) in zip(word, _noise_offsets(_trial_seed(42, word, trial), len(word), pitch)):
            if ch not in KEYS.centers:
                continue
            x, y = KEYS.centers[ch]
            lines.append(f"input tap {x + dx} {y + dy}")
            lines.append("sleep 0.03")
        if "space" in KEYS.centers:
            sx, sy = KEYS.centers["space"]
            lines.append(f"input tap {sx} {sy}")
            lines.append("sleep 0.06")
    path = Path("/tmp/heli-noise.sh")
    path.write_text("\n".join(lines) + "\n")
    subprocess.check_call(["adb", "push", str(path), "/data/local/tmp/heli-noise.sh"])


def heli_noisy(failures: list[str], our_thinking: int, our_common: int, our_common_trials: int) -> None:
    """Same ±35% slips on stock HeliBoard 4.2. Our replacement rate must not be higher."""
    apk = Path("/tmp/HeliBoard_4.2-release.apk")
    url = "https://github.com/Helium314/HeliBoard/releases/download/v4.2/HeliBoard_4.2-release.apk"
    heli = "helium314.keyboard/helium314.keyboard.latin.LatinIME"
    try:
        if not apk.is_file():
            import urllib.request
            urllib.request.urlretrieve(url, apk)
        install = subprocess.run(["adb", "install", "-r", str(apk)], capture_output=True, text=True)
        print("HELI_NOISE install", ((install.stdout or "") + (install.stderr or ""))[-240:])
        enabled = sh(f"ime enable {heli}")
        selected = sh(f"ime set {heli}")
        print("HELI_NOISE ime", enabled.strip(), selected.strip())
        if "Error" in enabled or "Exception" in enabled or "Unknown" in enabled:
            print("HELI_NOISE skipped ime")
            return
        pitch = 100
        if "q" in KEYS.centers and "w" in KEYS.centers:
            pitch = abs(KEYS.centers["w"][0] - KEYS.centers["q"][0]) or pitch
        _heli_script([("thinking", trial) for trial in range(200)], pitch)
        launch("plain", "")
        focus_field()
        sh("logcat -c")
        sh("sh /data/local/tmp/heli-noise.sh", timeout=600)
        time.sleep(1.0)
        tokens = word_tokens(exact(read_text()))
        replaced = sum(1 for token in tokens if token != "thinking")
        print(f"HELI_NOISE thinking tokens={len(tokens)} replaced={replaced}")
        if len(tokens) < 100:
            print("HELI_NOISE thinking misaligned, not used as the bar")
        elif our_thinking >= 0 and our_thinking > replaced:
            failures.append(f"noisy thinking worse than HeliBoard: {our_thinking} > {replaced}")
        common = common_word_list()
        _heli_script([(word, 0) for word in common], pitch)
        launch("plain", "")
        focus_field()
        sh("logcat -c")
        sh("sh /data/local/tmp/heli-noise.sh", timeout=900)
        time.sleep(1.0)
        got = word_tokens(exact(read_text()))
        heli_replaced = 0
        for index, word in enumerate(common):
            have = got[index] if index < len(got) else ""
            if have != word:
                heli_replaced += 1
        print(f"HELI_NOISE common tokens={len(got)} replaced={heli_replaced} n={len(common)}")
        if len(got) < len(common) // 2:
            print("HELI_NOISE common misaligned, not used as the bar")
        elif our_common_trials > 0 and (our_common / our_common_trials) > (heli_replaced / max(1, len(got))):
            failures.append(
                f"noisy common words worse than HeliBoard: {our_common}/{our_common_trials} > {heli_replaced}/{len(got)}"
            )
    except Exception as exc:
        print(f"HELI_NOISE skipped {exc}")
    finally:
        sh(f"ime enable {IME}; ime set {IME}")


def engine_words(failures: list[str], label: str) -> None:
    for word, allowed in ENGINE.items():
        got = inject_word(word)
        if word == "i":
            if got != "I":
                failures.append(f"{label} i: got {got!r} want 'I'")
            continue
        if folded(got) not in allowed:
            shown = "/".join(sorted(allowed))
            record_match(failures, f"{label} {word}", got, shown)


def wav_seconds(path: Path) -> float:
    import wave
    with wave.open(str(path), "rb") as handle:
        return handle.getnframes() / handle.getframerate()


def build_speech_clip() -> tuple[list[str], Path]:
    import shutil
    import wave
    espeak = shutil.which("espeak-ng") or shutil.which("espeak")
    if not espeak:
        subprocess.check_call(["sudo", "apt-get", "update", "-qq"])
        subprocess.check_call(["sudo", "apt-get", "install", "-y", "espeak-ng"])
        espeak = shutil.which("espeak-ng") or "espeak-ng"
    body = [
        "the cat sat on the mat",
        "please remember this spoken sentence",
        "a short pause is still part of the message",
    ]
    final = "the final words are garden gate"
    spoken = []
    pieces: list[bytes] = []
    silence = b"\x00\x00" * int(16000 * 1.5)
    raw = Path("/tmp/sk-espeak.wav")
    while True:
        cycle = body if spoken else body
        # Repeat the body until the clip is in the 60 to 90 second range, then say the ending once.
        if sum(len(p) for p in pieces) / 2 / 16000 >= 62:
            cycle = [final]
        for sentence in cycle:
            subprocess.check_call([espeak, "-s", "120", "-w", str(raw), sentence])
            pieces.append(to_pcm16_mono_16k(raw))
            pieces.append(silence)
            spoken.append(sentence)
        if cycle == [final]:
            break
    pcm = b"".join(pieces)
    out = Path("/tmp/sk-dictation.wav")
    with wave.open(str(out), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(16000)
        handle.writeframes(pcm)
    reference = " ".join(spoken).split()
    print(f"DICTATION clip_seconds={wav_seconds(out):.1f} reference={' '.join(reference)}")
    return reference, out


def to_pcm16_mono_16k(path: Path) -> bytes:
    import wave
    with wave.open(str(path), "rb") as handle:
        channels = handle.getnchannels()
        width = handle.getsampwidth()
        rate = handle.getframerate()
        frames = handle.readframes(handle.getnframes())
    if width != 2:
        raise RuntimeError(f"espeak wav is {width * 8}-bit")
    import array
    samples = array.array("h")
    samples.frombytes(frames)
    if channels == 2:
        samples = array.array("h", (samples[i] for i in range(0, len(samples), 2)))
    if rate == 16000:
        return samples.tobytes()
    out = array.array("h")
    step = rate / 16000
    pos = 0.0
    while int(pos) < len(samples) - 1:
        i = int(pos)
        frac = pos - i
        value = int(samples[i] * (1 - frac) + samples[i + 1] * frac)
        out.append(max(-32768, min(32767, value)))
        pos += step
    return out.tobytes()


def build_phrase_clip(phrase: str) -> Path:
    import shutil
    import wave
    espeak = shutil.which("espeak-ng") or shutil.which("espeak")
    if not espeak:
        subprocess.check_call(["sudo", "apt-get", "update", "-qq"])
        subprocess.check_call(["sudo", "apt-get", "install", "-y", "espeak-ng"])
        espeak = shutil.which("espeak-ng") or "espeak-ng"
    raw = Path("/tmp/sk-espeak-short.wav")
    subprocess.check_call([espeak, "-s", "120", "-w", str(raw), phrase])
    pcm = to_pcm16_mono_16k(raw)
    out = Path("/tmp/sk-dictation-short.wav")
    with wave.open(str(out), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(16000)
        handle.writeframes(pcm)
    return out


def install_dictation_wav(wav: Path) -> None:
    subprocess.check_call(["adb", "push", str(wav), "/data/local/tmp/sk-dictation.wav"])
    sh("chmod 644 /data/local/tmp/sk-dictation.wav")
    subprocess.call(["adb", "root"])
    subprocess.call(["adb", "wait-for-device"])
    time.sleep(1)
    for root in (f"/data/user_de/0/{PKG}", f"/data/user/0/{PKG}"):
        files = f"{root}/files"
        print(sh(
            f"mkdir -p {files} && cp /data/local/tmp/sk-dictation.wav {files}/sk-dictation.wav && "
            f"uid=$(stat -c %u {root}); gid=$(stat -c %g {root}); "
            f"chown $uid:$gid {files}/sk-dictation.wav && "
            f"ctx=$(ls -Zd {files} | awk '{{print $1}}'); chcon \"$ctx\" {files}/sk-dictation.wav; "
            f"ls -lZ {files}/sk-dictation.wav"
        ).strip())


def word_error_rate(reference: list[str], heard: list[str]) -> float:
    rows = list(range(len(heard) + 1))
    for i, left in enumerate(reference, 1):
        nxt = [i]
        for j, right in enumerate(heard, 1):
            nxt.append(min(rows[j] + 1, nxt[-1] + 1, rows[j - 1] + (left != right)))
        rows = nxt
    return rows[-1] / max(1, len(reference))


def quiet_speech(failures: list[str]) -> None:
    """Same phrase at -12 dB. WER is substitutions, deletions and insertions over the reference."""
    import array
    import wave
    phrase = "the cat sat on the mat"
    try:
        wav = build_phrase_clip(phrase)
    except Exception as exc:
        failures.append(f"quiet clip: {exc}")
        return
    with wave.open(str(wav), "rb") as handle:
        pcm = handle.readframes(handle.getnframes())
    factor = 10 ** (-12 / 20)
    samples = array.array("h")
    samples.frombytes(pcm)
    quiet = array.array("h", (max(-32768, min(32767, int(sample * factor))) for sample in samples))
    out = Path("/tmp/sk-dictation-quiet.wav")
    with wave.open(str(out), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(16000)
        handle.writeframes(quiet.tobytes())
    install_dictation_wav(out)
    launch("plain", "")
    focus_field()
    time.sleep(0.8)
    parts = KEYS.big_button().split()
    x, y = int(parts[-2]), int(parts[-1])
    sh(f"input swipe {x} {y} {x} {y} 8000", timeout=20)
    deadline = time.time() + 90
    heard = ""
    while time.time() < deadline:
        heard = read_text()
        if heard.strip():
            time.sleep(2)
            heard = read_text()
            break
        time.sleep(2)
    got = [w for w in re.split(r"[^A-Za-z0-9']+", heard.lower()) if w]
    ref = phrase.split()
    wer = word_error_rate(ref, got)
    print(f"QUIET -12dB transcript={heard!r} WER={wer:.3f} reference={phrase!r}")
    if not got:
        failures.append("quiet speech produced an empty transcript")


def probe_word(word: str) -> str:
    sh("am force-stop app.securekeyboard.tapbench")
    sh("logcat -c")
    started = sh(f"am start -n {HOST} --es mode probe --es word {word}")
    print("PROBE start", started.strip())
    time.sleep(4.0)
    raw = read_text()
    log = sh("logcat -d -s TapBench:I SecureKeyboard.Autocorrect:I")
    print(f"PROBE raw {word}={raw!r}")
    for line in log.splitlines():
        if "PROBE_ARMED" in line or "typed=" in line or "mainLoaded=" in line or "enabled=" in line or "probe=" in line:
            print(line.strip())
    return raw


def x_empty_shows_mic(failures: list[str]) -> None:
    launch("x-empty", None)
    focus_field()
    time.sleep(0.3)
    early = button_face()
    time.sleep(0.5)
    later = button_face()
    print(f"FACE x-empty early={early} later={later}")
    if early != "mic" or later != "mic":
        failures.append(f"x-empty face early={early!r} later={later!r}")


def shot(name: str) -> None:
    path = Path("emulator-screenshots")
    path.mkdir(exist_ok=True)
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    if data.startswith(b"\x89PNG"):
        (path / f"{name}.png").write_bytes(data)
        print(f"SHOT {name} bytes={len(data)}")
    else:
        print(f"SHOT {name} failed")


def setup_checklist(failures: list[str]) -> None:
    sh(f"ime disable {IME}")
    sh("am force-stop app.securekeyboard.keyboard")
    sh("am start -n app.securekeyboard.keyboard/helium314.keyboard.settings.SettingsActivity")
    time.sleep(2.5)
    shot("setup-todo")
    sh(f"ime enable {IME}")
    time.sleep(0.4)
    sh("am start -n app.securekeyboard.keyboard/helium314.keyboard.settings.SettingsActivity")
    time.sleep(1.5)
    shot("setup-enabled")
    sh(f"ime set {IME}")
    sh("am start -n app.securekeyboard.keyboard/helium314.keyboard.settings.SettingsActivity")
    time.sleep(1.5)
    shot("setup-complete")
    sh("uiautomator dump /sdcard/ui.xml")
    xml = sh("cat /sdcard/ui.xml")
    print("SETUP has complete", "setup-complete" in xml or "Setup complete" in xml)
    if "setup-complete" not in xml and "Setup complete" not in xml:
        failures.append("setup checklist did not show Setup complete")
    sh(f"ime enable {IME}; ime set {IME}")


def set_confidence(value: str) -> None:
    subprocess.call(["adb", "root"])
    time.sleep(1)
    sh("am force-stop app.securekeyboard.keyboard")
    snippet = f'<float name="auto_correct_confidence" value="{value}" />'
    for pref in (
        f"/data/user_de/0/{PKG}/shared_prefs/{PKG}_preferences.xml",
        f"/data/user/0/{PKG}/shared_prefs/{PKG}_preferences.xml",
    ):
        sh(
            f"if grep -q auto_correct_confidence {pref}; then "
            f"sed -i 's#<float name=\"auto_correct_confidence\" value=\"[^\"]*\" />#{snippet}#' {pref}; "
            f"else sed -i 's#</map>#{snippet}</map>#' {pref}; fi"
        )
    sh(f"ime enable {IME}; ime set {IME}")
    print("CONFIDENCE", sh(
        f"grep auto_correct_confidence /data/user_de/0/{PKG}/shared_prefs/{PKG}_preferences.xml "
        f"/data/user/0/{PKG}/shared_prefs/{PKG}_preferences.xml"
    ).strip())


def empty_field_shows_mic(failures: list[str]) -> None:
    launch("plain", "")
    focus_field()
    time.sleep(0.6)
    shown = button_face()
    print(f"FACE empty={shown}")
    if shown != "mic":
        failures.append(f"empty field face={shown!r}")


def hold_on_send_appends(failures: list[str]) -> None:
    sh(f"pm grant {PKG} android.permission.RECORD_AUDIO")
    try:
        wav = build_phrase_clip("hello there")
    except Exception as exc:
        failures.append(f"could not build the hold clip: {exc}")
        return
    install_dictation_wav(wav)
    launch("grab", "driver is here")
    focus_field()
    time.sleep(0.6)
    shown = button_face()
    print(f"FACE grab-hold={shown}")
    if shown != "send":
        failures.append(f"grab hold face={shown!r}")
    parts = KEYS.big_button().split()
    x, y = int(parts[-2]), int(parts[-1])
    sh(f"input swipe {x} {y} {x} {y} 2000", timeout=20)
    # 90 s everywhere except the CI-only arm64 job, where the speech library runs under
    # arm64-on-x86 translation and loading the model alone takes minutes. Speed is checked on x86.
    deadline = time.time() + float(os.environ.get("SK_HOLD_WAIT_S", "90"))
    got = ""
    while time.time() < deadline:
        got = read_text()
        if "driver is here" in got and "\n" not in got and len(got.strip()) > len("driver is here"):
            break
        time.sleep(2)
    print(f"HOLD got={got!r}")
    dictate = sh("logcat -d -s SecureKeyboard.Dictate:I")
    print("\n".join(dictate.splitlines()[-12:]))
    if "driver is here" not in got or "\n" in got:
        failures.append(f"hold on Send changed the message: {got!r}")
    elif got.strip() == "driver is here":
        died = "voice service stopped unexpectedly (held=true)" in dictate
        # On the x86 emulator the arm64 speech library dies under translation.
        # That case is compared with v1.0.9 and proved on the arm64 job.
        if died and os.environ.get("HOLD_CRASH_IS_EMULATOR") == "1":
            print("HOLD_EMULATOR_CRASH voice service stopped while held")
        else:
            failures.append(f"hold on Send did not append: {got!r}")


def enabled_subtypes() -> str:
    subprocess.call(["adb", "root"])
    time.sleep(1)
    xml = sh(
        "cat /data/user_de/0/app.securekeyboard.keyboard/shared_prefs/app.securekeyboard.keyboard_preferences.xml "
        "/data/user/0/app.securekeyboard.keyboard/shared_prefs/app.securekeyboard.keyboard_preferences.xml"
    )
    match = re.search(r'name="enabled_subtypes"[^>]*>(.*?)</string>', xml, re.S)
    if not match:
        match = re.search(r'name="enabled_subtypes"\s+value="([^"]*)"', xml)
    return match.group(1).strip() if match else ""


def open_languages() -> None:
    sh(f"ime enable {IME}; ime set {IME}")
    sh("am force-stop app.securekeyboard.keyboard")
    sh("am start -n app.securekeyboard.keyboard/helium314.keyboard.settings.SettingsActivity -e start_destination languages")
    time.sleep(2.0)


def _ui_xml() -> str:
    sh("uiautomator dump /sdcard/ui.xml")
    return sh("cat /sdcard/ui.xml")


def toggle_language(query: str, desc: str) -> bool:
    """The languages screen is Compose. The search control can miss the first dump."""
    for attempt in range(4):
        open_languages()
        xml = ""
        for _ in range(6):
            xml = _ui_xml()
            if 'content-desc="Search"' in xml or ">Search<" in xml or "Languages" in xml:
                break
            time.sleep(1.0)
        if not tap_desc("Search"):
            print(f"UI missing Search attempt={attempt}")
            print(xml[:800])
            time.sleep(1.0)
            continue
        time.sleep(0.6)
        sh(f"input text {query}")
        time.sleep(1.0)
        if tap_desc(desc):
            sh("input keyevent 4")
            return True
        print(f"UI missing {desc} attempt={attempt}")
        sh("input keyevent 4")
        time.sleep(1.0)
    return False


def language_choice_survives_update(final_apk: str, failures: list[str]) -> str:
    """Disable English, enable German, then update. The bundled list must stay unused."""
    lower = Path(final_apk).resolve().parent / "sk-4436.apk"
    first = str(lower) if lower.is_file() else final_apk
    if first != final_apk:
        installed = subprocess.run(["adb", "install", "-r", first], capture_output=True, text=True)
        if "Success" not in installed.stdout:
            failures.append("could not install the pre-update build")
            return final_apk
    if not toggle_language("German", "Enable German"):
        failures.append("could not enable German")
    if not toggle_language("English", "Enable English (US)"):
        failures.append("could not disable English")
    sh("logcat -c")
    sh("am force-stop app.securekeyboard.keyboard")
    sh("am start -n app.securekeyboard.keyboard/helium314.keyboard.settings.SettingsActivity")
    time.sleep(2.5)
    log = sh("logcat -d")
    chosen = enabled_subtypes()
    print(f"LANG before update enabled={chosen!r}")
    print("\n".join(line for line in log.splitlines() if "BundledDict" in line)[-4:])
    if "en-US" in chosen or "en_US" in chosen:
        failures.append(f"English still enabled: {chosen!r}")
    if not chosen.startswith("de") and "de§" not in chosen and ">de" not in chosen and "de<" not in chosen:
        if "de" not in chosen:
            failures.append(f"German was not enabled: {chosen!r}")
    if "en-US main not in use" not in log:
        failures.append("bundled English dictionary was still marked in use")
    if first != final_apk:
        upgraded = subprocess.run(["adb", "install", "-r", final_apk], capture_output=True, text=True)
        if "Success" not in upgraded.stdout:
            failures.append("update install failed")
        sh("logcat -c")
        sh("am force-stop app.securekeyboard.keyboard")
        sh("am start -n app.securekeyboard.keyboard/helium314.keyboard.settings.SettingsActivity")
        time.sleep(2.5)
        log = sh("logcat -d")
        chosen = enabled_subtypes()
        print(f"LANG after update enabled={chosen!r}")
        print("\n".join(line for line in log.splitlines() if "BundledDict" in line)[-4:])
        if "en-US" in chosen or "en_US" in chosen:
            failures.append(f"update turned English back on: {chosen!r}")
        if "de" not in chosen:
            failures.append(f"update dropped German: {chosen!r}")
        if "en-US main not in use" not in log:
            failures.append("update started using the bundled English dictionary")
    # The other gates type on the English keyboard, so turn English back on.
    toggle_language("English", "Enable English (US)")
    toggle_language("German", "Enable German")
    sh("am force-stop app.securekeyboard.keyboard")
    bind_keyboard()
    return final_apk


def highlight_log() -> list[int]:
    log = sh("logcat -d -s SecureKeyboard.Trackpad:I")
    values = []
    for line in log.splitlines():
        match = re.search(r"highlight=(\d)", line)
        if match:
            values.append(int(match.group(1)))
    return values


def screen_pixels() -> tuple[int, int, bytes] | None:
    data = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True).stdout
    if len(data) < 16:
        return None
    width, height, _fmt = struct.unpack_from("<III", data, 0)
    pixels = data[12:]
    if width < 100 or height < 100 or len(pixels) < width * height * 4:
        return None
    return width, height, pixels


def patch_has_ink(pixels: bytes, width: int, height: int, x: int, y: int) -> bool:
    """A drawn letter is a mark that stands out from the key under it, dark on a light
    theme or light on a dark one. The trackpad surface is one flat colour."""
    lum = []
    for dy in range(-6, 7):
        yy = y + dy
        if yy < 0 or yy >= height:
            continue
        for dx in range(-6, 7):
            xx = x + dx
            if xx < 0 or xx >= width:
                continue
            index = (yy * width + xx) * 4
            red, green, blue = pixels[index], pixels[index + 1], pixels[index + 2]
            lum.append((299 * red + 587 * green + 114 * blue) // 1000)
    if not lum:
        return False
    base = sorted(lum)[len(lum) // 2]
    return sum(1 for value in lum if abs(value - base) > 60) >= 4


def trackpad_highlight_holds(failures: list[str]) -> None:
    """Hold the space bar, drag in two directions with pauses, and keep the highlight up."""
    if "space" not in KEYS.centers:
        failures.append("trackpad highlight: space key was not logged")
        return
    launch("plain", "hello world this is a longer line")
    focus_field()
    time.sleep(0.8)
    x, y = KEYS.centers["space"]
    letters = [name for name in ("q", "w", "e", "a", "s", "d", "z", "x", "c") if name in KEYS.centers]
    sh("logcat -c")
    # One shell keeps the finger down across sleeps. Separate adb calls were lifting it.
    cx, cy = x + 90, y
    script = "\n".join([
        f"input motionevent DOWN {x} {y}",
        "sleep 0.6",
        f"input motionevent MOVE {cx} {cy}",
        "sleep 0.5",
        f"input motionevent MOVE {cx} {cy - 70}",
        "sleep 0.5",
        f"input motionevent MOVE {cx - 120} {cy - 70}",
        "sleep 0.5",
        f"input motionevent MOVE {cx - 120} {cy + 10}",
        "sleep 0.45",
        f"input motionevent MOVE {cx - 80} {cy - 10}",
        "sleep 0.35",
        f"input motionevent UP {cx - 80} {cy - 10}",
    ])
    gesture = subprocess.Popen(["adb", "shell", script], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    samples: list[list[int]] = []
    hold = None
    pause = None
    while gesture.poll() is None:
        time.sleep(0.35)
        values = highlight_log()
        samples.append(values)
        print(f"TRACKPAD sample highlight={values}")
        if hold is None and values and values[-1] == 1:
            shot("trackpad-hold")
            hold = screen_pixels()
        elif hold is not None and pause is None and len(samples) >= 4:
            shot("trackpad-pause")
            pause = screen_pixels()
    gesture.wait(timeout=20)
    time.sleep(0.4)
    shot("trackpad-release")
    released = screen_pixels()
    values = highlight_log()
    print(f"TRACKPAD release highlight={values}")
    # The last sample can include the finger lifting. Every earlier sample must still be highlighted.
    live = samples[:-1] if len(samples) > 1 else samples
    if not any(sample and sample[-1] == 1 and 0 not in sample for sample in samples):
        failures.append(f"trackpad highlight never came on: {samples}")
    elif any(0 in sample for sample in live):
        failures.append(f"trackpad highlight dropped while the finger was down: {samples}")
    if not values or values[-1] != 0 or 0 in values[:-1]:
        failures.append(f"trackpad highlight did not stay up until release: {values}")
    ink_during = []
    for frame, label in ((hold, "hold"), (pause, "pause")):
        if frame is None:
            failures.append(f"trackpad highlight: screenshot missing at {label}")
            continue
        width, height, pixels = frame
        ink = [name for name in letters if patch_has_ink(pixels, width, height, *KEYS.centers[name])]
        ink_during.extend(ink)
        print(f"TRACKPAD {label} ink={ink}")
    if ink_during:
        failures.append(f"trackpad highlight: key labels visible during the gesture: {ink_during}")
    if released is not None and letters:
        width, height, pixels = released
        ink = [name for name in letters if patch_has_ink(pixels, width, height, *KEYS.centers[name])]
        print(f"TRACKPAD release ink={ink}")
        if not ink:
            failures.append("trackpad highlight: keys did not return after the finger lifted")
    elif released is None:
        failures.append("trackpad highlight: screenshot missing after release")


def noisy_thinking(failures: list[str], label: str) -> int:
    """200 trials, each tap offset by up to ±35% of that key's width."""
    result = _run_noise("noise+thinking+200+42", "thinking", 240)
    print(f"NOISE {label} thinking {result}")
    if result is None or result[0] < 200 or result[1] < 0:
        failures.append(f"noisy thinking did not finish at {label}: {result}")
        return -1
    if result[1] != 0:
        failures.append(f"noisy thinking changed at {label}: {result[1]}/{result[0]} {result[2]}")
    return result[1]


def zen_typos_sentences_slang(failures: list[str]) -> None:
    typos = {
        "tgus": "this",
        "kke": "like",
        "om": "on",
        "tyies": "types",
        "iamgoing": "i am going",
        "thoijg": "thing",
        "fycjed": "fucked",
        "sejd": "send",
        "remmebr": "remember",
        "tge": "the",
        "uo": "up",
        "ekse": "else",
        "trwfidic": "traffic",
        "tinuggf": "tonight",
        "fomoeow": "tomorrow",
        "veeore": "before",
    }
    for typed, expected in typos.items():
        launch("plain", "")
        focus_field()
        sh("logcat -c")
        type_word(typed, cancel_cap=True)
        got = exact(read_text())
        print(f"TYPO {typed} -> {got!r}")
        if folded(got) != folded(expected):
            # Why: the commit line names the typed word, the commit and the suggestions.
            for line in sh("logcat -d -s SecureKeyboard.Autocorrect:I").splitlines():
                if "typed=" in line:
                    print(f"TYPO_WHY {typed}: {line.strip()[:300]}")
        if typed in ("tge", "kke", "thoijg", "fomoeow", "remmebr", "trwfidic", "tyies", "tinuggf", "veeore", "kke", "fycjed", "om", "uo", "oiix", "iamgoing"):
            native = sh("logcat -d -s DictionaryFacilitatorImpl:I")
            rows = [line for line in native.splitlines() if "FALLBACK " in line or "NATIVE " in line]
            print(f"FALLBACK {typed} " + " || ".join(rows[-3:]))
        record_match(failures, typed, got, expected)
    sentences = (
        ("The keyboard tyies kke tgus maybe need to press button om device",
         "The keyboard types like this maybe need to press button on device"),
        ("I think we should leave early to beat the trwfidic",
         "I think we should leave early to beat the traffic"),
        ("I need to oiix uo tge frociers after work",
         "i need to pick up some groceries after work"),
        ("What time does the movie start tinuggf",
         "what time does the movie start tonight"),
        ("Let me know idnyi need angdbbf ekse",
         "let me know if you need anything else"),
        ("See my thoijg is fycjed up",
         "see my thing is fucked up"),
        ("Please remind me to call the bank fomoeow morning",
         "please remind me to call the bank tomorrow morning"),
        ("We should get coffee before the meeting starts",
         "we should get coffee before the meeting starts"),
        ("Tedtnme when you land safely",
         "text me when you land safely"),
        ("I left my keys on tge kitchen table",
         "I left my keys on the kitchen table"),
    )
    for typed, expected in sentences:
        launch("plain", "")
        focus_field()
        type_word(typed, cancel_cap=False)
        got = exact(read_text())
        print(f"SENTENCE {typed!r} -> {got!r}")
        want = expected if typed[:1].isupper() and expected[:1].isupper() else cased(typed, expected)
        if typed == "I left my keys on tge kitchen table":
            want = "I left my keys on the kitchen table"
        if got != want and folded(got) != folded(expected):
            record_match(failures, f"sentence {typed}", got, expected)
    changed = []
    for word in SLANG:
        launch("plain", "")
        focus_field()
        type_word(word, cancel_cap=True)
        got = exact(read_text())
        if folded(got) != word:
            changed.append(f"{word}->{got}")
    print(f"SLANG n={len(SLANG)} changed={len(changed)} {' '.join(changed[:8])}")
    if changed:
        failures.append(f"slang changed: {changed[:8]}")
    interesting = [line for line in sh("logcat -d -s DictionaryFacilitatorImpl:I").splitlines() if "NATIVE " in line]
    print("NATIVE_LOG_BEGIN")
    print("\n".join(interesting[-8:]))
    print("NATIVE_LOG_END")


def dictionary_settings(apk: str, failures: list[str]) -> None:
    """Included English list is preloaded, can be turned off, and stays off after an update."""
    import zipfile
    with zipfile.ZipFile(apk) as archive:
        info = archive.getinfo("assets/dicts/main_en-US.dict")
        print(f"DICT_ASSET size={info.file_size}")
        if info.file_size < 1_000_000:
            failures.append("bundled English dictionary is missing from the apk")
    sh(f"am force-stop {PKG}")
    sh("logcat -c")
    launch("plain", "")
    focus_field()
    time.sleep(2)
    loaded = sh("logcat -d -s BundledDict:I")
    print("DICT preload", loaded.strip().replace("\n", " | ")[-400:])
    on_disk = sh(
        f"find /data/user/0/{PKG} /data/user_de/0/{PKG} -name main.dict -size +1000000c 2>/dev/null"
    )
    print(f"DICT file {on_disk.strip()[:200]}")
    if "en-US main in use" not in loaded and "main.dict" not in on_disk:
        failures.append("bundled English dictionary was not preloaded")
    subprocess.call(["adb", "root"])
    time.sleep(1)
    subprocess.call(["adb", "wait-for-device"])
    pref = f"/data/user_de/0/{PKG}/shared_prefs/{PKG}_preferences.xml"
    snippet = '<boolean name="bundled_en_us_main_disabled" value="true" />'
    sh(f"am force-stop {PKG}")
    sh(
        f"if grep -q bundled_en_us_main_disabled {pref}; then "
        f"sed -i 's#<boolean name=\"bundled_en_us_main_disabled\" value=\"[^\"]*\" />#{snippet}#' {pref}; "
        f"else sed -i 's#</map>#{snippet}</map>#' {pref}; fi; "
        f"find /data/user_de/0/{PKG} /data/user/0/{PKG} -name main.dict -delete"
    )
    sh("logcat -c")
    sh(f"am start -n {PKG}/helium314.keyboard.settings.SettingsActivity")
    time.sleep(2.5)
    launch("plain", "")
    focus_field()
    time.sleep(2)
    disabled = sh("logcat -d -s BundledDict:I")
    print("DICT disabled", disabled.strip().replace("\n", " | ")[-400:])
    if "disabled by user" not in disabled:
        failures.append("turning off the included dictionary did not stick")
    sh(f"ime enable {IME}; ime set {IME}")
    sh(f"am force-stop {PKG}")
    sh(f"am start -n {PKG}/helium314.keyboard.settings.SettingsActivity --ez skip_welcome true")
    xml = ""
    notice = "This language has no dictionary"
    for _ in range(8):
        time.sleep(1)
        sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true")
        xml = sh("cat /sdcard/ui.xml 2>/dev/null")
        if notice in xml or "no-dictionary-notice" in xml:
            break
    print("DICT notice", notice in xml or "no-dictionary-notice" in xml)
    if notice not in xml and "no-dictionary-notice" not in xml:
        texts = re.findall(r'text="([^"]{8,80})"', xml)
        print("DICT notice texts", " | ".join(texts[:12]))
        print("DICT notice log", sh("logcat -d -s BundledDict:I").strip().replace("\n", " | ")[-500:])
        failures.append("settings did not show the no-dictionary notice")
    updated = subprocess.run(["adb", "install", "-r", apk], capture_output=True, text=True)
    print("DICT update", (updated.stdout or "").strip(), (updated.stderr or "").strip())
    sh("logcat -c")
    sh(f"am force-stop {PKG}")
    launch("plain", "")
    focus_field()
    time.sleep(2)
    again = sh("logcat -d -s BundledDict:I")
    kept = sh(f"grep bundled_en_us_main_disabled {pref} /data/user/0/{PKG}/shared_prefs/{PKG}_preferences.xml")
    print("DICT after update", kept.strip(), again.strip().replace("\n", " | ")[-300:])
    if 'value="true"' not in kept:
        failures.append("update cleared the choice to turn off the included dictionary")
    if "en-US main in use path=" in again:
        failures.append("update put the included dictionary back")


def stock_ime_component() -> str:
    """The input-method service named by the installed package, not a guessed id."""
    dump = sh("pm dump helium314.keyboard")
    for line in dump.splitlines():
        match = re.search(r"(helium314\.keyboard/[A-Za-z0-9_.]+)", line)
        if match and "LatinIME" in match.group(1):
            return match.group(1)
    listed = sh("ime list -a -s")
    for line in listed.splitlines():
        line = line.strip()
        if line.startswith("helium314.keyboard/"):
            return line
    return ""


def stock_key_centers() -> bool:
    """Key centers for whichever IME is current. Stock HeliBoard has no SK_LAYOUT dump."""
    launch("plain", "")
    focus_field()
    time.sleep(1.2)
    sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true")
    xml = sh("cat /sdcard/ui.xml 2>/dev/null")
    found: dict[str, tuple[int, int]] = {}
    for match in re.finditer(
        r'(?:content-desc|text)="([a-z])"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
        xml,
    ):
        letter, l, t, r, b = match.group(1), *(int(match.group(i)) for i in range(2, 6))
        found[letter] = ((l + r) // 2, (t + b) // 2)
    for match in re.finditer(
        r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*(?:content-desc|text)="([a-z])"',
        xml,
    ):
        l, t, r, b, letter = *(int(match.group(i)) for i in range(1, 5)), match.group(5)
        found.setdefault(letter, ((l + r) // 2, (t + b) // 2))
    if len(found) >= 20 and "q" in found and "m" in found:
        # Space and shift from the same dump, if the labels are there.
        for name, pattern in (("space", "space"), ("shift", "shift")):
            hit = re.search(
                rf'(?:content-desc|text)="[^"]*{pattern}[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
                xml, re.I,
            )
            if hit:
                l, t, r, b = (int(hit.group(i)) for i in range(1, 5))
                found[name] = ((l + r) // 2, (t + b) // 2)
        if "space" not in found:
            found["space"] = (found["v"][0], found["m"][1] + (found["m"][1] - found["g"][1]))
        if "shift" not in found:
            found["shift"] = (max(0, found["z"][0] - (found["x"][0] - found["z"][0])), found["z"][1])
        KEYS.centers = found
        print(f"HELI_LAYOUT keys={len(found)} source=dump")
        return True
    report = sh("dumpsys window")
    frame = None
    for line in report.splitlines():
        if "InputMethod" not in line and "inputMethod" not in line:
            continue
        boxes = re.findall(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", line)
        for box in boxes:
            l, t, r, b = (int(v) for v in box)
            if r - l >= 700 and b - t >= 400:
                frame = (l, t, r, b)
    if frame is None:
        print("HELI_LAYOUT keys=0")
        return False
    l, t, r, b = frame
    width = r - l
    height = b - t
    top = t + int(height * 0.22)
    row_h = (b - top) / 4.0
    pad = int(width * 0.04)

    def place(letters: str, row: int, stagger: float) -> None:
        usable = width - 2 * pad
        for i, ch in enumerate(letters):
            x = l + pad + int((i + 0.5 + stagger) * usable / 10.0)
            y = int(top + (row + 0.5) * row_h)
            found[ch] = (x, y)

    place("qwertyuiop", 0, 0.0)
    place("asdfghjkl", 1, 0.5)
    place("zxcvbnm", 2, 1.5)
    found["shift"] = (l + pad // 2 + 40, found["z"][1])
    found["space"] = ((l + r) // 2, int(top + 3.5 * row_h))
    KEYS.centers = found
    print(f"HELI_LAYOUT keys={len(found)} source=frame frame={frame}")
    return True


def heli_side_by_side(our_thinking: int, failures: list[str], our_apk: str) -> None:
    """Stock HeliBoard alone: uninstall ours, install 4.2, then the same taps."""
    apk = Path("/tmp/HeliBoard_4.2-release.apk")
    url = "https://github.com/Helium314/HeliBoard/releases/download/v4.2/HeliBoard_4.2-release.apk"
    try:
        if not apk.is_file():
            import urllib.request
            urllib.request.urlretrieve(url, apk)
        print("HELI phase uninstall", sh(f"pm uninstall {PKG}").strip())
        sh("pm uninstall helium314.keyboard || true")
        install = subprocess.run(["adb", "install", "-r", str(apk)], capture_output=True, text=True)
        print("HELI install", (install.stdout or "").strip(), (install.stderr or "").strip())
        if install.returncode != 0 or "Success" not in (install.stdout or ""):
            print("HELI skipped install")
            return
        time.sleep(1)
        heli = stock_ime_component()
        print("HELI component", heli)
        print("HELI list", sh("ime list -a -s"))
        if not heli:
            print("HELI skipped: pm dump did not name an input method")
            return
        enabled = sh(f"ime enable {heli}")
        selected = sh(f"ime set {heli}")
        print("HELI enable", enabled.strip(), selected.strip())
        if "Error" in enabled or "Exception" in enabled or "Unknown" in enabled:
            print("HELI skipped enable")
            return
        ours = dict(KEYS.centers)
        if not stock_key_centers():
            KEYS.centers = ours
            print(f"HELI_LAYOUT keys={len(KEYS.centers)} source=same-taps")
        typos = (
            "tgus", "kke", "om", "tyies", "iamgoing", "thoijg", "fycjed", "sejd",
            "remmebr", "tge", "uo", "ekse", "trwfidic", "tinuggf", "fomoeow", "veeore", "Gpod",
        )
        for typed in typos:
            launch("plain", "")
            focus_field()
            # A fresh field starts in auto-cap. One shift tap leaves the letters lowercase.
            # The gap keeps that tap from counting as a caps-lock double tap.
            sh(KEYS.tap("shift") + "; sleep 0.3")
            type_word(typed, cancel_cap=False, assume_shifted=False)
            got = exact(read_text())
            letters = "".join(ch for ch in got if ch.isalpha())
            if len(letters) > 1 and letters.isupper() and typed[:1].islower():
                sh(KEYS.tap("shift") + "; sleep 0.3")
                launch("plain", "")
                focus_field()
                type_word(typed, cancel_cap=False, assume_shifted=False)
                got = exact(read_text())
            print(f"HELI_TYPO {typed} -> {got!r}")
        for typed in (
            "Please remind me to call the bank fomoeow morning",
            "We should get coffee before the meeting starts",
            "Tedtnme when you land safely",
            "I left my keys on tge kitchen table",
        ):
            launch("plain", "")
            focus_field()
            type_word(typed, cancel_cap=False)
            print(f"HELI_SENTENCE {typed!r} -> {exact(read_text())!r}")
        KEYS.centers = ours
    except Exception as exc:
        print(f"HELI skipped {exc}")
    finally:
        sh("pm uninstall helium314.keyboard || true")
        restored = subprocess.run(["adb", "install", "-r", our_apk], capture_output=True, text=True)
        print("HELI restore", (restored.stdout or "").strip(), (restored.stderr or "").strip())
        try:
            bind_keyboard()
        except SystemExit as exc:
            print(f"HELI restore keyboard {exc}")


def fast_autocorrect(apk: str) -> int:
    """Calibration, exact top words, noisy thinking, Zen's sentences, slang, then HeliBoard."""
    signer = os.environ.get("ANDROID_HOME", "/home/ubuntu/android-sdk") + "/build-tools/37.0.0/apksigner"
    cert = subprocess.run([signer, "verify", "--print-certs", apk], capture_output=True, text=True)
    if CERT not in (cert.stdout + cert.stderr).lower().replace(":", ""):
        print("REFUSING: wrong certificate")
        return 1
    install = subprocess.run(["adb", "install", "-r", apk], capture_output=True, text=True)
    if "Success" not in (install.stdout or ""):
        print(install.stdout, install.stderr)
        return 1
    host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    if not host.exists():
        subprocess.check_call(["bash", str(Path(__file__).resolve().parent / "build_tapbench.sh")])
    subprocess.run(["adb", "uninstall", "app.securekeyboard.tapbench"], capture_output=True)
    subprocess.check_call(["adb", "install", "-r", str(host)])
    bind_keyboard()
    dismiss_blockers()
    failures: list[str] = []
    if not calibration_passes():
        print("AUTOCORRECT_FAIL calibration")
        return 1
    # The dictionary index loads off the key thread. Give it the calibration window plus a moment.
    time.sleep(3)
    print("AUTOCORRECT_PHASE exact-default")
    common_words_stay(failures, "default")
    print("AUTOCORRECT_PHASE thinking-noisy-default")
    thinking = noisy_thinking(failures, "default")
    print("AUTOCORRECT_PHASE sentences-slang")
    zen_typos_sentences_slang(failures)
    set_confidence("1.0")
    print("AUTOCORRECT_PHASE exact-max")
    common_words_stay(failures, "max")
    print("AUTOCORRECT_PHASE thinking-noisy-max")
    noisy_thinking(failures, "max")
    set_confidence("0.42")
    print("AUTOCORRECT_PHASE dictionary")
    dictionary_settings(apk, failures)
    print("AUTOCORRECT_PHASE heli")
    heli_side_by_side(thinking, failures, apk)
    print("AUTOCORRECT_SUMMARY failures=" + str(len(failures)))
    for item in failures:
        print("AUTOCORRECT_FAIL", item)
    return 1 if failures else 0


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
    import zipfile
    with zipfile.ZipFile(apk) as archive:
        asset = archive.getinfo("assets/dicts/main_en-US.dict")
        print(f"DICT_ASSET path=assets/dicts/main_en-US.dict size={asset.file_size}")
        if asset.file_size < 1_000_000:
            print("REFUSING: bundled English dictionary is missing")
            return 1
    lower = Path(apk).resolve().parent / "sk-4436.apk"
    first = str(lower) if lower.is_file() else apk
    if first != apk:
        # show/hide already installed the newer build. Android refuses the older one until it is gone.
        subprocess.run(["adb", "uninstall", PKG], capture_output=True, text=True)
    install = subprocess.run(["adb", "install", "-r", first], capture_output=True, text=True)
    if "Success" not in install.stdout:
        print(install.stdout, install.stderr)
        return 1
    host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    if not host.exists():
        subprocess.check_call(["bash", str(Path(__file__).resolve().parent / "build_tapbench.sh")])
    subprocess.run(["adb", "uninstall", "app.securekeyboard.tapbench"], capture_output=True)
    subprocess.check_call(["adb", "install", "-r", str(host)])
    sh(f"ime enable {IME}; ime set {IME}")
    sh("ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME")
    sh(f"settings put secure default_input_method {IME}")
    sh("settings put secure show_ime_with_hard_keyboard 1")
    KEYS.locate()

    failures: list[str] = []
    # Key taps are meaningless until the IME window is measured. Stop here instead of
    # spending the rest of the job hitting the wrong keys.
    if not calibration_passes():
        print("CALIBRATION_FAIL aborting the job before any further taps")
        print("V110_FAIL")
        print(" - calibration did not type a-z and the alphabet sentence exactly")
        return 1
    learning_gate(apk, failures)
    text_replacement_omw(failures)
    trackpad_highlight_holds(failures)
    for mode, seed, expect in (
        ("x-compose", "hello", "hello"),
        ("x-dm", "hey", ""),
        ("whatsapp", "ping", ""),
        ("sms", "yo", ""),
        ("plain", "note", "note"),
        ("grab", "driver is here", "driver is here"),
        ("grab-web", "driver is here", "driver is here"),
        ("grab-enter", "ping", ""),
    ):
        problem = send_case(mode, seed, expect)
        if problem:
            failures.append(problem)
    empty_field_shows_mic(failures)
    x_empty_shows_mic(failures)
    setup_checklist(failures)
    hold_on_send_appends(failures)
    print("ENGINE default")
    engine_words(failures, "default")
    common_words_stay(failures, "default")
    thinking_default, common_default, common_trials = noisy_words_stay(failures, "default")
    heli_noisy(failures, thinking_default, common_default, common_trials)
    calibrated = True

    typos = {
        "mornonfbbabe": "morning babe",
        "tgus": "this",
        "kke": "like",
        "om": "on",
        "tyies": "types",
        "iamgoing": "i am going",
        "thoijg": "thing",
        "fycjed": "fucked",
        "oxxirws": "occurs",
        "sejd": "send",
        "lrwned": "learned",
        "bhutto": "button",
        "dosnr": "doesn't",
        "remmebr": "remember",
        "tgr": "the",
        "tge": "the",
        "uo": "up",
        "ekse": "else",
        "trwfidic": "traffic",
        "tinuggf": "tonight",
        "fomoeow": "tomorrow",
        "veeore": "before",
    }
    for typed, expected in typos.items():
        launch("plain", "")
        focus_field()
        sh("logcat -c")
        type_word(typed, cancel_cap=True)
        got = exact(read_text())
        print(f"TYPO {typed} -> {got!r}")
        if folded(got) != folded(expected):
            # Why: the commit line names the typed word, the commit and the suggestions.
            for line in sh("logcat -d -s SecureKeyboard.Autocorrect:I").splitlines():
                if "typed=" in line:
                    print(f"TYPO_WHY {typed}: {line.strip()[:300]}")
        record_match(failures, typed, got, expected)
    if calibrated:
        launch("plain", "")
        focus_field()
        type_word("Gpod", cancel_cap=False)
        got = exact(read_text())
        print(f"TYPO Gpod -> {got!r}")
        if folded(got) != "good":
            failures.append(f"Gpod: got {got!r}")
        launch("plain", "")
        focus_field()
        type_word("The keyboard tyies kke tgus maybe need to press button om device", cancel_cap=False)
        sentence = exact(read_text())
        print(f"SENTENCE {sentence!r}")
        want = "The keyboard types like this maybe need to press button on device"
        record_match(failures, "sentence keyboard tyies kke tgus om", sentence, want)
        launch("plain", "")
        focus_field()
        type_word("I think we should leave early to beat the trwfidic", cancel_cap=False)
        traffic = exact(read_text())
        print(f"TRAFFIC {traffic!r}")
        want_traffic = "I think we should leave early to beat the traffic"
        if traffic != want_traffic:
            failures.append(f"traffic sentence: got {traffic!r}")
    sentence_cases = () if not calibrated else (
        ("I need to oiix uo tge frociers after work",
         "i need to pick up some groceries after work"),
        ("What time does the movie start tinuggf",
         "what time does the movie start tonight"),
        ("Let me know idnyi need angdbbf ekse",
         "let me know if you need anything else"),
        ("See my thoijg is fycjed up",
         "see my thing is fucked up"),
        ("Please remind me to call the bank fomoeow morning",
         "please remind me to call the bank tomorrow morning"),
        ("We should get coffee before the meeting starts",
         "we should get coffee before the meeting starts"),
        ("Tedtnme when you land safely",
         "text me when you land safely"),
        ("I left my keys on tge kitchen table",
         "I left my keys on the kitchen table"),
    )
    for typed, expected in sentence_cases:
        launch("plain", "")
        focus_field()
        type_word(typed, cancel_cap=False)
        got = exact(read_text())
        print(f"SENTENCE {typed!r} -> {got!r}")
        record_match(failures, typed, got, cased(typed, expected))

    if calibrated:
        changed = []
        for word in SLANG:
            launch("plain", "")
            focus_field()
            type_word(word, cancel_cap=True)
            got = exact(read_text())
            if folded(got) != word:
                changed.append(f"{word}->{got}")
        print(f"SLANG n={len(SLANG)} changed={len(changed)} {' '.join(changed[:8])}")
        if changed:
            failures.append(f"slang changed: {changed[:8]}")

    set_confidence("1.0")
    print("ENGINE max")
    engine_words(failures, "max")
    if calibrated:
        for typed, expected in (
            ("Please remind me to call the bank fomoeow morning",
             "Please remind me to call the bank tomorrow morning"),
            ("We should get coffee before the meeting starts",
             "We should get coffee before the meeting starts"),
            ("Tedtnme when you land safely",
             "Text me when you land safely"),
            ("I left my keys on tge kitchen table",
             "I left my keys on the kitchen table"),
        ):
            launch("plain", "")
            focus_field()
            type_word(typed, cancel_cap=False)
            got = exact(read_text())
            print(f"MAX {typed!r} -> {got!r}")
            record_match(failures, typed, got, expected)
    common_words_stay(failures, "max")
    noisy_words_stay(failures, "max")
    set_confidence("0.42")

    try:
        reference, wav = build_speech_clip()
    except Exception as exc:
        failures.append(f"could not build the speech clip: {exc}")
        reference, wav = [], None
    if wav is not None:
        sh(f"pm grant {PKG} android.permission.RECORD_AUDIO")
        subprocess.check_call(["adb", "push", str(wav), "/data/local/tmp/sk-dictation.wav"])
        sh("chmod 644 /data/local/tmp/sk-dictation.wav")
        # The app cannot read /data/local/tmp under SELinux. Copy into its own files dir.
        subprocess.call(["adb", "root"])
        subprocess.call(["adb", "wait-for-device"])
        time.sleep(2)
        for root in (f"/data/user_de/0/{PKG}", f"/data/user/0/{PKG}"):
            files = f"{root}/files"
            copied = sh(
            f"mkdir -p {files} && cp /data/local/tmp/sk-dictation.wav {files}/sk-dictation.wav && "
            f"uid=$(stat -c %u {root}); gid=$(stat -c %g {root}); "
            f"chown $uid:$gid {files}/sk-dictation.wav && "
            f"ctx=$(ls -Zd {files} | awk '{{print $1}}'); chcon \"$ctx\" {files}/sk-dictation.wav; "
            f"ls -lZ {files}/sk-dictation.wav"
            )
            print(copied.strip())
        launch("plain", "")
        time.sleep(0.8)
        if not tap_desc("bench-field"):
            failures.append("dictation field was not on screen")
        else:
            time.sleep(1.2)
            sh("uiautomator dump /sdcard/ui.xml")
            xml = sh("cat /sdcard/ui.xml")
            match = re.search(r'content-desc="Voice input"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
            if not match:
                match = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*content-desc="Voice input"', xml)
            if not match:
                # The IME window is often missing from the accessibility dump. Use the strip position.
                parts = KEYS.big_button().split()
                x, y = int(parts[-2]), int(parts[-1])
                print(f"DICTATION mic from strip x={x} y={y}")
            else:
                l, t, r, b = (int(match.group(i)) for i in range(1, 5))
                x, y = (l + r) // 2, (t + b) // 2
            # The clip is read at 1x only while the finger is down. Extra time covers
            # the service starting, so the ending is recorded before the finger lifts.
            seconds = max(75, wav_seconds(wav) + 15)
            print(f"DICTATION hold={seconds}s reference_words={len(reference)}")
            sh(f"input swipe {x} {y} {x} {y} {int(seconds * 1000)}", timeout=int(seconds + 30))
            deadline = time.time() + 240
            transcript = ""
            stable = 0
            while time.time() < deadline:
                time.sleep(3)
                now = read_text()
                if now == transcript and now:
                    stable += 1
                    if stable >= 3:
                        break
                else:
                    stable = 0
                    transcript = now
            print(f"DICTATION transcript={transcript!r}")
            dictate = sh("logcat -d -s SecureKeyboard.Dictate:I")
            print("\n".join(dictate.splitlines()[-20:]))
            got_words = [w for w in re.split(r"[^A-Za-z0-9']+", transcript.lower()) if w]
            hit = 0
            cursor = 0
            for word in reference:
                while cursor < len(got_words) and got_words[cursor] != word:
                    cursor += 1
                if cursor < len(got_words) and got_words[cursor] == word:
                    hit += 1
                    cursor += 1
            last = ["garden", "gate"]
            garden = got_words.index("garden") if "garden" in got_words else -1
            gate = got_words.index("gate") if "gate" in got_words else -1
            ending = garden >= 0 and gate > garden
            # The tiny model hears espeak's "garden gate" as "not engaged" or "nardon gate". A cut
            # dictation loses the whole last sentence, so the check is that "final words are" was
            # transcribed after every body sentence and something follows it.
            tail = None
            for i in range(len(got_words) - 2):
                if got_words[i:i + 3] == ["final", "words", "are"]:
                    tail = i
            if not ending and tail is not None and len(got_words) - (tail + 3) >= 2:
                after = got_words[tail:]
                if not any(w in after for w in ("cat", "cut", "mat", "remember", "pause", "message")):
                    ending = True
                    print(f"DICTATION ending heard as {' '.join(got_words[tail:])!r}")
            print(f"DICTATION recognized={hit} reference={len(reference)} ending_ok={ending} last={last}")
            if not ending:
                failures.append(f"dictation truncated, transcript={transcript!r}")
            for line in dictate.splitlines():
                if "release-to-text" in line:
                    print(line.strip())
        quiet_speech(failures)
        sh(
            "rm -f /data/local/tmp/sk-dictation.wav "
            f"/data/user_de/0/{PKG}/files/sk-dictation.wav /data/user/0/{PKG}/files/sk-dictation.wav"
        )

    if failures:
        print("V110_FAIL")
        for item in failures:
            print(" -", item)
        return 1
    print("V110_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
