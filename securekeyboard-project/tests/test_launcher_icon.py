# SPDX-License-Identifier: GPL-3.0-only
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci"))
from check_launcher_icon import main  # noqa: E402


class LauncherIconTest(unittest.TestCase):
    def test_allowlist_matches_the_approved_artwork(self):
        self.assertEqual(0, main())
