# SPDX-License-Identifier: GPL-3.0-only
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci"))
from gate2_run import words_deleted  # noqa: E402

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

    def test_words_deleted_counts_a_missing_word_only(self):
        self.assertEqual(words_deleted("the way and the story", "the and the story"), 1)
        self.assertEqual(words_deleted("the you is old", "the is old"), 1)
        self.assertEqual(words_deleted("this to is long", "this is long"), 1)
        self.assertEqual(words_deleted("theway and the water", "the and the water"), 1)
        self.assertEqual(words_deleted("prrson", "person"), 0)
        self.assertEqual(words_deleted("iamgoing", "i am going"), 0)
        self.assertEqual(words_deleted("the way and the story", "the way and the story"), 0)
        self.assertEqual(words_deleted("altho", "although"), 0)
        self.assertEqual(words_deleted("definit", "definitely"), 0)

    def test_locked_baseline(self):
        import json
        data = json.loads((ROOT / "securekeyboard-project" / "gate2" / "baseline.json").read_text())
        self.assertTrue(data["established"])
        self.assertEqual(data["source"], "tsv")
        self.assertEqual(data["run"], "45545355030")
        self.assertEqual(data["fixed"], 4174)
        self.assertEqual(data["false_positives"], 3)
        self.assertEqual(data["words_deleted"], 0)
        self.assertEqual(data["new_valid_changes"], 0)
        self.assertEqual(data["nonword_lost"], 124)
        self.assertTrue(data["nonword_lost_tracked"])
