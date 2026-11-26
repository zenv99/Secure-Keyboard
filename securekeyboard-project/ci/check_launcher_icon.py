#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Fail if the launcher icon or logo files differ from the approved allowlist."""
from __future__ import annotations

import hashlib
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ALLOWLIST = Path(__file__).resolve().parent / "launcher_icon_allowlist.txt"
PATTERNS = (
    "app/src/main/res/mipmap-*/ic_launcher*.png",
    "app/src/main/res/mipmap-anydpi*/**/*",
    "app/src/main/res/drawable-nodpi/ic_launcher_foreground.png",
    "app/src/main/res/drawable-nodpi/ic_launcher_monochrome.png",
    "app/src/main/res/drawable/ic_launcher_foreground.xml",
    "app/src/main/res/drawable/ic_launcher_monochrome.xml",
    "app/src/main/res/drawable-v24/ic_launcher_background.xml",
    "assets/secure-keyboard-icon.svg",
    "assets/secure-keyboard-banner.*",
    "fastlane/metadata/android/en-US/images/icon.png",
    "fastlane/metadata/android/en-US/images/featureGraphic.png",
)


def discover() -> dict[str, Path]:
    found: dict[str, Path] = {}
    for pattern in PATTERNS:
        for path in ROOT.glob(pattern):
            if path.is_file():
                found[path.relative_to(ROOT).as_posix()] = path
    return found


def allowlist() -> dict[str, str]:
    expected: dict[str, str] = {}
    for line in ALLOWLIST.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        digest, path = line.split(None, 1)
        expected[path] = digest
    return expected


def main() -> int:
    expected = allowlist()
    found = discover()
    failed = False
    for path in sorted(set(expected) | set(found)):
        if path not in expected:
            print(f"FAIL: {path} is not in the launcher allowlist", file=sys.stderr)
            failed = True
            continue
        if path not in found:
            print(f"FAIL: allowlisted launcher file is missing: {path}", file=sys.stderr)
            failed = True
            continue
        digest = hashlib.sha256(found[path].read_bytes()).hexdigest()
        if digest != expected[path]:
            print(f"FAIL: {path} hash {digest} != {expected[path]}", file=sys.stderr)
            failed = True
    if failed:
        return 1
    print(f"PASS: {len(expected)} launcher files match the approved artwork")
    return 0


if __name__ == "__main__":
    sys.exit(main())
