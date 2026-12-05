#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""On a real Android text field: where taps on the bottom two rows land, and space-bar caret drags.

Hit grid: each letter of the row above the space bar, the space bar and the period are tapped at
their centre and toward their edges, one tap on an empty field at a time, and the character that
appears must be that key's. Drag: after a sentence, a drag left on the space bar moves the caret
left, a short drag right moves it back right, and a long drag right ends at the end of the text.
"""
from __future__ import annotations

import re
import subprocess
import sys
import time

from release_v110_gates import KEYS, PKG, focus_field, launch, load_layout, sh, type_letters

HOST_PKG = "app.securekeyboard.tapbench"


def prepare(apk: str) -> None:
    from dictate_check import prepare as install_both
    install_both(apk)
    if not load_layout():
        raise SystemExit("SPACE_FAIL the keyboard did not report its keys")


def rects() -> dict[int, tuple[int, int, int, int]]:
    report = sh("dumpsys input_method")
    found: dict[int, tuple[int, int, int, int]] = {}
    for m in re.finditer(r"key code=(-?\d+) x=(-?\d+) y=(-?\d+) w=(\d+) h=(\d+)", report):
        code, x, y, w, h = (int(m.group(i)) for i in range(1, 6))
        # A fresh field starts shifted, so letters are reported as capitals.
        if 65 <= code <= 90:
            code += 32
        found.setdefault(code, (x, y, w, h))
    return found


def raw_text() -> str:
    log = sh("logcat -d -s TapBench:I")
    last = ""
    for line in log.splitlines():
        if "TEXT=" in line:
            last = line.split("TEXT=", 1)[1].rstrip("\r\n")
    return last


def fresh_field() -> None:
    launch("plain", "")
    focus_field()
    time.sleep(0.5)


def hit_grid(failures: list[str]) -> None:
    keys = rects()
    space = keys.get(32)
    if space is None:
        failures.append("no space key in the layout report")
        return
    sx, sy, sw, sh_ = space
    letters = {code: r for code, r in keys.items() if 97 <= code <= 122 and r[1] < sy}
    if not letters:
        failures.append(f"no letter keys above the space bar in the layout report: codes={sorted(keys)}")
        return
    # The letter row nearest the space bar (z x c v b n m on QWERTY).
    lowest = max(r[1] for r in letters.values())
    row_above = [(code, r) for code, r in letters.items() if abs(r[1] - lowest) < r[3] // 2]
    print(f"HIT row_above={''.join(chr(code) for code, _ in sorted(row_above, key=lambda item: item[1][0]))}")
    samples: list[tuple[str, int, int, str]] = []
    for code, (x, y, w, h) in sorted(row_above, key=lambda item: item[1][0]):
        ch = chr(code)
        for fx, fy in ((0.5, 0.5), (0.2, 0.5), (0.8, 0.5), (0.5, 0.2), (0.5, 0.8)):
            samples.append((f"{ch}@{fx},{fy}", int(x + fx * w), int(y + fy * h), ch))
    for fx, fy in ((0.5, 0.5), (0.1, 0.5), (0.9, 0.5), (0.5, 0.15), (0.5, 0.85)):
        samples.append((f"space@{fx},{fy}", int(sx + fx * sw), int(sy + fy * sh_), " "))
    period = keys.get(46)
    if period is not None:
        px, py, pw, ph = period
        # The left half of the period is the space bar's on purpose; only its right part is a period.
        for fx, fy in ((0.75, 0.5), (0.75, 0.25), (0.75, 0.75)):
            samples.append((f"period@{fx},{fy}", int(px + fx * pw), int(py + fy * ph), "."))
    wrong = 0
    for label, tx, ty, want in samples:
        fresh_field()
        sh(f"input tap {tx} {ty}; sleep 0.6")
        got = raw_text()
        ok = got.lower() == want or (want == " " and got == "")
        # A space on an empty field may be swallowed; only a letter or period there is wrong.
        if want == " " and got.strip() != "":
            ok = False
        print(f"HIT {label} at {tx},{ty} want={want!r} got={got!r} {'ok' if ok else 'WRONG'}")
        if not ok:
            wrong += 1
            failures.append(f"hit {label} gave {got!r}")
    print(f"HIT_GRID samples={len(samples)} wrong={wrong}")


def caret_marker(marker: str) -> int:
    """Type [marker] at the caret and return where it landed; then delete it."""
    type_letters(marker, cancel_cap=False, assume_shifted=False)
    text = raw_text()
    sh(KEYS.tap("delete") + "; sleep 0.5")
    return text.find(marker)


def drag(dx: int, ms: int = 900) -> None:
    x, y = KEYS.centers["space"]
    sh(f"input swipe {x} {y} {x + dx} {y} {ms}; sleep 0.8")


def drags(failures: list[str]) -> None:
    fresh_field()
    sentence = "one two three four five six"
    type_letters(sentence, cancel_cap=True, assume_shifted=True)
    base = raw_text().rstrip()
    print(f"DRAG text={base!r}")
    if len(base) < 20:
        failures.append(f"drag setup typed {base!r}")
        return
    end = len(raw_text())
    drag(-320)
    left = caret_marker("q")
    print(f"DRAG left caret={left} end={end}")
    if not (0 <= left < end - 2):
        failures.append(f"left drag did not move the caret left (caret {left}, end {end})")
        return
    drag(160)
    right = caret_marker("q")
    print(f"DRAG short-right caret={right}")
    if not (right > left):
        failures.append(f"short right drag did not move the caret right ({left} -> {right})")
    drag(900, 1200)
    final = caret_marker("q")
    total = len(raw_text())
    print(f"DRAG long-right caret={final} length={total}")
    if final != total:
        failures.append(f"long right drag stopped at {final}, not the end {total}")


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: space_drag_check.py APK", file=sys.stderr)
        return 2
    prepare(sys.argv[1])
    failures: list[str] = []
    hit_grid(failures)
    drags(failures)
    if failures:
        for failure in failures:
            print(f"SPACE_FAIL {failure}")
        return 1
    print("SPACE_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
