#!/usr/bin/env python3
"""Release-to-text on the signed APK. Prints medians. Does not invent a pass."""
from __future__ import annotations

import statistics
import subprocess
import time
import wave
from pathlib import Path

PKG = "app.securekeyboard.keyboard"
IME = "app.securekeyboard.keyboard/helium314.keyboard.latin.LatinIME"


def sh(script: str, timeout: int = 90) -> str:
    run = subprocess.run(["adb", "shell", script], capture_output=True, text=True, timeout=timeout)
    return (run.stdout or "") + (run.stderr or "")


def build_clip(seconds: int) -> Path:
    import array
    import shutil
    espeak = shutil.which("espeak-ng") or shutil.which("espeak")
    if not espeak:
        subprocess.check_call(["sudo", "apt-get", "update", "-qq"])
        subprocess.check_call(["sudo", "apt-get", "install", "-y", "espeak-ng"])
        espeak = shutil.which("espeak-ng") or "espeak-ng"
    raw = Path(f"/tmp/time-{seconds}.wav")
    phrase = "please remember this spoken sentence"
    subprocess.check_call([espeak, "-s", "140", "-w", str(raw), phrase])
    with wave.open(str(raw), "rb") as handle:
        channels = handle.getnchannels()
        rate = handle.getframerate()
        frames = handle.readframes(handle.getnframes())
    samples = array.array("h")
    samples.frombytes(frames)
    if channels == 2:
        samples = array.array("h", (samples[i] for i in range(0, len(samples), 2)))
    if rate != 16000:
        step = rate / 16000
        out = array.array("h")
        pos = 0.0
        while int(pos) < len(samples) - 1:
            i = int(pos)
            frac = pos - i
            out.append(max(-32768, min(32767, int(samples[i] * (1 - frac) + samples[i + 1] * frac))))
            pos += step
        samples = out
    one = len(samples) / 16000
    copies = max(1, int(seconds / max(one, 0.1)) + 1)
    pcm = samples * copies
    out_path = Path(f"/tmp/time-{seconds}-full.wav")
    with wave.open(str(out_path), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(16000)
        handle.writeframes(pcm[: 16000 * seconds].tobytes())
    return out_path


def install(wav: Path) -> None:
    subprocess.check_call(["adb", "push", str(wav), "/data/local/tmp/sk-dictation.wav"])
    subprocess.call(["adb", "root"])
    time.sleep(1)
    for root in (f"/data/user_de/0/{PKG}", f"/data/user/0/{PKG}"):
        files = f"{root}/files"
        sh(
            f"mkdir -p {files} && cp /data/local/tmp/sk-dictation.wav {files}/sk-dictation.wav && "
            f"uid=$(stat -c %u {root}); gid=$(stat -c %g {root}); chown $uid:$gid {files}/sk-dictation.wav && "
            f"ctx=$(ls -Zd {files} | awk '{{print $1}}'); chcon \"$ctx\" {files}/sk-dictation.wav"
        )


def big_button() -> tuple[int, int]:
    size = sh("wm size")
    import re
    match = re.search(r"(\d+)x(\d+)", size)
    width, height = (int(match.group(1)), int(match.group(2))) if match else (1080, 2400)
    density = 420
    dens = sh("wm density")
    dm = re.search(r"(\d+)\s*$", dens.strip().split(":")[-1])
    if dm:
        density = int(dm.group(1))
    keys = int(205.6 * density / 160)
    strip = int(60 * density / 160)
    return width - int(52 * density / 160), height - keys - strip // 2


def one_run(seconds: int, cold: bool) -> str:
    if cold:
        sh("am force-stop app.securekeyboard.keyboard")
        time.sleep(1)
    sh("am force-stop app.securekeyboard.tapbench")
    sh("logcat -c")
    sh("am start -n app.securekeyboard.tapbench/.BenchActivity --es mode plain --ez clear true")
    time.sleep(2.5 if cold else 1.2)
    sh("uiautomator dump /sdcard/ui.xml >/dev/null")
    xml = sh("cat /sdcard/ui.xml")
    import re
    field = re.search(r'content-desc="bench-field"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if field:
        l, t, r, b = (int(field.group(i)) for i in range(1, 5))
        sh(f"input tap {(l + r) // 2} {(t + b) // 2}")
        time.sleep(0.6)
    x, y = big_button()
    sh(f"input swipe {x} {y} {x} {y} {int((seconds + 3) * 1000)}", timeout=seconds + 40)
    log = ""
    for _ in range(12):
        time.sleep(5)
        log = sh("logcat -d -s SecureKeyboard.Dictate:I")
        if "release-to-text" in log:
            break
    line = ""
    for row in log.splitlines():
        if "release-to-text" in row or "hold_decode" in row or "load=" in row:
            line = row
    print(f"TIME cold={cold} seconds={seconds} {line}")
    return line


def median_of(lines: list[str]) -> None:
    values = []
    import re
    for line in lines:
        match = re.search(r"release-to-text ms=(\d+)", line)
        if match:
            values.append(int(match.group(1)))
    if values:
        print(f"MEDIAN n={len(values)} ms={statistics.median(values):.0f} values={values}")
    else:
        print("MEDIAN none")


def throttle(on: bool) -> None:
    if not on:
        subprocess.call(["sudo", "killall", "cpulimit"])
        return
    pid = subprocess.run(["pgrep", "-n", "qemu-system"], capture_output=True, text=True).stdout.strip().split()
    if not pid:
        print("THROTTLE no qemu")
        return
    subprocess.Popen(["sudo", "cpulimit", "-p", pid[-1], "-l", "80", "-b"])
    print(f"THROTTLE pid={pid[-1]} limit=80% of one core")


def main() -> None:
    wav = build_clip(12)
    install(wav)
    sh(f"ime enable {IME}; ime set {IME}")
    sh(f"pm grant {PKG} android.permission.RECORD_AUDIO")
    cold = [one_run(12, True) for _ in range(5)]
    warm = [one_run(12, False) for _ in range(5)]
    print("UNTHROTTLED cold")
    median_of(cold)
    print("UNTHROTTLED warm")
    median_of(warm)
    try:
        subprocess.check_call(["sudo", "apt-get", "install", "-y", "cpulimit"], stdout=subprocess.DEVNULL)
    except Exception as exc:
        print(f"THROTTLE unavailable {exc}")
        return
    throttle(True)
    try:
        limited = [one_run(12, False) for _ in range(5)]
    finally:
        throttle(False)
    print("THROTTLED warm")
    median_of(limited)


if __name__ == "__main__":
    main()
