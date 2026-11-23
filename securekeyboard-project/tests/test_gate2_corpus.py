# SPDX-License-Identifier: GPL-3.0-only
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CORPUS = ROOT / "app" / "src" / "main" / "assets" / "gate2" / "corpus.tsv"
WIKI = ROOT / "securekeyboard-project" / "gate2" / "wikipedia_common_misspellings.txt"


class Gate2CorpusTest(unittest.TestCase):
    def test_counts_and_required_rows(self):
        self.assertTrue(CORPUS.is_file(), CORPUS)
        text = WIKI.read_text(encoding="utf-8")
        self.assertIn("CC BY-SA 4.0", text)
        counts = {}
        rows = {}
        for line in CORPUS.read_text(encoding="utf-8").splitlines():
            if not line or line.startswith("#"):
                continue
            kind, typed, intended, focus = line.split("\t")
            counts[kind] = counts.get(kind, 0) + 1
            rows[(kind, typed)] = (intended, focus)
        self.assertGreaterEqual(counts.get("typo", 0), 3000)
        self.assertGreaterEqual(counts.get("misspelling", 0), 2000)
        self.assertGreaterEqual(counts.get("clean", 0), 2000)
        self.assertGreaterEqual(counts.get("top1000", 0), 1000)
        self.assertGreaterEqual(counts.get("guard", 0), 300)
        for typed, intended in (
            ("definately", "definitely"),
            ("restaraunt", "restaurant"),
            ("neccessary", "necessary"),
            ("accomodate", "accommodate"),
            ("thsi", "this"),
            ("xoredrt", "correct"),
        ):
            self.assertEqual(rows[("zen", typed)][0], intended)
        for token in ("altimeter", "aileron", "transponder", "squawk", "ketut", "shopee", "3pm", "lol"):
            self.assertEqual(rows[("guard", token)][0], token)
        self.assertEqual(rows[("watch", "you are ill")][0], "you are ill")
        self.assertEqual(rows[("watch", "put it over their")][0], "put it over there")
