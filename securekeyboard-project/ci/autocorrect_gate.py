#!/usr/bin/env python3
"""Signed-APK autocorrect only: calibration, exact words, noisy thinking, sentences, slang, HeliBoard."""
from __future__ import annotations

import sys

from release_v110_gates import fast_autocorrect


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: autocorrect_gate.py RELEASE.apk", file=sys.stderr)
        return 2
    return fast_autocorrect(sys.argv[1])


if __name__ == "__main__":
    raise SystemExit(main())
