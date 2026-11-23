#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Build the Gate 2 corpus. The sentences are templates over a frequency list, not copied prose."""

from __future__ import annotations

import random
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FREQ = ROOT / "securekeyboard-project" / "ci" / "common_english_1000.txt"
WIKI = Path(__file__).resolve().parent / "wikipedia_common_misspellings.txt"
OUT = ROOT / "app" / "src" / "main" / "assets" / "gate2" / "corpus.tsv"
SEED = 7421

ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")
OFFSET = (0.0, 0.5, 1.5)


def pos(ch: str) -> tuple[float, float] | None:
    for r, row in enumerate(ROWS):
        i = row.find(ch)
        if i >= 0:
            return i + OFFSET[r], float(r)
    return None


def adjacent(ch: str) -> list[str]:
    origin = pos(ch)
    if origin is None:
        return []
    out = []
    for row in ROWS:
        for other in row:
            if other == ch:
                continue
            there = pos(other)
            if there is None:
                continue
            dist = ((origin[0] - there[0]) ** 2 + (origin[1] - there[1]) ** 2) ** 0.5
            if dist <= 1.55:
                out.append(other)
    return out


def load_freq() -> list[str]:
    words = []
    seen = set()
    for raw in FREQ.read_text().split():
        word = raw.strip().lower()
        if word.isalpha() and word not in seen and len(word) >= 2:
            seen.add(word)
            words.append(word)
    return words


def weighted_choice(rng: random.Random, words: list[str]) -> str:
    # Rank 0 is the most common. Weight falls off so the sample follows the list.
    rank = min(len(words) - 1, int(rng.random() ** 1.6 * len(words)))
    return words[rank]


ARTICLES = ("the", "a")
PRONOUNS = ("i", "we", "they", "he", "she")
VERBS = ("see", "want", "need", "have", "make", "take", "get", "know", "left", "found", "called")
ADJECTIVES = ("good", "new", "old", "small", "long", "next", "last", "great", "little", "right")
CONTENT = (
    "time", "people", "day", "way", "man", "woman", "child", "world", "life", "hand",
    "part", "place", "case", "week", "company", "system", "program", "question", "work",
    "number", "night", "point", "home", "water", "room", "mother", "area", "money", "story",
    "fact", "month", "lot", "right", "study", "book", "eye", "job", "word", "business",
    "issue", "side", "kind", "head", "house", "service", "friend", "father", "power", "hour",
)


def sentence(rng: random.Random, words: list[str]) -> tuple[str, str]:
    noun = rng.choice(CONTENT) if rng.random() < 0.7 else weighted_choice(rng, words)
    adjective = rng.choice(ADJECTIVES)
    verb = rng.choice(VERBS)
    pattern = rng.randrange(6)
    if pattern == 0:
        text = f"the {noun} is {adjective}"
        focus = noun
    elif pattern == 1:
        text = f"i {verb} the {noun}"
        focus = noun
    elif pattern == 2:
        text = f"{rng.choice(PRONOUNS)} {verb} the {noun}"
        focus = noun
    elif pattern == 3:
        text = f"this {noun} is {adjective}"
        focus = noun
    elif pattern == 4:
        text = f"the {adjective} {noun}"
        focus = noun
    else:
        other = rng.choice(CONTENT)
        text = f"the {noun} and the {other}"
        focus = noun
    return text, focus


def mutate(rng: random.Random, word: str) -> str | None:
    if len(word) < 3:
        return None
    kind = rng.randrange(4)
    if kind == 0:
        i = rng.randrange(len(word))
        options = adjacent(word[i])
        if not options:
            return None
        return word[:i] + rng.choice(options) + word[i + 1 :]
    if kind == 1 and len(word) >= 4:
        i = rng.randrange(len(word) - 1)
        if word[i] == word[i + 1]:
            return None
        return word[:i] + word[i + 1] + word[i] + word[i + 2 :]
    if kind == 2 and len(word) >= 4:
        i = rng.randrange(1, len(word) - 1)
        return word[:i] + word[i + 1 :]
    if kind == 3:
        i = rng.randrange(len(word))
        return word[:i] + word[i] + word[i:]
    return None


def miss_space(rng: random.Random, text: str) -> tuple[str, str] | None:
    parts = text.split()
    if len(parts) < 2:
        return None
    i = rng.randrange(len(parts) - 1)
    if len(parts[i]) < 2 or len(parts[i + 1]) < 2:
        return None
    parts[i] = parts[i] + parts[i + 1]
    del parts[i + 1]
    return " ".join(parts), text


def wiki_rows() -> list[tuple[str, str]]:
    rows = []
    for raw in WIKI.read_text().splitlines():
        if not raw or raw.startswith("#"):
            continue
        left, _, right = raw.partition("\t")
        left, right = left.strip().lower(), right.strip().lower()
        if not left.isalpha() or not right.isalpha() or left == right:
            continue
        if len(left) < 4 or len(right) < 4:
            continue
        rows.append((left, right))
    return rows


ZEN = [
    ("tgus", "this", "this"),
    ("kke", "like", "like"),
    ("om", "on", "on"),
    ("tyies", "tries", "tries"),
    ("thoijg", "thing", "thing"),
    ("fomoeow", "tomorrow", "tomorrow"),
    ("remmebr", "remember", "remember"),
    ("trwfidic", "traffic", "traffic"),
    ("tinuggf", "tonight", "tonight"),
    ("veeore", "before", "before"),
    ("fycjed", "fucked", "fucked"),
    ("uo", "up", "up"),
    ("oiix", "pick", "pick"),
    ("frociers", "groceries", "groceries"),
    ("iamgoing", "i am going", "going"),
    ("idnyi", "if you", "you"),
    ("tge", "the", "the"),
    ("sejd", "send", "send"),
    ("ekse", "else", "else"),
    ("thsi", "this", "this"),
    ("woth", "with", "with"),
    ("ypu", "you", "you"),
    ("realy", "really", "really"),
    ("goung", "going", "going"),
    ("srnd", "send", "send"),
    ("xoredrt", "correct", "correct"),
    ("definately", "definitely", "definitely"),
    ("restaraunt", "restaurant", "restaurant"),
    ("neccessary", "necessary", "necessary"),
    ("accomodate", "accommodate", "accommodate"),
    ("altimetre", "altimeter", "altimeter"),
    ("alieron", "aileron", "aileron"),
    ("transpondor", "transponder", "transponder"),
    ("squwak", "squawk", "squawk"),
]

RARE_CLEAN = [
    "altimeter", "aileron", "transponder", "squawk", "definitely", "restaurant",
    "necessary", "accommodate", "ketut", "wayan", "siddharth", "nguyen", "oksana",
    "shopee", "grab", "gojek", "tokopedia", "grapheneos", "mullvad", "webull", "robinhood",
    "terima", "kasih", "salamat", "bukas", "jalan", "makan",
    "lol", "lmao", "ngl", "tbh", "fr", "bruh", "gonna", "wanna", "yall",
    "3pm", "10k", "b2n", "evtol",
]

WATCH = [
    # typed, intended, focus. These are reported one by one.
    ("you are ill", "you are ill", "ill"),
    ("they were ill", "they were ill", "ill"),
    ("it has been ill", "it has been ill", "ill"),
    ("she fell ill", "she fell ill", "ill"),
    ("he became ill", "he became ill", "ill"),
    ("their house is quiet", "their house is quiet", "their"),
    ("put it over their", "put it over there", "there"),
    ("its color is blue", "its color is blue", "its"),
    ("the form is long", "the form is long", "form"),
    ("i came form home", "i came from home", "from"),
    ("don't", "don't", "don't"),
    ("it's fine", "it's fine", "it's"),
]


def main() -> None:
    rng = random.Random(SEED)
    freq = load_freq()
    rows: list[tuple[str, str, str, str]] = []
    seen_typed: set[str] = set()

    def add(kind: str, typed: str, intended: str, focus: str) -> bool:
        key = kind + "\t" + typed
        if key in seen_typed:
            return False
        seen_typed.add(key)
        rows.append((kind, typed, intended, focus))
        return True

    typos = 0
    attempts = 0
    while typos < 3000 and attempts < 40000:
        attempts += 1
        if rng.random() < 0.55:
            word = weighted_choice(rng, freq)
            if len(word) < 4:
                continue
            typed = mutate(rng, word)
            if not typed or typed == word or typed in freq:
                continue
            if add("typo", typed, word, word):
                typos += 1
            continue
        text, focus = sentence(rng, freq)
        if rng.random() < 0.25:
            missed = miss_space(rng, text)
            if missed is None:
                continue
            typed, intended = missed
            if add("typo", typed, intended, focus):
                typos += 1
            continue
        parts = text.split()
        content = [part for part in parts if len(part) >= 4]
        if not content:
            continue
        target = rng.choice(content)
        typed_word = mutate(rng, target)
        if not typed_word or typed_word == target:
            continue
        typed = text.replace(target, typed_word, 1)
        if add("typo", typed, text, target):
            typos += 1

    for typed, intended, focus in ZEN:
        add("zen", typed, intended, focus)

    wiki = wiki_rows()
    rng.shuffle(wiki)
    kept_wiki = 0
    for typed, intended in wiki:
        if kept_wiki >= 2500:
            break
        add("misspelling", typed, intended, intended)
        kept_wiki += 1

    for typed, intended, focus in WATCH:
        add("watch", typed, intended, focus)

    for word in freq:
        add("top1000", word, word, word)
    for word in RARE_CLEAN:
        add("guard", word, word, word)
    stems = (
        "Ketut", "Wayan", "Siddharth", "Nguyen", "Oksana", "Shopee", "Grab", "Gojek",
        "Tokopedia", "GrapheneOS", "Mullvad", "Webull", "Robinhood", "terima", "kasih",
        "salamat", "bukas", "jalan", "makan", "lol", "lmao", "ngl", "tbh", "bruh",
        "gonna", "wanna", "yall",
    )
    patterns = ("{s}", "@{s}", "#{s}", "{s}3", "{s}2N", "3{s}", "{s}pm")
    attempt = 0
    guards = 0
    while guards < 320 and attempt < 4000:
        stem = stems[attempt % len(stems)]
        if attempt < len(stems) * len(patterns):
            token = patterns[attempt // len(stems)].format(s=stem)
        else:
            token = f"{stem}{attempt}"
        if attempt % 5 == 0:
            token = token.lower()
        attempt += 1
        if add("guard", token, token, token):
            guards += 1
    # Handles and hashtags are typed on purpose.
    for token in ("@ketut", "#jalan", "#shopee", "b2n", "3pm", "10k"):
        add("clean", token, token, token)

    clean_sentences = 0
    while clean_sentences < 2000:
        text, focus = sentence(rng, freq)
        before = len(rows)
        add("clean", text, text, focus)
        if len(rows) > before:
            clean_sentences += 1

    OUT.parent.mkdir(parents=True, exist_ok=True)
    with OUT.open("w", encoding="utf-8") as handle:
        handle.write("# kind\ttyped\tintended\tfocus\n")
        handle.write("# seed=%d typos=%d wiki=%d\n" % (SEED, typos, kept_wiki))
        for kind, typed, intended, focus in rows:
            handle.write(f"{kind}\t{typed}\t{intended}\t{focus}\n")
    counts: dict[str, int] = {}
    for kind, _, _, _ in rows:
        counts[kind] = counts.get(kind, 0) + 1
    print(f"wrote {OUT} rows={len(rows)} {counts}")


if __name__ == "__main__":
    main()
