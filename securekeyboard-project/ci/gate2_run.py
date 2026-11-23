#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Run Gate 2 on an installed release keyboard and compare it with the committed baseline."""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BASELINE = ROOT / "securekeyboard-project" / "gate2" / "baseline.json"
HOST = "app.securekeyboard.tapbench/.BenchActivity"
CERT = "33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4"


def sh(cmd: str) -> str:
    proc = subprocess.run(["adb", "shell", cmd], capture_output=True, text=True)
    return ((proc.stdout or "") + (proc.stderr or "")).strip()


def package_of(apk: str) -> str:
    sdk = os.environ.get("ANDROID_HOME", str(Path.home() / "android-sdk"))
    aapt = str(Path(sdk) / "build-tools" / "37.0.0" / "aapt")
    if not Path(aapt).is_file():
        found = list(Path(sdk).glob("build-tools/*/aapt"))
        if not found:
            raise SystemExit("aapt not found")
        aapt = str(found[-1])
    out = subprocess.check_output([aapt, "dump", "badging", apk], text=True, stderr=subprocess.STDOUT)
    match = re.search(r"package: name='([^']+)'", out)
    if not match:
        raise SystemExit("package name missing")
    return match.group(1)


def cert_sha256(apk: str) -> str:
    sdk = os.environ.get("ANDROID_HOME", str(Path.home() / "android-sdk"))
    apksigner = str(Path(sdk) / "build-tools" / "37.0.0" / "apksigner")
    if not Path(apksigner).is_file():
        found = list(Path(sdk).glob("build-tools/*/apksigner"))
        if not found:
            raise SystemExit("apksigner not found")
        apksigner = str(found[-1])
    proc = subprocess.run([apksigner, "verify", "--print-certs", apk], capture_output=True, text=True)
    blob = (proc.stdout + proc.stderr).lower().replace(":", "")
    digest = ""
    for line in (proc.stdout + proc.stderr).splitlines():
        if "sha-256" in line.lower() and "digest" in line.lower():
            digest = line.split()[-1].replace(":", "").lower()
    print(f"GATE2 cert_sha256 {digest}", flush=True)
    if CERT not in blob:
        raise SystemExit("REFUSING: certificate is not " + CERT)
    print("GATE2 cert_ok " + CERT, flush=True)
    return CERT


def install(apk: str) -> str:
    proc = subprocess.run(["adb", "install", "-r", "-d", apk], capture_output=True, text=True)
    text = (proc.stdout or "") + (proc.stderr or "")
    if "Success" not in text:
        raise SystemExit(text)
    pkg = package_of(apk)
    ime = f"{pkg}/helium314.keyboard.latin.LatinIME"
    sh(f"ime enable {ime}; ime set {ime}")
    sh("ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME")
    sh(f"settings put secure default_input_method {ime}")
    sh("settings put secure show_ime_with_hard_keyboard 1")
    host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    if not host.is_file():
        subprocess.check_call(["bash", str(Path(__file__).resolve().parent / "build_tapbench.sh")])
    subprocess.check_call(["adb", "install", "-r", str(host)])
    return pkg


def result_file(pkg: str) -> dict | None:
    text = sh(f"cat /data/data/{pkg}/files/gate2-result.json")
    start = text.find("{")
    if start < 0 or "warm_center" not in text:
        return None
    try:
        return json.loads(text[start:])
    except json.JSONDecodeError:
        return None


def run_gate(pkg: str, timeout: float, word: str) -> dict:
    subprocess.run(["adb", "root"], capture_output=True, text=True)
    time.sleep(1)
    sh("am force-stop app.securekeyboard.tapbench")
    sh(f"am force-stop {pkg}")
    sh("logcat -c")
    sh(f"am start -n {HOST} --es mode probe --es word {word}")
    print(f"GATE2 started word={word}", flush=True)
    deadline = time.time() + timeout
    while time.time() < deadline:
        time.sleep(10)
        found = result_file(pkg)
        if found is not None:
            print("GATE2 result file ready", flush=True)
            return found
        log = sh("logcat -d -s SecureKeyboard.Gate2:I")
        progress = [line for line in log.splitlines() if "progress phase=" in line]
        if progress:
            print(progress[-1].split("Gate2:")[-1].strip(), flush=True)
            if deadline - time.time() < 180:
                deadline = time.time() + 600
        elif "result " in log and "error" in log:
            print(log[-500:], flush=True)
    print(sh("logcat -d -s SecureKeyboard.Gate2:I")[-800:], flush=True)
    raise SystemExit("Gate 2 produced no result")


def rate(block: dict, key: str) -> float:
    return float(block.get(key, 0.0))


def compare(measured: dict, label: str) -> int:
    print(f"GATE2 {label} cold fix={rate(measured['cold'], 'fix_rate'):.4f} "
          f"fp={rate(measured['cold'], 'false_positive_rate'):.4f} "
          f"skipped={measured['cold'].get('skipped_while_loading')} "
          f"loading_items={measured['cold'].get('items_while_loading')}")
    center = measured["warm_center"]
    gauss = measured["warm_gauss"]
    print(f"GATE2 {label} center fix={rate(center, 'fix_rate'):.4f} "
          f"wrong={rate(center, 'wrong_rate'):.4f} "
          f"fp={rate(center, 'false_positive_rate'):.4f} "
          f"typo={center.get('typo')} clean={center.get('clean')}")
    print(f"GATE2 {label} gauss fix={rate(gauss, 'fix_rate'):.4f} "
          f"fp={rate(gauss, 'false_positive_rate'):.4f}")
    nxt = measured.get("next_word") or {}
    print(f"GATE2 {label} next_word top3={nxt.get('top3_hit_rate')} hits={nxt.get('hits')}/{nxt.get('attempts')}")
    for name in ("guard", "top1000"):
        block = measured.get(name) or {}
        print(f"GATE2 {label} {name} n={block.get('clean')} changed={block.get('false_positive')} "
              f"fp={block.get('false_positive_rate')}")
    print(f"GATE2 {label} incognito_teh={measured.get('incognito_teh')!r}")
    failures = 0
    phrases = measured.get("phrases") or {}
    for phrase in ("I am", "see you"):
        shown = str(phrases.get(phrase, ""))
        print(f"GATE2 {label} phrase {phrase!r} -> {shown!r}")
        words = [part for part in shown.split("\t") if any(ch.isalpha() for ch in part)]
        if len(words) < 1:
            print(f"GATE2 FAIL no prediction after {phrase}")
            failures += 1
    print(f"GATE2 {label} latency_us p50={measured.get('latency_us_p50')} p95={measured.get('latency_us_p95')} n={measured.get('latency_n')}")
    bands = measured.get("bands") or {}
    for name in ("high", "mid", "low", "rare", "unseen"):
        band = bands.get(name)
        if band:
            print(f"GATE2 {label} band {name} n={band.get('n')} fix={band.get('fix_rate')}")
    watch = measured.get("watch") or {}
    for key in (
        "you are ill", "they were ill", "it has been ill", "she fell ill", "he became ill",
        "their house is quiet", "put it over their", "the form is long", "i came form home",
        "definately", "thsi", "xoredrt",
    ):
        if key in watch:
            print(f"GATE2 {label} watch {key!r} -> {watch[key]!r}")
    if not BASELINE.is_file():
        print("GATE2 no baseline file")
        return failures
    baseline = json.loads(BASELINE.read_text())
    if not baseline.get("established"):
        print("GATE2 baseline not established; this run is the measurement")
        return failures
    ours = baseline.get("warm_center") or {}
    tol = baseline.get("tolerance") or {}
    fix_drop = float(tol.get("fix_rate_drop", 0.01))
    fp_rise = float(tol.get("false_positive_rise", 0.005))
    if rate(center, "fix_rate") + 1e-9 < rate(ours, "fix_rate") - fix_drop:
        print("GATE2 FAIL fix rate dropped")
        failures += 1
    if rate(center, "false_positive_rate") > rate(ours, "false_positive_rate") + fp_rise:
        print("GATE2 FAIL false positives rose")
        failures += 1
    main = baseline.get("main_warm_center")
    if main:
        if rate(center, "fix_rate") <= rate(main, "fix_rate") or rate(center, "false_positive_rate") >= rate(main, "false_positive_rate"):
            print("GATE2 FAIL branch does not beat main on fix rate and false positives")
            failures += 1
        else:
            print("GATE2 branch beats main")
    return failures


def main() -> int:
    args = [arg for arg in sys.argv[1:] if not arg.startswith("--")]
    flags = [arg for arg in sys.argv[1:] if arg.startswith("--")]
    if len(args) != 1:
        print("usage: gate2_run.py APK [--allow-unsigned] [--center]", file=sys.stderr)
        return 2
    if "--allow-unsigned" not in flags:
        cert_sha256(args[0])
    pkg = install(args[0])
    word = "gate2+center" if "--center" in flags else "gate2"
    measured = run_gate(pkg, timeout=float(os.environ.get("GATE2_TIMEOUT", "2700")), word=word)
    out = Path("gate2-result.json")
    out.write_text(json.dumps(measured, indent=2, sort_keys=True))
    print(f"GATE2 wrote {out.resolve()}")
    return 1 if compare(measured, pkg) else 0


if __name__ == "__main__":
    raise SystemExit(main())
