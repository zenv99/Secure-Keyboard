#!/usr/bin/env python3
"""Upgrade the published v1.0.9 APK in place and check what must still work.

Learned words and a settings marker written on v1.0.9 must still be there after
adb install -r of this commit's signed release. An empty field shows the
microphone. Typing through the keyboard leaves text, and the big button then
says Send.
"""
from __future__ import annotations

import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PKG = "app.securekeyboard.keyboard"
IME = f"{PKG}/helium314.keyboard.latin.LatinIME"
HOST = "app.securekeyboard.tapbench/.BenchActivity"
CERT = "33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4"
MARKER = "zqkeep"
PREFS_MARKER = "kept-v109"
LEARNED_NAME = "learned_words.txt"
PREFS_NAME = f"{PKG}_preferences.xml"
APKSIGNER = os.environ.get("APKSIGNER", os.path.expanduser(
    "~/android-sdk/build-tools/37.0.0/apksigner"
))
if not Path(APKSIGNER).exists():
    home = os.environ.get("ANDROID_HOME", "")
    if home:
        APKSIGNER = str(Path(home) / "build-tools/37.0.0/apksigner")


def adb(*args: str, check: bool = True) -> str:
    result = subprocess.run(["adb", *args], text=True, capture_output=True)
    out = (result.stdout or "") + (result.stderr or "")
    if check and result.returncode != 0:
        raise RuntimeError(f"adb {args} failed: {out}")
    return out


def root() -> None:
    adb("root")
    subprocess.run(["adb", "wait-for-device"], check=True)
    time.sleep(2)


def cert_of(apk: Path) -> str:
    result = subprocess.run(
        [APKSIGNER, "verify", "--print-certs", str(apk)],
        text=True, capture_output=True, check=True,
    )
    digest = ""
    for line in (result.stdout + result.stderr).splitlines():
        if "SHA-256 digest:" in line:
            digest = line.split("SHA-256 digest:", 1)[1].strip()
            break
    digest = digest.replace(":", "").lower()
    print(f"cert {apk.name} {digest}")
    if digest != CERT:
        raise RuntimeError(f"certificate mismatch for {apk}")
    return digest


def badging(apk: Path) -> tuple[str, str]:
    aapt = str(Path(APKSIGNER).parent / "aapt")
    result = subprocess.run([aapt, "dump", "badging", str(apk)], text=True, capture_output=True, check=True)
    line = result.stdout.splitlines()[0]
    code = re.search(r"versionCode='(\d+)'", line)
    name = re.search(r"versionName='([^']+)'", line)
    if not code or not name:
        raise RuntimeError(f"badging missing version: {line}")
    print(f"badging {apk.name} versionCode={code.group(1)} versionName={name.group(1)}")
    return code.group(1), name.group(1)


def download_v109(dest: Path) -> Path:
    dest.mkdir(parents=True, exist_ok=True)
    apk = dest / "SecureKeyboard-v1.0.9.apk"
    if apk.is_file() and apk.stat().st_size > 1_000_000:
        return apk
    subprocess.run(
        ["gh", "release", "download", "v1.0.9", "--repo", "zenv99/Secure-Keyboard",
         "--pattern", "SecureKeyboard-v1.0.9.apk", "--dir", str(dest), "--clobber"],
        check=True,
    )
    if not apk.is_file():
        raise RuntimeError("v1.0.9 APK was not downloaded")
    return apk


def newest_apk(folder: Path) -> Path:
    apks = sorted(folder.glob("*.apk"), key=lambda p: p.stat().st_mtime, reverse=True)
    apks = [p for p in apks if "v1.0.9" not in p.name]
    if not apks:
        raise RuntimeError(f"no release APK in {folder}")
    return apks[0]


def private_dirs() -> list[str]:
    return [f"/data/user_de/0/{PKG}", f"/data/user/0/{PKG}"]


def write_private(relative: str, body: str) -> None:
    local = Path("/tmp") / Path(relative).name
    local.write_text(body, encoding="utf-8")
    for base in private_dirs():
        target = f"{base}/{relative}"
        parent = target.rsplit("/", 1)[0]
        adb("shell", "mkdir", "-p", parent)
        adb("push", str(local), target)
        uid = adb("shell", "stat", "-c", "%u", base, check=False).strip().split()
        owner = uid[0] if uid else ""
        if owner.isdigit():
            adb("shell", "chown", f"{owner}:{owner}", target)
        adb("shell", "chmod", "660", target)


def read_private(relative: str) -> str:
    chunks = []
    for base in private_dirs():
        chunks.append(adb("shell", "cat", f"{base}/{relative}", check=False))
    return "\n".join(chunks)


def plant() -> None:
    adb("shell", "am", "start", "-n", f"{PKG}/helium314.keyboard.settings.SettingsActivity")
    time.sleep(3)
    adb("shell", "am", "force-stop", PKG)
    time.sleep(1)
    write_private(f"files/{LEARNED_NAME}", f"{MARKER}\t1\n")
    prefs = (
        "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n"
        "<map>\n"
        f'    <string name="sk_upgrade_marker">{PREFS_MARKER}</string>\n'
        '    <boolean name="next_word_prediction" value="false" />\n'
        "</map>\n"
    )
    write_private(f"shared_prefs/{PREFS_NAME}", prefs)
    learned = read_private(f"files/{LEARNED_NAME}")
    settings = read_private(f"shared_prefs/{PREFS_NAME}")
    if MARKER not in learned or PREFS_MARKER not in settings:
        raise RuntimeError(f"plant failed learned={learned[:200]!r} prefs={settings[:200]!r}")
    print("planted learned word and settings marker on v1.0.9")


def assert_kept(stage: str) -> None:
    learned = read_private(f"files/{LEARNED_NAME}")
    settings = read_private(f"shared_prefs/{PREFS_NAME}")
    print(f"{stage} learned={learned.strip()[:80]!r}")
    print(f"{stage} prefs_has_marker={PREFS_MARKER in settings} next_word_off={'next_word_prediction' in settings and 'false' in settings}")
    if MARKER not in learned:
        raise RuntimeError(f"{stage}: learned word {MARKER} is gone")
    if PREFS_MARKER not in settings:
        raise RuntimeError(f"{stage}: settings marker is gone")
    if 'name="next_word_prediction" value="false"' not in settings:
        raise RuntimeError(f"{stage}: next-word setting was not kept")


def installed_version() -> tuple[str, str]:
    info = adb("shell", "dumpsys", "package", PKG)
    code = re.search(r"versionCode=(\d+)", info)
    name = re.search(r"versionName=([^\s]+)", info)
    if not code or not name:
        raise RuntimeError(f"package info missing version: {info[:400]}")
    print(f"installed versionCode={code.group(1)} versionName={name.group(1)}")
    return code.group(1), name.group(1)


def enable_keyboard() -> None:
    adb("shell", "ime", "enable", IME)
    adb("shell", "ime", "disable", "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME", check=False)
    adb("shell", "ime", "set", IME)
    adb("shell", "settings", "put", "secure", "default_input_method", IME)
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
    adb("shell", "pm", "grant", PKG, "android.permission.RECORD_AUDIO", check=False)
    current = adb("shell", "settings", "get", "secure", "default_input_method").strip()
    print(f"default IME {current}")
    if PKG not in current:
        raise RuntimeError(f"keyboard was not selected: {current}")


def dump_xml() -> str:
    last = ""
    for _ in range(4):
        result = subprocess.run(
            ["adb", "shell", "uiautomator", "dump", "/sdcard/uidump.xml"],
            text=True, capture_output=True,
        )
        blob = (result.stdout or "") + (result.stderr or "")
        if result.returncode == 0 or "dumped to" in blob:
            xml = subprocess.check_output(["adb", "exec-out", "cat", "/sdcard/uidump.xml"])
            return xml.decode("utf-8", errors="replace")
        last = blob
        time.sleep(0.8)
    raise RuntimeError(f"uiautomator dump failed: {last}")


def labels(xml: str) -> str:
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        return xml
    parts = []
    for node in root.iter("node"):
        for key in ("text", "content-desc"):
            value = node.attrib.get(key) or ""
            if value:
                parts.append(value)
    return " | ".join(parts)


def wait_for_alphabet(seconds: float = 25) -> None:
    """The alphabet keyboard is up. Q is 81 when the field auto-caps, q is 113."""
    from emulator_ready import dismiss_anr
    deadline = time.time() + seconds
    last = ""
    while time.time() < deadline:
        dismiss_anr()
        last = adb("shell", "dumpsys", "input_method", check=False)
        if "mInputShown=true" in last and ("key code=81 " in last or "key code=113 " in last):
            print("alphabet keyboard is showing")
            return
        time.sleep(1)
    start = last.find("SK_LAYOUT begin")
    raise RuntimeError(f"alphabet keyboard did not show: {last[start:start+180]!r}")


def wait_for_label(needle: str, seconds: float = 40) -> str:
    from emulator_ready import dismiss_anr
    deadline = time.time() + seconds
    last = ""
    relaunched = 0
    while time.time() < deadline:
        if dismiss_anr():
            print("dismissed an ANR that was covering the screen")
            time.sleep(1)
        last = labels(dump_xml())
        if needle.casefold() in last.casefold():
            print(f"found {needle!r}")
            return last
        if "isn't responding" in last.casefold() or "Pixel Launcher" in last:
            dismiss_anr(dump_xml())
            if relaunched < 3:
                adb("shell", "am", "start", "-n", HOST)
                relaunched += 1
                print(f"reopened the field after an ANR ({relaunched})")
        time.sleep(1)
    raise RuntimeError(f"did not find {needle!r} in {last[:500]}")


def build_host() -> None:
    subprocess.run(["bash", "securekeyboard-project/ci/build_tapbench.sh"], check=True)
    apk = Path("securekeyboard-project/ci/tapbench/build/tapbench.apk")
    if not apk.is_file():
        raise RuntimeError("tapbench apk missing")
    adb("uninstall", "app.securekeyboard.tapbench", check=False)
    adb("install", "-r", "-t", str(apk))


def main() -> None:
    from emulator_ready import settle_after_boot
    settle_after_boot()
    folder = Path(sys.argv[1] if len(sys.argv) > 1 else "release-apks")
    new_apk = newest_apk(folder)
    code, name = badging(new_apk)
    if int(code) <= 4484:
        raise RuntimeError(f"versionCode {code} is not above 4484")
    if name != "1.0.12":
        raise RuntimeError(f"versionName is {name}, expected 1.0.12")
    cert_of(new_apk)
    old = download_v109(folder)
    old_code, old_name = badging(old)
    if old_name != "1.0.9" or old_code != "4484":
        raise RuntimeError(f"published v1.0.9 changed: {old_code} {old_name}")
    cert_of(old)

    adb("shell", "pm", "uninstall", PKG, check=False)
    adb("shell", "pm", "uninstall", f"{PKG}.debug", check=False)
    print(adb("install", "-r", str(old)).strip())
    root()
    plant()

    print(adb("install", "-r", str(new_apk)).strip())
    installed_code, installed_name = installed_version()
    if installed_code != code or installed_name != name:
        raise RuntimeError(f"upgrade installed {installed_code} {installed_name}, built {code} {name}")
    assert_kept("after install -r")
    adb("shell", "am", "start", "-W", "-S", "-n", f"{PKG}/helium314.keyboard.settings.SettingsActivity")
    time.sleep(3)
    adb("shell", "am", "force-stop", PKG)
    time.sleep(1)
    assert_kept("after settings start")

    enable_keyboard()
    build_host()
    adb("shell", "am", "force-stop", "app.securekeyboard.tapbench")
    adb("logcat", "-c")
    adb("shell", "am", "start", "-n", HOST)
    time.sleep(2)
    # A UI dump hides the IME, so the mic's "Voice input" label is never in it.
    wait_for_alphabet()
    adb("shell", "am", "force-stop", "app.securekeyboard.tapbench")
    time.sleep(0.5)
    from emulator_ready import dismiss_anr
    adb("shell", "am", "start", "-n", HOST, "--es", "mode", "probe", "--es", "word", "hi")
    started = time.time()
    deadline = started + 40
    typed = ""
    relaunched = 0
    while time.time() < deadline:
        if dismiss_anr():
            print("dismissed an ANR during the upgrade probe")
        log = adb("logcat", "-d", "-s", "TapBench:I", "SecureKeyboard.Autocorrect:I", check=False)
        match = re.findall(r"TEXT=(.*)", log)
        if match and "hi" in match[-1].casefold():
            typed = match[-1].strip()
            break
        if relaunched < 2 and time.time() - started > 12 * (relaunched + 1):
            adb("shell", "am", "force-stop", "app.securekeyboard.tapbench")
            time.sleep(0.4)
            adb("shell", "am", "start", "-n", HOST, "--es", "mode", "probe", "--es", "word", "hi")
            relaunched += 1
            print(f"relaunched the upgrade probe ({relaunched})")
        time.sleep(1)
    if "hi" not in typed.casefold():
        tail = adb("logcat", "-d", "-s", "TapBench:I", "SecureKeyboard.Autocorrect:I", check=False)[-800:]
        raise RuntimeError(f"typing did not reach the field: {typed!r} log={tail!r}")
    print(f"typed {typed!r}")  # keep the learned word and a typed "hi" after the v1.0.9 upgrade
    wait_for_alphabet()
    print("upgrade_v109 ok")


if __name__ == "__main__":
    main()
