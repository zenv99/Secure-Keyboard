#!/usr/bin/env python3
"""Real taps on the signed release APK: X send, Zen's typos, and slang."""
from __future__ import annotations

import os
import re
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
        # The mic/Send key sits in the suggestion strip, on the right, above the letter keys.
        strip = int(60 * self.density / 160)
        x = self.width - int(52 * self.density / 160)
        y = self.top - strip // 2
        return f"input tap {x} {y}"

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


def calibrate_keys() -> None:
    base = KEYS.top
    for shift in (0, 25, -25, 50, -50, 75, -75, 100, -100, 125, -125):
        KEYS.top = base + shift
        launch("plain", "")
        focus_field()
        sh("logcat -c")
        sh(KEYS.tap("q") + "; sleep 0.3")
        got = read_text().lower()
        print(f"CAL q shift={shift} got={got!r}")
        if got.startswith("q"):
            return
    KEYS.top = base
    print("CAL no shift received q; keeping the computed top")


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
            f"(chcon --reference={files} {files}/sk-dictation.wav || restorecon {files}/sk-dictation.wav || true)"
        ).strip())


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
    deadline = time.time() + 90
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
        failures.append(f"hold on Send did not append: {got!r}")


def enabled_subtypes() -> str:
    subprocess.call(["adb", "root"])
    time.sleep(1)
    xml = sh("cat /data/user_de/0/app.securekeyboard.keyboard/shared_prefs/app.securekeyboard.keyboard_preferences.xml /data/user/0/app.securekeyboard.keyboard/shared_prefs/app.securekeyboard.keyboard_preferences.xml")
    match = re.search(r'name="enabled_subtypes">(.*?)</string>', xml)
    return match.group(1) if match else ""


def open_languages() -> None:
    sh("am force-stop app.securekeyboard.keyboard")
    sh("am start -n app.securekeyboard.keyboard/helium314.keyboard.settings.SettingsActivity -e start_destination languages")
    time.sleep(2.5)


def toggle_language(query: str, desc: str) -> bool:
    open_languages()
    if not tap_desc("Search"):
        sh("uiautomator dump /sdcard/ui.xml")
        print(sh("cat /sdcard/ui.xml")[:1500])
        return False
    time.sleep(0.4)
    sh(f"input text {query}")
    time.sleep(0.8)
    ok = tap_desc(desc)
    sh("input keyevent 4")
    return ok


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
    return final_apk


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
    subprocess.check_call(["adb", "install", "-r", str(host)])
    sh(f"ime enable {IME}; ime set {IME}")
    sh("ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME")
    sh(f"settings put secure default_input_method {IME}")
    sh("settings put secure show_ime_with_hard_keyboard 1")
    KEYS.locate()

    failures: list[str] = []
    language_choice_survives_update(apk, failures)
    calibrate_keys()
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
    for word in ("kke", "tgus", "i", "the"):
        probe_word(word)
    empty_field_shows_mic(failures)
    x_empty_shows_mic(failures)
    setup_checklist(failures)
    hold_on_send_appends(failures)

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
        type_word(typed, cancel_cap=True)
        got = norm(read_text())
        print(f"TYPO {typed} -> {got!r}")
        if got != expected:
            failures.append(f"{typed}: got {got!r} want {expected!r}")
    launch("plain", "")
    focus_field()
    type_word("Gpod", cancel_cap=False)
    got = norm(read_text())
    print(f"TYPO Gpod -> {got!r}")
    if got != "good":
        failures.append(f"Gpod: got {got!r}")
    launch("plain", "")
    focus_field()
    type_word("The keyboard tyies kke tgus maybe need to press button om device", cancel_cap=False)
    sentence = norm(read_text())
    print(f"SENTENCE {sentence!r}")
    want = "the keyboard types like this maybe need to press button on device"
    if sentence != want:
        failures.append(f"sentence: got {sentence!r}")
    # Exact "the" and "beat" must stay. trwfidic is the uncorrected non-word from the phone.
    launch("plain", "")
    focus_field()
    type_word("I think we should leave early to beat the trwfidic", cancel_cap=False)
    traffic = norm(read_text())
    print(f"TRAFFIC {traffic!r}")
    want_traffic = "i think we should leave early to beat the traffic"
    if traffic != want_traffic:
        failures.append(f"traffic sentence: got {traffic!r}")
    for typed, expected in (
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
         "i left my keys on the kitchen table"),
    ):
        launch("plain", "")
        focus_field()
        type_word(typed, cancel_cap=False)
        got = norm(read_text())
        print(f"SENTENCE {typed!r} -> {got!r}")
        if got != expected:
            failures.append(f"sentence {typed!r}: got {got!r}")

    changed = []
    for word in SLANG:
        launch("plain", "")
        focus_field()
        type_word(word, cancel_cap=True)
        got = norm(read_text())
        if got != word:
            changed.append(f"{word}->{got}")
    print(f"SLANG n={len(SLANG)} changed={len(changed)} {' '.join(changed[:8])}")
    if changed:
        failures.append(f"slang changed: {changed[:8]}")

    set_confidence("1.0")
    for typed, expected in (
        ("Please remind me to call the bank fomoeow morning",
         "please remind me to call the bank tomorrow morning"),
        ("We should get coffee before the meeting starts",
         "we should get coffee before the meeting starts"),
        ("Tedtnme when you land safely",
         "text me when you land safely"),
        ("I left my keys on tge kitchen table",
         "i left my keys on the kitchen table"),
    ):
        launch("plain", "")
        focus_field()
        type_word(typed, cancel_cap=False)
        got = norm(read_text())
        print(f"MAX {typed!r} -> {got!r}")
        if got != expected:
            failures.append(f"max {typed!r}: got {got!r}")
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
                f"(chcon --reference={files} {files}/sk-dictation.wav || restorecon {files}/sk-dictation.wav || true) && "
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
            print(f"DICTATION recognized={hit} reference={len(reference)} ending_ok={ending} last={last}")
            if not ending:
                failures.append(f"dictation truncated, transcript={transcript!r}")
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
