#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Run Gate 2 on an installed release keyboard and compare it with the committed baseline."""

from __future__ import annotations

import hashlib
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BASELINE = ROOT / "securekeyboard-project" / "gate2" / "baseline.json"
PINNED_META = ROOT / "securekeyboard-project" / "gate2" / "v109-baseline.json"
PINNED_WORDS = ROOT / "securekeyboard-project" / "gate2" / "v109-words.tsv"
CORPUS = ROOT / "app" / "src" / "main" / "assets" / "gate2" / "corpus.tsv"
TOP20K = ROOT / "app" / "src" / "main" / "resources" / "top20k.txt"
COMMON_WORDS = ROOT / "securekeyboard-project" / "ci" / "common_english_1000.txt"
HOST = "app.securekeyboard.tapbench/.BenchActivity"
CERT = "33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4"


def adb_ready() -> None:
    """The emulator reports offline for a moment after boot. Reconnect until it stays up."""
    for attempt in range(1, 9):
        subprocess.run(["adb", "wait-for-device"], timeout=40)
        state = subprocess.run(["adb", "get-state"], capture_output=True, text=True)
        text = ((state.stdout or "") + (state.stderr or "")).strip()
        if text == "device":
            boot = subprocess.run(
                ["adb", "shell", "getprop", "sys.boot_completed"],
                capture_output=True, text=True,
            )
            if (boot.stdout or "").strip() == "1":
                print(f"GATE2 adb ready attempt={attempt}", flush=True)
                return
        print(f"GATE2 adb state={text!r} attempt={attempt}", flush=True)
        subprocess.run(["adb", "reconnect"], timeout=20)
        time.sleep(3)
    raise SystemExit("adb stayed offline")


def sh(cmd: str) -> str:
    proc = subprocess.run(["adb", "shell", cmd], capture_output=True, text=True)
    text = ((proc.stdout or "") + (proc.stderr or "")).strip()
    if "device offline" in text or "device '" in text and "not found" in text:
        print("GATE2 adb dropped; reconnecting", flush=True)
        adb_ready()
        proc = subprocess.run(["adb", "shell", cmd], capture_output=True, text=True)
        text = ((proc.stdout or "") + (proc.stderr or "")).strip()
    return text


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
    select_keyboard(pkg, ime)
    sh("settings put secure show_ime_with_hard_keyboard 1")
    host = Path(__file__).resolve().parent / "tapbench" / "build" / "tapbench.apk"
    if not host.is_file():
        subprocess.check_call(["bash", str(Path(__file__).resolve().parent / "build_tapbench.sh")])
    # The test host is signed with a new key on every build. A cached emulator
    # still has the previous copy, and Android will not replace it in place.
    subprocess.run(["adb", "uninstall", "app.securekeyboard.tapbench"], capture_output=True)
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


def corpus_sha256() -> str:
    return hashlib.sha256(CORPUS.read_bytes()).hexdigest()


def pinned_v109_rows() -> list[tuple[str, str, str, str]]:
    meta = json.loads(PINNED_META.read_text())
    current = corpus_sha256()
    print(f"GATE2 corpus_sha256 {current}", flush=True)
    print(f"GATE2 pinned_corpus_sha256 {meta.get('corpus_sha256')}", flush=True)
    print(f"GATE2 pinned_apk_sha256 {meta.get('apk_sha256')}", flush=True)
    if meta.get("corpus_sha256") != current:
        raise SystemExit(
            "corpus changed since the pinned v1.0.9 result; re-measure v1.0.9 before comparing"
        )
    rows = parse_words(PINNED_WORDS.read_text())
    if not rows:
        raise SystemExit("pinned v1.0.9 word file is empty")
    print(f"GATE2 pinned v1.0.9 words={len(rows)} run={meta.get('run')}", flush=True)
    return rows


def select_keyboard(pkg: str, ime: str) -> None:
    from emulator_ready import select_ime
    del ime
    select_ime(pkg)


def words_file(pkg: str) -> str:
    text = sh(f"cat /data/data/{pkg}/files/gate2-words.tsv")
    if "\t" not in text:
        text = sh(f"cat /data/user/0/{pkg}/files/gate2-words.tsv")
    return text


def parse_words(text: str) -> list[tuple[str, str, str, str]]:
    rows = []
    for line in text.splitlines():
        parts = line.split("\t")
        if len(parts) != 4 or parts[0].startswith("#"):
            continue
        rows.append((parts[0], parts[1], parts[2], parts[3]))
    return rows


def norm(text: str) -> str:
    return " ".join(text.lower().split())


def aggregate(rows: list[tuple[str, str, str, str]]) -> dict[str, float]:
    """Fix rate on the correct-word rows. False positives on clean text, slang/guard, and the top 1,000."""
    typo = fixed = 0
    clean = fp = 0
    for kind, typed, intended, got in rows:
        same = norm(typed) == norm(intended)
        hit = norm(got) == norm(intended)
        if kind in ("typo", "misspelling"):
            typo += 1
            if hit:
                fixed += 1
        elif kind in ("clean", "guard", "top1000") or same:
            clean += 1
            if not hit:
                fp += 1
    return {
        "typo": typo,
        "fixed": fixed,
        "fix_rate": (fixed / typo) if typo else 0.0,
        "clean": clean,
        "false_positive": fp,
        "false_positive_rate": (fp / clean) if clean else 0.0,
    }


def kind_fp(rows: list[tuple[str, str, str, str]], kind: str) -> tuple[int, int]:
    total = changed = 0
    for row_kind, typed, intended, got in rows:
        if row_kind != kind:
            continue
        total += 1
        if norm(got) != norm(intended):
            changed += 1
    return changed, total


def _edits(a: str, b: str) -> int:
    if abs(len(a) - len(b)) > 2:
        return 99
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        curr = [i]
        for j, cb in enumerate(b, 1):
            curr.append(min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = curr
    return prev[-1]


def _similar_token(src: str, dst: str) -> bool:
    if src == dst:
        return True
    # "theway" → "the" dropped a whole word. That is not a one-token correction.
    if src.startswith(dst) and len(src) >= len(dst) + 2:
        return False
    if abs(len(src) - len(dst)) > 2:
        return False
    return _edits(src, dst) <= 2


def _inner_drop(src: str, dst: str) -> bool:
    """'theway' → 'the' removed a whole word. A longer fix did not."""
    return src.startswith(dst) and len(src) >= len(dst) + 2


def _same_slot(src: str, dst: str) -> bool:
    if src == dst or _inner_drop(src, dst):
        return True
    # "altho" → "although" grew. That is a correction, not a deleted word.
    if dst.startswith(src):
        return True
    if abs(len(src) - len(dst)) > 3:
        return False
    return _edits(src, dst) <= 3


def words_deleted(typed: str, got: str) -> int:
    """Whole words removed from a phrase. A one-token correction is not a deletion."""
    src = norm(typed).split()
    dst = norm(got).split()
    if not src or len(dst) > len(src):
        return 0
    if len(dst) == len(src):
        return sum(1 for a, b in zip(src, dst) if _inner_drop(a, b))
    removed = 0
    i = 0
    for token in src:
        if i < len(dst) and _same_slot(token, dst[i]):
            if _inner_drop(token, dst[i]):
                removed += 1
            i += 1
        else:
            removed += 1
    return removed


def _alpha_tokens(text: str) -> list[str]:
    out = []
    for token in norm(text).split():
        letters = "".join(ch for ch in token if ch.isalpha() or ch == "'")
        if letters:
            out.append(letters.strip("'"))
    return out


def _read_word_file(path: Path) -> set[str]:
    if not path.is_file():
        return set()
    return {line.strip().lower() for line in path.read_text(encoding="utf-8").splitlines() if line.strip()}


def _corpus_words() -> set[str]:
    words: set[str] = set()
    if not CORPUS.is_file():
        return words
    for line in CORPUS.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 3 or parts[0] not in ("clean", "top1000", "guard"):
            continue
        if norm(parts[1]) != norm(parts[2]):
            continue
        words.update(_alpha_tokens(parts[1]))
    return words


ABBREVIATIONS = {
    "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
    "mon", "tue", "tues", "wed", "thu", "thur", "thurs", "fri", "sat", "sun",
}


def valid_word_set() -> set[str]:
    """Words that may be left unchanged on purpose, including the top 20k."""
    return _read_word_file(TOP20K) | _read_word_file(COMMON_WORDS) | _corpus_words() | ABBREVIATIONS


def strict_valid_word_set() -> set[str]:
    """Real words and abbreviations. The raw top-20k list also contains typo tokens."""
    return _read_word_file(COMMON_WORDS) | _corpus_words() | ABBREVIATIONS


def tokens_are_valid(typed: str, valid: set[str]) -> bool:
    tokens = _alpha_tokens(typed)
    return bool(tokens) and all(token in valid for token in tokens)


def release_compare(branch: list[tuple[str, str, str, str]], previous: list[tuple[str, str, str, str]]) -> int:
    ours = aggregate(branch)
    old = aggregate(previous)
    print(
        f"GATE2 TABLE branch fix={ours['fix_rate']:.4f} ({ours['fixed']}/{ours['typo']}) "
        f"fp={ours['false_positive_rate']:.4f} ({ours['false_positive']}/{ours['clean']})"
    )
    print(
        f"GATE2 TABLE v1.0.9 fix={old['fix_rate']:.4f} ({old['fixed']}/{old['typo']}) "
        f"fp={old['false_positive_rate']:.4f} ({old['false_positive']}/{old['clean']})"
    )
    print("GATE2 TABLE stock not scored on this corpus; HeliBoard 4.2 has no Gate 2 probe")
    failures = 0
    if ours["fix_rate"] + 1e-9 < old["fix_rate"]:
        print("GATE2 FAIL branch fix rate is below v1.0.9")
        failures += 1
    if ours["false_positive_rate"] > old["false_positive_rate"] + 1e-12:
        print("GATE2 FAIL branch false-positive rate is above v1.0.9")
        failures += 1
    for kind in ("guard", "top1000"):
        our_bad, our_n = kind_fp(branch, kind)
        old_bad, old_n = kind_fp(previous, kind)
        our_rate = (our_bad / our_n) if our_n else 0.0
        old_rate = (old_bad / old_n) if old_n else 0.0
        print(f"GATE2 TABLE {kind} branch {our_bad}/{our_n} v1.0.9 {old_bad}/{old_n}")
        if our_rate > old_rate + 1e-12:
            print(f"GATE2 FAIL {kind} false positives rose")
            failures += 1
    old_by = {(kind, typed): (intended, got) for kind, typed, intended, got in previous}
    kept_words = valid_word_set()
    changed_words = strict_valid_word_set()
    policy_kept = []
    nonword_lost = []
    new_valid = []
    deleted = 0
    for kind, typed, intended, got in branch:
        deleted += words_deleted(typed, got)
        prev = old_by.get((kind, typed))
        if prev is None:
            continue
        prev_intended, prev_got = prev
        if tokens_are_valid(typed, changed_words) and norm(got) != norm(typed) and norm(got) != norm(prev_got):
            new_valid.append(f"{kind} {typed!r} v1.0.9={prev_got!r} branch={got!r}")
        if norm(prev_got) == norm(prev_intended) and norm(got) != norm(intended):
            line = f"{kind} {typed!r} v1.0.9={prev_got!r} branch={got!r} want={intended!r}"
            # A valid word left as typed is the iOS policy, not a lost correction.
            if norm(got) == norm(typed) and tokens_are_valid(typed, kept_words):
                policy_kept.append(line)
            else:
                nonword_lost.append(line)
    print(f"GATE2 words_deleted {deleted}")
    print(f"GATE2 policy_kept {len(policy_kept)}")
    print(f"GATE2 TRACKED nonword_lost {len(nonword_lost)}")
    print(f"GATE2 new_valid_changes {len(new_valid)}")
    for line in policy_kept[:15]:
        print("GATE2 POLICY_KEPT " + line)
    for line in nonword_lost[:40]:
        print("GATE2 TRACKED_LOST " + line)
    for line in new_valid[:20]:
        print("GATE2 NEW_VALID " + line)
    if deleted:
        print("GATE2 FAIL a whole word was deleted")
        failures += 1
    if new_valid:
        print("GATE2 FAIL a valid word changed and v1.0.9 did not make that change")
        failures += 1
    failures += lock_against_baseline(ours, deleted, len(nonword_lost), len(new_valid), branch)
    return failures


def lock_against_baseline(
    ours: dict,
    deleted: int,
    nonword_lost: int,
    new_valid: int,
    rows: list[tuple[str, str, str, str]],
) -> int:
    """Fail when this run is worse than the locked Gate 2 result."""
    if not BASELINE.is_file():
        print("GATE2 no baseline file")
        return 0
    baseline = json.loads(BASELINE.read_text())
    if not baseline.get("established") or baseline.get("source") != "tsv":
        print("GATE2 baseline not locked")
        return 0
    failures = 0
    print(
        f"GATE2 LOCK fixed {ours['fixed']}/{baseline.get('fixed')} "
        f"fp {ours['false_positive']}/{baseline.get('false_positives')} "
        f"words_deleted {deleted}/{baseline.get('words_deleted')} "
        f"new_valid {new_valid}/{baseline.get('new_valid_changes')} "
        f"nonword_lost {nonword_lost}/{baseline.get('nonword_lost')}"
    )
    # Run-to-run noise on the emulator, measured on identical code (Nov 26: runs 45748919177
    # and 45755462545 built the same tree and scored fixed 4175 vs 4168, nonword_lost 128 vs 132).
    noise = baseline.get("noise") or {}
    fixed_floor = int(baseline["fixed"]) - int(noise.get("fixed", 0))
    lost_ceiling = int(baseline["nonword_lost"]) + int(noise.get("nonword_lost", 0))
    if noise:
        print(f"GATE2 NOISE fixed >= {fixed_floor}, nonword_lost <= {lost_ceiling}")
    if ours["fixed"] < fixed_floor:
        print("GATE2 FAIL fix count regressed from the locked run")
        failures += 1
    if ours["false_positive"] > int(baseline["false_positives"]):
        print("GATE2 FAIL false positives regressed from the locked run")
        failures += 1
    if deleted > int(baseline["words_deleted"]):
        print("GATE2 FAIL words_deleted regressed from the locked run")
        failures += 1
    if new_valid > int(baseline["new_valid_changes"]):
        print("GATE2 FAIL new valid-word changes regressed from the locked run")
        failures += 1
    if nonword_lost > lost_ceiling:
        print("GATE2 FAIL tracked non-word lost corrections rose")
        failures += 1
    for kind, bad_key in (("guard", "guard_bad"), ("top1000", "top1000_bad")):
        bad, _total = kind_fp(rows, kind)
        if bad > int(baseline[bad_key]):
            print(f"GATE2 FAIL {kind} regressed from the locked run")
            failures += 1
    return failures


def run_gate(pkg: str, timeout: float, word: str) -> dict:
    from emulator_ready import dismiss_anr, settle_after_boot, wait_for_keyboard
    subprocess.run(["adb", "root"], capture_output=True, text=True)
    time.sleep(1)
    settle_after_boot()
    dismiss_anr()
    ime = f"{pkg}/helium314.keyboard.latin.LatinIME"
    sh("am force-stop app.securekeyboard.tapbench")
    sh(f"am force-stop {pkg}")
    # force-stop drops the selected keyboard. Put it back before the field opens.
    select_keyboard(pkg, ime)
    sh(
        f"rm -f /data/data/{pkg}/files/gate2-result.json /data/user/0/{pkg}/files/gate2-result.json "
        f"/data/data/{pkg}/files/gate2-words.tsv /data/user/0/{pkg}/files/gate2-words.tsv"
    )
    sh("logcat -c")
    # The corpus probe gives up if it starts before the keyboard has a width.
    # Open the field first, wait until the layout is on screen, then arm the probe.
    plain = f"am start -n {HOST} --es mode plain --ez clear true"
    sh(plain)
    print("GATE2 field opened", flush=True)
    if not wait_for_keyboard("app.securekeyboard.tapbench", 50, relaunch=plain):
        raise SystemExit("keyboard window did not appear")
    sh("logcat -c")
    sh(f"am start -n {HOST} --es mode probe --es word {word}")
    print(f"GATE2 started word={word}", flush=True)
    deadline = time.time() + timeout
    last_progress = time.time()
    last_line = ""
    restarts = 0
    while time.time() < deadline:
        time.sleep(10)
        found = result_file(pkg)
        if found is not None:
            print("GATE2 result file ready", flush=True)
            return found
        log = sh("logcat -d -s SecureKeyboard.Gate2:I")
        progress = [line for line in log.splitlines() if "progress phase=" in line or "result " in line]
        if progress and progress[-1] != last_line:
            last_line = progress[-1]
            last_progress = time.time()
            print(last_line.split("Gate2:")[-1].strip()[:240], flush=True)
            if "\"error\"" in last_line:
                break
            if deadline - time.time() < 180:
                deadline = time.time() + 600
        elif time.time() - last_progress > (240 if last_line else 600):
            # The keyboard process stops logging when it is wedged. Restart it.
            # The word file on disk is the checkpoint, so the new process continues.
            if restarts >= 4:
                print("GATE2 no progress after restarts", flush=True)
                print(sh("settings get secure default_input_method"), flush=True)
                print(log[-800:], flush=True)
                break
            restarts += 1
            print(f"GATE2 silence; restart {restarts} from checkpoint", flush=True)
            sh(f"am force-stop {pkg}")
            time.sleep(1)
            select_keyboard(pkg, ime)
            sh(plain)
            if not wait_for_keyboard("app.securekeyboard.tapbench", 40, relaunch=plain):
                print("GATE2 keyboard did not return after restart", flush=True)
                break
            sh("logcat -c")
            sh(f"am start -n {HOST} --es mode probe --es word {word}")
            last_line = ""
            last_progress = time.time()
            continue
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
    if baseline.get("source") == "tsv":
        print("GATE2 baseline is the locked per-word table")
        return failures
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


def score_one(apk: str, flags: list[str], dest: Path) -> tuple[dict, list[tuple[str, str, str, str]]]:
    if "--allow-unsigned" not in flags:
        cert_sha256(apk)
    adb_ready()
    pkg = install(apk)
    word = "gate2+center" if "--center" in flags else "gate2"
    # Parity run: the same corpus through the full autocorrect path a phone uses (the default
    # gate types through the one-edit fast probe). Needs a longer budget and is not compared to the lock.
    full_path = os.environ.get("GATE2_FULL_PATH") == "1" or "--full-path" in flags
    if full_path:
        word += "+full"
    measured = None
    last = "Gate 2 produced no result"
    for attempt in range(2):
        try:
            measured = run_gate(pkg, timeout=float(os.environ.get("GATE2_TIMEOUT", "7000" if os.environ.get("GATE2_FULL_PATH") == "1" else "2700")), word=word)
            break
        except SystemExit as exc:
            last = str(exc)
            print(f"GATE2 attempt {attempt + 1} failed: {last}", flush=True)
    if measured is None:
        raise SystemExit(last)
    dest.write_text(json.dumps(measured, indent=2, sort_keys=True))
    rows = parse_words(words_file(pkg))
    dest.with_suffix(".tsv").write_text("".join("\t".join(row) + "\n" for row in rows))
    print(f"GATE2 wrote {dest.resolve()} words={len(rows)}", flush=True)
    if not rows:
        raise SystemExit(f"Gate 2 wrote no per-word rows for {apk}")
    return measured, rows


def main() -> int:
    args = [arg for arg in sys.argv[1:] if not arg.startswith("--")]
    flags = [arg for arg in sys.argv[1:] if arg.startswith("--")]
    if len(args) != 1:
        print("usage: gate2_run.py BRANCH_APK [--allow-unsigned] [--center]", file=sys.stderr)
        return 2
    branch_json, branch_rows = score_one(args[0], flags, Path("gate2-result.json"))
    failures = compare(branch_json, "branch")
    failures += release_compare(branch_rows, pinned_v109_rows())
    if os.environ.get("GATE2_FULL_PATH") == "1" or "--full-path" in flags:
        # The lock was set on the fast probe. A full-path run reports what a phone does; it informs the next lock.
        print(f"GATE2 PARITY full-path run, {failures} lock checks would fail; the result is informational", flush=True)
        return 0
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
