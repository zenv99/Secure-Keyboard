// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * On-device autocorrect aimed at an iOS-like balance.
 *
 * Typos are scored with a proximity-weighted edit distance: an adjacent-key slip is cheap,
 * a far substitution is not, and one extra or missing letter is allowed. "xoredrt" aligns to
 * "correct" that way (x for c, a shifted r, d for c, one extra r) even though a same-length
 * comparison makes the tail look like a far miss.
 *
 * A word that is already spelled correctly is not replaced. Contractions such as dont → don't
 * and im → I'm are applied only when the typed form is not itself a dictionary word.
 */
object ProximityAutocorrect {
    const val MIN_PROBABILITY = 40
    private const val HEAVY_RAW = 2.2f
    private const val HEAVY_MIN_PROBABILITY = 70
    private const val MAX_LENGTH = 24
    private const val INF = 1e6f
    /** Same edit count needs this much dictionary probability to be a clear win. */
    private const val PROB_MARGIN = 15
    /** A slip-only word must be this much more common than a one-edit-closer word to replace it. */
    private const val SLIP_PROB_MARGIN = 30
    /** A joined word across a space must be at least this common ("over", "know"). */
    private const val SPACE_FOR_LETTER_MIN_PROBABILITY = 120

    /** For each letter, the keys right next to it. A slip onto one of these is a thumb miss, not a different word. */
    private val neighbours: Map<Char, String> by lazy {
        ('a'..'z').associateWith { a ->
            ('a'..'z').filter { it != a && KeyGeometry.qwertyDistance(a, it) <= KeyGeometry.ADJACENT }.joinToString("")
        }
    }

    /** Two neighbouring slips need a common word; each further slip needs a commoner one. */
    private fun slipMinProb(edits: Int): Int = 120 + 10 * (edits - 2)

    /** Top candidates from the last [correct] call, for the signed-APK log. */
    @JvmStatic var lastDebug: String = ""

    data class VocabWord(val word: String, val probability: Int)

    interface WordSource {
        val size: Int
        fun word(index: Int): String
        fun probability(index: Int): Int
        fun indexesNear(first: Char, distance: (Char, Char) -> Float): IntArray
        /**
         * Words the edit search should score. AOSP's dictionary walk also tries a missing
         * first letter and a swap of the first two, not only the first key's neighbours.
         */
        fun candidates(typedLetters: String, distance: (Char, Char) -> Float): IntArray {
            if (typedLetters.isEmpty()) return IntArray(0)
            return indexesNear(typedLetters[0], distance)
        }
        /** Dictionary hit for these letters, or null. "don't" is stored under "dont" only when the source says so. */
        fun exact(letters: String): Pair<String, Int>? = null

        /**
         * Dictionary bigram score for [left] followed by [right]. Zero when the
         * dictionary has no such bigram. The release vocabulary reads this from
         * the binary dictionary; the in-memory list used by unit tests supplies a fixture.
         */
        fun pairScore(left: String, right: String): Int = 0
    }

    /** Dictionary lookups for a one-edit repair. The scan itself is not used. */
    class ExactWords(private val lookup: (String) -> Pair<String, Int>?) : WordSource {
        override val size: Int = 0
        override fun word(index: Int): String = ""
        override fun probability(index: Int): Int = 0
        override fun indexesNear(first: Char, distance: (Char, Char) -> Float): IntArray = IntArray(0)
        override fun exact(letters: String): Pair<String, Int>? = lookup(letters)
    }

    class ListWords(private val items: List<VocabWord>) : WordSource {
        private val exactMap: Map<String, Pair<String, Int>> = buildMap {
            for (item in items) {
                val key = AutocorrectPolicy.lettersOf(item.word)
                if (key.isEmpty()) continue
                val prev = this[key]
                val exactSurface = item.word.equals(key, ignoreCase = true)
                val prevExact = prev != null && prev.first.equals(key, ignoreCase = true)
                // "to" must win over "To'". The apostrophe form shares the letters but is not the word.
                if (prev == null || (exactSurface && !prevExact) || (!prevExact && item.probability > prev.second)) {
                    this[key] = item.word to item.probability
                }
            }
        }
        /** First-letter buckets, same idea as the dictionary vocabulary index. */
        private val byFirst: Map<String, IntArray> = bucket { word ->
            if (word.isEmpty()) null else KeyGeometry.baseLetter(word[0]).toString()
        }
        /** Second letter, so a missing first letter ("ater" → "water") is still found. */
        private val bySecond: Map<Char, IntArray> = bucket { word ->
            if (word.length < 2) null else KeyGeometry.baseLetter(word[1]).toString()
        }.mapKeys { it.key[0] }
        /** First two letters swapped, so "baout" is scored against "about". */
        private val bySwap: Map<String, IntArray> = bucket { word ->
            if (word.length < 2) null else {
                val a = KeyGeometry.baseLetter(word[0])
                val b = KeyGeometry.baseLetter(word[1])
                "$b$a"
            }
        }
        override val size: Int get() = items.size
        override fun word(index: Int) = items[index].word
        override fun probability(index: Int) = items[index].probability
        override fun exact(letters: String) = exactMap[letters]
        override fun pairScore(left: String, right: String): Int {
            val key = left.lowercase(Locale.ROOT) + " " + right.lowercase(Locale.ROOT)
            return FIXTURE_BIGRAMS[key] ?: 0
        }
        override fun indexesNear(first: Char, distance: (Char, Char) -> Float): IntArray {
            val out = ArrayList<Int>()
            val f = KeyGeometry.baseLetter(first)
            for ((key, arr) in byFirst) {
                if (distance(f, key[0]) <= 2.3f) {
                    for (n in arr) out.add(n)
                }
            }
            return out.toIntArray()
        }

        override fun candidates(typedLetters: String, distance: (Char, Char) -> Float): IntArray {
            if (typedLetters.isEmpty()) return IntArray(0)
            val out = ArrayList<Int>()
            val seen = HashSet<Int>()
            fun add(arr: IntArray?) {
                if (arr == null) return
                for (n in arr) if (seen.add(n)) out.add(n)
            }
            add(indexesNear(typedLetters[0], distance))
            add(bySecond[KeyGeometry.baseLetter(typedLetters[0])])
            if (typedLetters.length >= 2) {
                val key = "" + KeyGeometry.baseLetter(typedLetters[0]) + KeyGeometry.baseLetter(typedLetters[1])
                add(bySwap[key])
            }
            return out.toIntArray()
        }

        private fun bucket(keyOf: (String) -> String?): Map<String, IntArray> = buildMap {
            val groups = HashMap<String, ArrayList<Int>>()
            for (i in items.indices) {
                val key = keyOf(items[i].word) ?: continue
                groups.getOrPut(key) { ArrayList() }.add(i)
            }
            for ((key, list) in groups) put(key, list.toIntArray())
        }

        companion object {
            /**
             * Bigrams for this in-memory list. The release keyboard does not use them.
             * It reads bigrams from the binary dictionary.
             */
            private val FIXTURE_BIGRAMS = hashMapOf(
                "i am" to 80, "am going" to 80, "see you" to 80, "you tomorrow" to 70,
                "thank you" to 80, "on my" to 70, "my way" to 70, "what time" to 80,
                "gonna go" to 80, "is going" to 80, "you are" to 40, "let me" to 40,
                "be right" to 30, "right back" to 40, "on the" to 30, "in the" to 30,
                "to the" to 30, "for you" to 30, "with me" to 30, "call me" to 40,
                "tell me" to 40, "meet you" to 30, "need to" to 20, "want to" to 20,
                "if you" to 80, "you need" to 40,
                "over there" to 160, "of their" to 160, "know it's" to 160,
                "away from" to 160, "a form" to 160,
                "have to" to 20, "going to" to 40, "to go" to 30, "at home" to 30,
            )
        }
    }

    /**
     * Unambiguous contractions. Forms that are also ordinary words (ill, its, lets, id)
     * are intentionally absent so a valid word is not rewritten.
     */
    private val contractions = mapOf(
        "dont" to "don't",
        "cant" to "can't",
        "wont" to "won't",
        "isnt" to "isn't",
        "arent" to "aren't",
        "wasnt" to "wasn't",
        "werent" to "weren't",
        "didnt" to "didn't",
        "doesnt" to "doesn't",
        "couldnt" to "couldn't",
        "wouldnt" to "wouldn't",
        "shouldnt" to "shouldn't",
        "hasnt" to "hasn't",
        "havent" to "haven't",
        "hadnt" to "hadn't",
        "youre" to "you're",
        "theyre" to "they're",
        "youve" to "you've",
        "theyve" to "they've",
        "weve" to "we've",
        "ive" to "I've",
        "im" to "I'm",
        "thats" to "that's",
        "whats" to "what's",
        "heres" to "here's",
        "youll" to "you'll",
        "theyll" to "they'll",
        "itll" to "it'll",
        "couldve" to "could've",
        "shouldve" to "should've",
        "wouldve" to "would've",
    )

    fun correct(
        typed: String,
        words: WordSource,
        distance: (Char, Char) -> Float = KeyGeometry::qwertyDistance,
        kept: Boolean = false,
        sentenceStart: Boolean = false,
        previous: String? = null,
        /** One touch point per typed letter, in the same units as [centreOf]. Null when the press position is unknown. */
        touches: Array<FloatArray?>? = null,
        centreOf: ((Char) -> FloatArray?)? = null,
        /** False for the halves of a split and other partial pieces: the slip rules are for whole words only. */
        slips: Boolean = true,
    ): String? {
        // C3 is off by default since 1.0.19 (Zen: 1.0.17 typed worse than 1.0.16).
        val slipsOn = slips && helium314.keyboard.latin.TypingAddons.on(helium314.keyboard.latin.TypingAddons.slipRules)
        if (kept || SlangWords.isSlang(typed) || AutocorrectPolicy.isLiteralToken(typed) || isMixedCase(typed)) return null
        if (EnglishVariants.isVariant(typed)) return null
        if (AutocorrectPolicy.lettersOf(typed) in DO_NOT_SPLIT) return null
        val typedLetters = AutocorrectPolicy.lettersOf(typed)
        // A lone "i" is the pronoun. Mixed forms such as "iPhone" already returned above.
        if (typedLetters == "i" && typed.length == 1) return if (typed == "I") null else "I"
        if (typed.length !in 2..MAX_LENGTH || typedLetters.length !in 2..MAX_LENGTH) return null
        // Real-word pairs (their/there, its/it's, form/from, ill/I'll) are decided
        // on the commit path from dictionary bigrams. This fixer only sees non-words.
        val exactHit = words.exact(typedLetters)
        // "om" is in the dictionary and "on" is the word people mean. A common
        // two-letter word (probability at or above 160) still stays.
        // "me" stays. "om" is missing or rarer than this, so "on" can replace it.
        val rareDigram = typedLetters.length == 2 && (exactHit == null || exactHit.second < 120)
        if (!rareDigram && isExactVocabularyWord(typed, words, distance)) {
            if (sentenceStart && typed.first().isLowerCase()) {
                return applyCase(typed, typed, true)
            }
            return null
        }

        contractions[typedLetters]?.let { form ->
            return applyCase(typed, form, sentenceStart)
        }
        // "DONT" / "NASA": caps-lock still expands a contraction. An unknown all-caps word stays.
        if (isAllCaps(typed)) return null
        if (typedLetters == "iw") return applyCase(typed, "is", sentenceStart)

        val limit = maxRawCost(typedLetters.length)
        if (limit <= 0f) {
            lastDebug = "limit0"
            return null
        }
        // "veeore" (6) needs three edits. "tinuggf" (7) needs four neighbour-key changes.
        val budget = when {
            typedLetters.length >= 7 -> 4
            typedLetters.length >= 6 -> 3
            else -> 2
        }
        val first = typedLetters[0]
        val indexes = words.candidates(typedLetters, distance)
        var bestScore = INF
        var bestWord: String? = null
        var bestRaw = INF
        var bestProb = 0
        var bestEdits = 99
        var secondScore = INF
        var secondEdits = 99
        var secondProb = 0
        var secondRaw = INF
        var secondWord: String? = null
        var commonWord: String? = null
        var commonRaw = INF
        val traced = ArrayList<String>(6)
        var slipWord: String? = null
        var slipEdits = 99
        var slipProb = 0
        var slipRaw = INF
        for (index in indexes) {
            val probability = words.probability(index)
            if (probability < MIN_PROBABILITY) continue
            val candidate = words.word(index)
            val candidateLetters = AutocorrectPolicy.lettersOf(candidate)
            if (candidateLetters.isEmpty()) continue
            if (candidateLetters == typedLetters) continue
            val lenDiff = abs(candidateLetters.length - typedLetters.length)
            if (lenDiff > 2) continue
            // A different first letter can be one neighbouring slip ("kke" → "like").
            // It cannot turn "calender" into the shorter name "xander".
            if (candidateLetters[0] != typedLetters[0] && lenDiff > 1) continue
            // "xored" is a prefix of "xoredrt" with two leftovers. That is not one slip.
            if (lenDiff >= 2 && typedLetters.startsWith(candidateLetters)) continue
            // "uo" may become "up". "duo" starts on D, which is not next to U.
            if (!firstLetterNear(typedLetters, candidateLetters)) continue
            if (touches == null
                && AospAutoCommit.damerau(typedLetters, candidateLetters) == 1
                && indexAlignedFarChange(typedLetters, candidateLetters, distance)
            ) continue
            val raw = alignmentCost(typedLetters, candidateLetters, distance, 8f, touches, centreOf)
            val edits = editCount(typedLetters, candidateLetters, distance)
            val halves = if (edits >= 2) editHalves(typedLetters, candidateLetters, distance) else 2 * edits
            // One edit past the budget is allowed for a same-length word reached only through
            // neighbouring keys ("afyedbikn" is five neighbour slips from "afternoon").
            // It still ranks after every word inside the budget.
            if (edits > budget && !(slipsOn && edits == budget + 1 && halves == edits && typedLetters.length >= 7
                    && candidateLetters.length == typedLetters.length)) continue
            if (raw > HEAVY_RAW && probability < HEAVY_MIN_PROBABILITY && edits > 1) continue
            val rankEdits = edits.coerceAtMost(30)
            if (traced.size < 5) traced.add("$candidateLetters:e$edits:h$halves:p$probability:r${"%.2f".format(raw)}")
            // Two neighbouring slips are as likely as one dropped or added letter.
            // "ocet": "over" (two slips, common) beats "oct" (one dropped letter, rarer).
            if (slipsOn && edits >= 2 && halves == edits && edits - 1 <= budget && probability >= slipMinProb(edits)
                && (slipWord == null || edits < slipEdits || (edits == slipEdits && probability > slipProb))) {
                slipWord = candidate
                slipEdits = edits
                slipProb = probability
                slipRaw = raw
            }
            var score = rankEdits * 1000f - probability + raw * 40f
            // Keeping the typed first letter beats a neighbour-key change of that letter ("on" over "I'm").
            val transposed = isTransposition(typedLetters, candidateLetters)
            if (candidateLetters[0] != typedLetters[0] && !transposed) score += 500f
            if (transposed) score -= 400f
            // A letter far from the key that was tapped cannot outrank a neighbour of that key.
            // "sejd" is next to "send". "used" starts on a distant key.
            if (typedLetters.isNotEmpty() && candidateLetters.isNotEmpty()
                && KeyGeometry.qwertyDistance(typedLetters[0], candidateLetters[0]) > KeyGeometry.ADJACENT
            ) {
                score += 3f
            }
            // AOSP weights the first key more: the user did press a key next to that letter.
            if (typedLetters[0] == candidateLetters[0]) score -= 0.12f
            val context = if (previous == null) 0 else words.pairScore(previous, candidate)
            if (context >= 40) score -= 0.55f
            else if (context > 12) score -= 0.25f
            val sameAsBest = bestWord != null && AutocorrectPolicy.lettersOf(bestWord!!) == candidateLetters
            if (probability >= 180 && raw < commonRaw) {
                commonRaw = raw
                commonWord = candidate
            }
            if (score < bestScore) {
                if (!sameAsBest) {
                    secondScore = bestScore
                    secondEdits = bestEdits
                    secondProb = bestProb
                    secondRaw = bestRaw
                    secondWord = bestWord
                }
                bestScore = score
                bestRaw = raw
                bestProb = probability
                bestEdits = rankEdits
                bestWord = candidate
            } else if (!sameAsBest && score < secondScore) {
                secondScore = score
                secondEdits = rankEdits
                secondProb = probability
                secondRaw = raw
                secondWord = candidate
            }
        }
        // "tgus" is one key from "thus" and two keys from "this". "this" is the word.
        if (bestWord != null && bestProb < 110 && commonWord != null
            && commonWord != bestWord && commonRaw - bestRaw <= 1.0f) {
            bestWord = commonWord
            bestRaw = commonRaw
        }
        // A same-length word reached only by neighbouring slips replaces a best guess that is one
        // edit closer only by throwing away typed letters, when the slip word is clearly more common.
        // A guess that adds a missed letter ("wrd" → "word") is left alone.
        if (slipWord != null && bestWord != null && slipWord != bestWord && slipEdits == bestEdits + 1
            && slipProb >= bestProb + SLIP_PROB_MARGIN
            && AutocorrectPolicy.lettersOf(slipWord!!).length == typedLetters.length
            && AutocorrectPolicy.lettersOf(bestWord!!).length < typedLetters.length
            && editHalves(typedLetters, AutocorrectPolicy.lettersOf(bestWord!!), distance) == 2 * bestEdits
        ) {
            secondWord = bestWord
            secondEdits = slipEdits
            secondProb = bestProb
            secondRaw = bestRaw
            bestWord = slipWord
            bestEdits = slipEdits
            bestProb = slipProb
            bestRaw = slipRaw
        }
        val chosen = bestWord
        val bestFirst = chosen?.let { AutocorrectPolicy.lettersOf(it).firstOrNull() }
        val secondFirst = secondWord?.let { AutocorrectPolicy.lettersOf(it).firstOrNull() }
        val keepsFirst = bestFirst != null && bestFirst == typedLetters.firstOrNull() && secondFirst != bestFirst
        val swapWins = chosen != null && isTransposition(typedLetters, AutocorrectPolicy.lettersOf(chosen))
            && (secondWord == null || !isTransposition(typedLetters, AutocorrectPolicy.lettersOf(secondWord)))
        val marginOk = chosen != null && (
            secondEdits > bestEdits
                || bestProb >= secondProb + PROB_MARGIN
                || (typedLetters.length <= 3 && bestEdits <= 1 && bestProb >= 150 && bestProb >= secondProb + 8)
                || secondRaw - bestRaw >= 0.15f
                || keepsFirst
                || swapWins
            )
        lastDebug = "cands=${indexes.size} budget=$budget best=${chosen ?: "-"}:e$bestEdits:p$bestProb " +
            "second=e$secondEdits:p$secondProb margin=$marginOk top=${traced.joinToString(",")}"
        if (chosen == null || !marginOk) return null
        return applyCase(typed, chosen, sentenceStart)
    }

    /** True when the candidate's first letter is the typed letter or a neighbouring key. */
    @JvmStatic
    fun firstLetterNear(typedLetters: String, candidateLetters: String): Boolean {
        if (typedLetters.isEmpty() || candidateLetters.isEmpty()) return false
        if (typedLetters[0] == candidateLetters[0]) return true
        // "htis" → "this", "omre" → "more". One adjacent swap is one edit even
        // when the first letter is the one that moved.
        if (isTransposition(typedLetters, candidateLetters)) return true
        return KeyGeometry.qwertyDistance(typedLetters[0], candidateLetters[0]) <= KeyGeometry.ADJACENT
    }

    /**
     * Edits that are an adjacent key, a one-key same-row skip, a transposition,
     * or a doubled or dropped letter. A far substitution does not count.
     */
    fun editCount(
        typed: String,
        candidate: String,
        distance: (Char, Char) -> Float = KeyGeometry::qwertyDistance,
    ): Int {
        val n = typed.length
        val m = candidate.length
        if (n == 0 || m == 0 || abs(n - m) > 3) return 99
        val inf = 99
        var prev2 = IntArray(m + 1) { inf }
        var prev = IntArray(m + 1) { inf }
        var curr = IntArray(m + 1) { inf }
        prev[0] = 0
        for (j in 1..m) prev[j] = j.coerceAtMost(inf)
        for (i in 1..n) {
            curr[0] = i.coerceAtMost(inf)
            for (j in 1..m) {
                val sub = when {
                    typed[i - 1] == candidate[j - 1] -> 0
                    oneKey(typed[i - 1], candidate[j - 1], distance) -> 1
                    else -> inf
                }
                var best = min(prev[j - 1] + sub, min(prev[j] + 1, curr[j - 1] + 1))
                if (i > 1 && j > 1 && typed[i - 1] == candidate[j - 2] && typed[i - 2] == candidate[j - 1]) {
                    best = min(best, prev2[j - 2] + 1)
                }
                curr[j] = best.coerceAtMost(inf)
            }
            val oldest = prev2
            prev2 = prev
            prev = curr
            curr = oldest
        }
        return prev[m]
    }

    /**
     * [editCount] in half edits: a neighbouring-key substitution or a swap of two letters is 1,
     * a one-key same-row skip or a doubled or dropped letter is 2. A far substitution does not count.
     */
    fun editHalves(
        typed: String,
        candidate: String,
        distance: (Char, Char) -> Float = KeyGeometry::qwertyDistance,
    ): Int {
        val n = typed.length
        val m = candidate.length
        if (n == 0 || m == 0 || abs(n - m) > 3) return 99
        val inf = 99
        var prev2 = IntArray(m + 1) { inf }
        var prev = IntArray(m + 1) { inf }
        var curr = IntArray(m + 1) { inf }
        prev[0] = 0
        for (j in 1..m) prev[j] = (2 * j).coerceAtMost(inf)
        for (i in 1..n) {
            curr[0] = (2 * i).coerceAtMost(inf)
            for (j in 1..m) {
                val a = typed[i - 1]
                val b = candidate[j - 1]
                val sub = when {
                    a == b -> 0
                    distance(a, b) <= KeyGeometry.ADJACENT -> 1
                    oneKey(a, b, distance) -> 2
                    else -> inf
                }
                var best = min(prev[j - 1] + sub, min(prev[j] + 2, curr[j - 1] + 2))
                if (i > 1 && j > 1 && a == candidate[j - 2] && typed[i - 2] == b) {
                    best = min(best, prev2[j - 2] + 1)
                }
                curr[j] = best.coerceAtMost(inf)
            }
            val oldest = prev2
            prev2 = prev
            prev = curr
            curr = oldest
        }
        return prev[m]
    }

    /** A same-length change that is not a neighbour key and not a transposition of two letters. */
    private fun indexAlignedFarChange(
        typed: String,
        candidate: String,
        distance: (Char, Char) -> Float,
    ): Boolean {
        if (typed.length != candidate.length) return false
        var i = 0
        while (i < typed.length) {
            if (typed[i] != candidate[i]) {
                val swap = i + 1 < typed.length
                    && typed[i] == candidate[i + 1]
                    && typed[i + 1] == candidate[i]
                if (swap) {
                    i += 2
                    continue
                }
                if (!oneKey(typed[i], candidate[i], distance)) return true
            }
            i++
        }
        return false
    }

    private fun isTransposition(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var i = 0
        var swaps = 0
        while (i < a.length) {
            if (a[i] != b[i]) {
                if (i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] && a[i] != a[i + 1]) {
                    swaps++
                    i += 2
                    continue
                }
                return false
            }
            i++
        }
        return swaps == 1
    }

    @JvmStatic
    fun isSingleTransposition(typed: String, commit: String): Boolean =
        isTransposition(AutocorrectPolicy.lettersOf(typed), AutocorrectPolicy.lettersOf(commit))

    /**
     * One dictionary edit that should be committed when the native suggestion left the
     * typo unchanged: an adjacent transposition (including a swapped first letter),
     * a doubled letter, a single missing letter, or one neighbouring-key substitution.
     * Far substitutions are not candidates, so a personal name is not rewritten.
     * A non-word may also take one substitution or deletion onto any key when that
     * candidate is frequent and clearly ahead of the others.
     */
    @JvmStatic
    fun commonOneEdit(letters: String, words: WordSource): String? {
        if (letters.length !in 2..18) return null
        if (SlangWords.isSlang(letters) || EnglishVariants.isVariant(letters)) return null
        // An abbreviation or a common word is not a typo. "apr" and "usa" stay.
        // "id" is left to the apostrophe path. A non-word still gets one edit below.
        if (Abbreviations.isAbbreviation(letters) || CommonWords.contains(letters)) return null
        val self = words.exact(letters)
        if (self != null && self.first.equals(letters, ignoreCase = true)) return null
        // A top-20k token is not rearranged into another word. Other edits still apply.
        val skipTranspose = FrequentWords.contains(letters)
        var bestWord: String? = null
        var bestProb = 0
        // Every word the edits below reach, with how common it is. The slip itself is priced below.
        val pool = LinkedHashMap<String, Int>()
        fun consider(candidate: String, minimum: Int) {
            if (candidate == letters || candidate.length !in 2..18) return
            val hit = words.exact(candidate) ?: return
            if (hit.second < minimum) return
            if (candidate.length >= 3) pool[hit.first] = hit.second
            if (hit.second <= bestProb) return
            bestProb = hit.second
            bestWord = hit.first
        }
        if (!skipTranspose) {
            val chars = letters.toCharArray()
            for (i in 0 until chars.size - 1) {
                val saved = chars[i]
                chars[i] = chars[i + 1]
                chars[i + 1] = saved
                consider(String(chars), 80)
                chars[i + 1] = chars[i]
                chars[i] = saved
            }
        }
        for (i in letters.indices) {
            // Only a doubled letter is removed. Dropping any letter turns "usa" into "us".
            val repeated = (i > 0 && letters[i] == letters[i - 1]) || (i + 1 < letters.length && letters[i] == letters[i + 1])
            if (!repeated) continue
            consider(letters.removeRange(i, i + 1), 80)
        }
        for (i in 0..letters.length) {
            for (ch in 'a'..'z') {
                val doubling = (i > 0 && letters[i - 1] == ch) || (i < letters.length && letters[i] == ch)
                // A long token does not grow a new last letter. That is how a name becomes a
                // different dictionary word. Doubling a letter ("bok" → "book") still counts.
                if (!doubling && (letters.length > 6 || (letters.length >= 8 && i == letters.length))) continue
                consider(letters.substring(0, i) + ch + letters.substring(i), if (doubling) 80 else 170)
            }
        }
        // A non-word may lose one letter or change one letter when that word is
        // common and ahead of the other one-edit words. A two-letter stub ("we"
        // from "wek") is not a correction. A same-length word beats a shorter one.
        val alts = ArrayList<Pair<String, Int>>()
        val nearAlts = ArrayList<Pair<String, Int>>()
        fun alt(candidate: String, minimum: Int, near: Boolean = false) {
            if (candidate == letters || candidate.length !in 3..18) return
            if (candidate.length + 1 < letters.length) return
            val hit = words.exact(candidate) ?: return
            if (hit.second < minimum) return
            if (hit.first.equals(letters, ignoreCase = true)) return
            pool[hit.first] = hit.second
            alts.add(hit.first to hit.second)
            if (near) nearAlts.add(hit.first to hit.second)
        }
        for (i in letters.indices) {
            alt(letters.removeRange(i, i + 1), 80)
        }
        for (i in letters.indices) {
            for (ch in 'a'..'z') {
                if (ch == letters[i]) continue
                alt(letters.substring(0, i) + ch + letters.substring(i + 1), 80,
                    near = neighbours[letters[i]]?.contains(ch) == true)
            }
        }
        // A letter that sits next to the typed one is a thumb miss ("oark" -> "park"). When such a
        // word exists it is chosen among the neighbour slips only, so "dark" and "mark", which
        // need a far key, do not make the answer look unclear.
        if (nearAlts.isNotEmpty() && alts.size > nearAlts.size) {
            val nearBest = nearAlts.maxOf { it.second }
            val farBest = alts.filter { a -> nearAlts.none { it.first == a.first } }.maxOfOrNull { it.second } ?: 0
            if (nearBest + 80 > farBest) {
                alts.clear()
                alts.addAll(nearAlts)
            }
        }
        if (alts.isNotEmpty()) {
            alts.sortByDescending { it.second }
            val top = alts[0]
            val second = alts.firstOrNull { !it.first.equals(top.first, ignoreCase = true) }?.second ?: 0
            val shorterThanTyped = AutocorrectPolicy.lettersOf(top.first).length < letters.length
            val keptLonger = bestWord != null &&
                AutocorrectPolicy.lettersOf(bestWord!!).length >= letters.length &&
                shorterThanTyped &&
                top.second < bestProb + 80
            if (!keptLonger && top.second >= second + 15 && top.second > bestProb) {
                bestWord = top.first
                bestProb = top.second
            }
        }
        val original = bestWord ?: twoNeighbourSlips(letters, words)
        return channelChoice(letters, pool, original)
    }

    /**
     * Noisy channel: a word's score is how common it is minus a price for the slip that would
     * have turned it into what was typed. A neighbouring key, a doubled letter and a swap are
     * cheap; a far key, or a letter from nowhere, is not. "masage" is one missed letter from
     * "massage" and several edits from the more common "massacre", so "massage" wins. The
     * word the older rules chose is kept unless another one is clearly ahead.
     * Offline, on 4,000 simulated typos, this beat commonness alone by about ten points.
     */
    private fun channelChoice(letters: String, pool: Map<String, Int>, original: String?): String? {
        if (pool.isEmpty()) return original
        var best: String? = null
        var bestScore = Double.NEGATIVE_INFINITY
        var secondScore = Double.NEGATIVE_INFINITY
        var bestCost = 0.0
        for ((word, probability) in pool) {
            val cost = channelCost(letters, word)
            val score = probability - CHANNEL_LAMBDA * cost
            if (score > bestScore) {
                secondScore = bestScore
                bestScore = score
                best = word
                bestCost = cost
            } else if (score > secondScore) {
                secondScore = score
            }
        }
        val top = best ?: return original
        if (original == null) {
            return if (bestCost <= 1.0 && bestScore >= secondScore + CHANNEL_MARGIN_UNSURE) top else null
        }
        if (top.equals(original, ignoreCase = true)) return original
        val originalProbability = pool[original] ?: return original
        val originalScore = originalProbability - CHANNEL_LAMBDA * channelCost(letters, original)
        return if (bestScore >= originalScore + CHANNEL_MARGIN) top else original
    }

    private const val CHANNEL_LAMBDA = 100.0
    private const val CHANNEL_MARGIN = 25.0
    private const val CHANNEL_MARGIN_UNSURE = 40.0

    /** The price of the slips that turn [candidate] into what was [typed]: a weighted Damerau-Levenshtein. */
    @JvmStatic
    fun channelCost(typed: String, candidate: String): Double {
        val t = AutocorrectPolicy.lettersOf(typed).lowercase()
        val c = AutocorrectPolicy.lettersOf(candidate).lowercase()
        val n = t.length
        val m = c.length
        val d = Array(n + 1) { DoubleArray(m + 1) }
        for (i in 1..n) d[i][0] = i * 0.9
        for (j in 1..m) d[0][j] = j * 0.9
        for (i in 1..n) {
            for (j in 1..m) {
                val a = t[i - 1]
                val b = c[j - 1]
                val substitute = if (a == b) 0.0 else if (neighbours[a]?.contains(b) == true) 0.5 else 1.0
                val missed = if (j > 1 && c[j - 1] == c[j - 2]) 0.8 else 0.9
                val extra = if (i > 1 && t[i - 1] == t[i - 2]) 0.5 else 0.8
                var best = minOf(d[i - 1][j - 1] + substitute, d[i - 1][j] + extra, d[i][j - 1] + missed)
                if (i > 1 && j > 1 && t[i - 1] == c[j - 2] && t[i - 2] == c[j - 1]) best = minOf(best, d[i - 2][j - 2] + 0.6)
                d[i][j] = best
            }
        }
        return d[n][m]
    }

    /**
     * Two thumb misses in one word ("relrit" for "report": p next to l, o next to i). The first
     * letter stays, both changed letters are keys next to the typed ones, and the word must be
     * common and clearly ahead of any other word reached the same way.
     */
    private fun twoNeighbourSlips(letters: String, words: WordSource): String? {
        if (letters.length !in 5..10) return null
        var best: Pair<String, Int>? = null
        var second = 0
        for (i in 1 until letters.length - 1) {
            val near1 = neighbours[letters[i]] ?: continue
            for (j in i + 1 until letters.length) {
                val near2 = neighbours[letters[j]] ?: continue
                for (a in near1) for (b in near2) {
                    val sb = StringBuilder(letters)
                    sb.setCharAt(i, a)
                    sb.setCharAt(j, b)
                    val hit = words.exact(sb.toString()) ?: continue
                    if (hit.second < TWO_SLIP_MIN_PROBABILITY) continue
                    if (hit.first.equals(letters, ignoreCase = true)) continue
                    val top = best
                    if (top == null || hit.second > top.second) {
                        if (top != null && !top.first.equals(hit.first, ignoreCase = true)) second = maxOf(second, top.second)
                        best = hit.first to hit.second
                    } else if (!top.first.equals(hit.first, ignoreCase = true)) {
                        second = maxOf(second, hit.second)
                    }
                }
            }
        }
        val winner = best ?: return null
        return if (winner.second >= second + TWO_SLIP_MARGIN) winner.first else null
    }

    private const val TWO_SLIP_MIN_PROBABILITY = 120
    private const val TWO_SLIP_MARGIN = 25

    /**
     * True when [candidate] can come from [typed] by fat-finger slips only: the first
     * letter stays (a word of up to four letters may start one key over), changed letters are neighbouring keys, and a typed letter that is
     * dropped is a double tap or sits next to the key before or after it. A word of
     * eight or more letters may also carry one stray key. "thoijg" → "thing" passes;
     * "ketut" → "jett" and "evtol" → "evil" drop a letter from nowhere and do not.
     */
    @JvmStatic
    fun isFatFingerFix(typed: String, candidate: String): Boolean {
        val t = AutocorrectPolicy.lettersOf(typed)
        val c = AutocorrectPolicy.lettersOf(candidate)
        fun near(a: Char, b: Char) = a == b || KeyGeometry.qwertyDistance(a, b) <= KeyGeometry.ADJACENT
        // A short word may start one key over ("kke" → "like"); a longer one keeps its first letter.
        if (t.isEmpty() || c.isEmpty() || (t[0] != c[0] && (t.length > 4 || !near(t[0], c[0])))) return false
        val n = t.length
        val m = c.length
        val inf = 99
        val stray = Array(n + 1) { IntArray(m + 1) { inf } }
        stray[0][0] = 0
        for (i in 0..n) for (j in 0..m) {
            val cur = stray[i][j]
            if (cur >= inf) continue
            if (i < n && j < m && near(t[i], c[j]) && cur < stray[i + 1][j + 1]) stray[i + 1][j + 1] = cur
            if (i + 1 < n && j + 1 < m && t[i] == c[j + 1] && t[i + 1] == c[j] && cur < stray[i + 2][j + 2]) {
                stray[i + 2][j + 2] = cur
            }
            if (j < m && cur < stray[i][j + 1]) stray[i][j + 1] = cur
            if (i < n) {
                val beside = (i > 0 && near(t[i], t[i - 1])) || (i + 1 < n && near(t[i], t[i + 1]))
                val next = cur + if (beside) 0 else 1
                if (next < stray[i + 1][j]) stray[i + 1][j] = next
            }
        }
        return stray[n][m] <= if (n >= 8) 1 else 0
    }

    /**
     * A name the dictionary does not know stays as typed. A token under six letters
     * is one word ("wayan" is not "way an"). A name does not become a different
     * proper noun by gaining a last letter ("siddharth" is not "Siddhartha") or, when
     * typed in lowercase, through one neighbouring key ("jalan" is not "Japan").
     * A longer run-on ("whenbyou") still splits, and common words still correct.
     */
    @JvmStatic
    fun keepsName(typed: String, commit: String): Boolean {
        if (typed.equals(commit, ignoreCase = true)) return false
        val typedLetters = AutocorrectPolicy.lettersOf(typed)
        val commitLetters = AutocorrectPolicy.lettersOf(commit)
        if (typedLetters.isEmpty() || commitLetters.isEmpty()) return false
        if (commit.any { it == ' ' }) return typedLetters.length < 6
        if (commit.firstOrNull { it.isLetter() }?.isUpperCase() != true) return false
        if (typedLetters.length >= 8 && commitLetters.length == typedLetters.length + 1
            && commitLetters.startsWith(typedLetters)
        ) return true
        if (typed.any { it.isUpperCase() }) return false
        if (typedLetters.length < 5 || typedLetters.length != commitLetters.length) return false
        val diffs = typedLetters.indices.filter { typedLetters[it] != commitLetters[it] }
        return diffs.size == 1
            && KeyGeometry.qwertyDistance(typedLetters[diffs[0]], commitLetters[diffs[0]]) <= KeyGeometry.ADJACENT
    }

    /**
     * A native suggestion that must not replace what was typed: a short run-on,
     * a personal name gaining a last letter, or a neighbouring-key change of a
     * longer token. A distant letter ("hullo" → "hello") still stands.
     * A capital in the middle of a sentence is handled by the caller when the
     * previous word is known; a capitalized typo such as "Hullo" still corrects.
     */
    @JvmStatic
    @JvmOverloads
    fun blocksCommit(typed: String, commit: String, previous: String? = null): Boolean {
        if (typed.equals(commit, ignoreCase = true)) return false
        if (SlangWords.isSlang(typed)) return true
        val typedLetters = AutocorrectPolicy.lettersOf(typed)
        val commitLetters = AutocorrectPolicy.lettersOf(commit)
        if (typedLetters.isEmpty() || commitLetters.isEmpty()) return false
        if (commit.any { it == ' ' }) {
            if (typedLetters.length < 6) return true
            val first = commit.substringBefore(' ')
            if (first.length == 1 && typedLetters.length >= 2 && typedLetters[0] == typedLetters[1]
                && first.equals(typedLetters[0].toString(), ignoreCase = true)
            ) return true
        }
        if (typedLetters.length == commitLetters.length + 1) {
            for (i in typedLetters.indices) {
                if (typedLetters.removeRange(i, i + 1) != commitLetters) continue
                val repeated = (i > 0 && typedLetters[i] == typedLetters[i - 1])
                    || (i + 1 < typedLetters.length && typedLetters[i] == typedLetters[i + 1])
                if (!repeated) return true
                break
            }
        }
        if (typedLetters.length >= 8 && commitLetters.length == typedLetters.length + 1
            && commitLetters.startsWith(typedLetters)
        ) return true
        if (previous != null && previous.any { it.isLetter() }) {
            val letters = typed.filter { it.isLetter() }
            val capitalized = letters.length >= 2 && letters[0].isUpperCase() && !letters.all { it.isUpperCase() }
            // A capital token after another word is not split and does not grow a letter.
            // A one-letter typo such as "Hullo" still becomes "hello".
            if (capitalized && (commit.any { it == ' ' } || commitLetters.length != typedLetters.length)) return true
        }
        if (typedLetters.length == commitLetters.length) {
            val diffs = typedLetters.indices.filter { typedLetters[it] != commitLetters[it] }
            if (diffs.size == 1 && typedLetters.length >= 5) {
                val distance = KeyGeometry.qwertyDistance(typedLetters[diffs[0]], commitLetters[diffs[0]])
                // A neighbouring key on a longer token is how a name becomes a common word.
                // A distant letter ("hullo" → "hello") is still the native suggestion.
                if (distance <= KeyGeometry.ADJACENT) return true
            }
        }
        return false
    }

    private fun oneKey(a: Char, b: Char, distance: (Char, Char) -> Float): Boolean {
        val d = distance(a, b)
        if (d <= KeyGeometry.ADJACENT) return true
        return KeyGeometry.sameRow(a, b) && d <= 2.15f
    }

    /** True when [candidate] is a believable fat-finger or one-edit fix of an unknown [typed] word. */
    fun isPlausibleCorrection(typed: String, candidate: String): Boolean {
        if (AutocorrectPolicy.isCaseApostropheOrAccentOnly(typed, candidate)) return true
        val a = AutocorrectPolicy.lettersOf(typed)
        val b = AutocorrectPolicy.lettersOf(candidate)
        if (a.isEmpty() || b.isEmpty() || abs(a.length - b.length) > 2) return false
        val typedFirst = a[0]
        val candidateFirst = b[0]
        // "uo" is next to "up". "Duo" starts on D, which is not next to U.
        if (KeyGeometry.qwertyDistance(typedFirst, candidateFirst) > KeyGeometry.ADJACENT) return false
        val raw = alignmentCost(a, b, KeyGeometry::qwertyDistance, maxRawCost(a.length) + 0.01f)
        return raw <= maxRawCost(a.length)
    }

    fun maxRawCost(length: Int): Float = when {
        length <= 1 -> 0f
        // One adjacent slip ("om" → "on"). A far two-letter substitution still costs more than this.
        length == 2 -> 1.05f
        // Two adjacent slips on a short common word ("tgus" → "this", "kke" → "like").
        length <= 5 -> 2.25f
        length == 6 -> 2.40f
        else -> 3.50f
    }

    /**
     * The space bar landed where a nearby letter belonged: "gobi g" → "going",
     * "havi g" → "having". [fragment] is the short token typed after the space.
     * Returns null when both pieces are already real words, so "the cat" stays.
     */
    fun spaceSlip(
        previous: String,
        fragment: String,
        words: WordSource,
        distance: (Char, Char) -> Float = KeyGeometry::qwertyDistance,
    ): String? {
        val left = AutocorrectPolicy.lettersOf(previous)
        val right = AutocorrectPolicy.lettersOf(fragment)
        if (left.length !in 2..16 || right.length !in 1..4) return null
        if (AutocorrectPolicy.isLiteralToken(previous) || AutocorrectPolicy.isLiteralToken(fragment)) return null
        val leftKnown = isExactVocabularyWord(previous, words, distance)
        val rightKnown = right.length >= 2 && isExactVocabularyWord(fragment, words, distance)
        // A real word is not eaten to build a longer one. "way" stays in "the way and",
        // and a real next word such as "and" or "is" is not a slipped letter.
        if (leftKnown || rightKnown) return null
        var best: String? = null
        var bestRaw = INF
        // Only letters that sit beside the space bar. A wider set was joining real words.
        for (extra in charArrayOf('c', 'n', 'b', 'v', 'm')) {
            val glued = left + extra + right
            if (glued.length !in 2..MAX_LENGTH) continue
            val exact = knownWord(glued, words, distance)
            val candidate: String
            val raw: Float
            if (exact != null) {
                candidate = exact
                raw = 0f
            } else if (leftKnown) {
                continue
            } else {
                val fixed = correct(glued, words, distance, slips = false) ?: continue
                val fixedLetters = AutocorrectPolicy.lettersOf(fixed)
                raw = alignmentCost(glued, fixedLetters, distance, 1.25f)
                if (raw > 1.20f) continue
                candidate = fixed
            }
            if (candidate.last().lowercaseChar() != right.last()) continue
            if (AutocorrectPolicy.lettersOf(candidate).length < left.length) continue
            if (raw < bestRaw) {
                bestRaw = raw
                best = candidate
            }
        }
        return best?.let { applyCase(previous, it, false) }
    }

    /**
     * The space bar took the place of c, v, b, n or m right after a short real word:
     * "o er" → "over", "k ow" → "know". [previous] is a real word of up to three letters and
     * [fragment] (two to four letters) is not a word. The joined word must be a common
     * dictionary word, and only one of the five letters may make one.
     */
    fun spaceForLetter(
        previous: String,
        fragment: String,
        words: WordSource,
        distance: (Char, Char) -> Float = KeyGeometry::qwertyDistance,
    ): String? {
        val left = AutocorrectPolicy.lettersOf(previous)
        val right = AutocorrectPolicy.lettersOf(fragment)
        if (left.length !in 1..3 || right.length !in 2..4) return null
        if (left.length != previous.length || right.length != fragment.length) return null
        if (left == "a" || left == "i") return null
        if (AutocorrectPolicy.isLiteralToken(previous) || AutocorrectPolicy.isLiteralToken(fragment)) return null
        if (isExactVocabularyWord(fragment, words, distance)) return null
        var found: Pair<String, Int>? = null
        for (extra in charArrayOf('c', 'n', 'b', 'v', 'm')) {
            val entry = knownEntry(left + extra + right, words, distance) ?: continue
            if (entry.second < SPACE_FOR_LETTER_MIN_PROBABILITY) continue
            if (found != null) return null
            found = entry
        }
        return found?.let { applyCase(previous, it.first, false) }
    }

    /**
     * Missed spaces, including a space bar that landed on c, v, b, n, or m.
     * "iamgoing" → "I am going", "whatbtime" → "what time".
     * A token that is itself a dictionary word or name is not split.
     */
    fun missingSpace(
        typed: String,
        words: WordSource,
        distance: (Char, Char) -> Float = KeyGeometry::qwertyDistance,
    ): String? {
        val letters = AutocorrectPolicy.lettersOf(typed)
        if (letters.length !in 4..24) return null
        if (SlangWords.isSlang(typed) || EnglishVariants.isVariant(typed)) return null
        if (AutocorrectPolicy.isLiteralToken(typed)) return null
        if (isExactVocabularyWord(typed, words, distance)) return null
        if (EnglishVariants.isVariant(typed)) return null
        if (letters in DO_NOT_SPLIT) return null
        // "aaccessories" is a doubled first letter, not the word "a" plus a noun.
        if (letters.length >= 2 && letters[0] == letters[1]) {
            val shorter = letters.substring(1)
            val hit = words.exact(shorter)
            if (hit != null && hit.second >= 100) return null
        }
        exactThree(letters, words)?.let { return it }
        var best = bestSplit(letters, words)
        var fuzzyWon = false
        val fuzzyBoth = fuzzyBothSides(letters, words, distance)
        val exactPhrase = best != null && best.first.count { it == ' ' } >= 2
        if (!exactPhrase && fuzzyBoth != null && (best == null || fuzzyBoth.second > best.second)) {
            best = fuzzyBoth
            fuzzyWon = true
        }
        if (letters.length >= 6) {
            for (i in 1 until letters.lastIndex) {
                val ch = letters[i]
                if (ch != 'c' && ch != 'v' && ch != 'b' && ch != 'n' && ch != 'm') continue
                val cut = letters.removeRange(i, i + 1)
                if (cut in DO_NOT_SPLIT || isExactVocabularyWord(cut, words, distance)) continue
                val split = bestSplit(cut, words)
                if (split != null && (best == null || split.second > best.second)) {
                    best = split
                    fuzzyWon = false
                }
                val fuzzy = fuzzyPair(cut, words, distance)
                if (fuzzy != null && (best == null || fuzzy.second > best.second)) {
                    best = fuzzy
                    fuzzyWon = true
                }
            }
        }
        if (best != null && fuzzyWon && !fuzzySplitAllowed(typed, letters, best.first, words, distance)) return null
        // Every part of a split must look like a word: "thanks" came out "That ks" (Zen, Nov 28).
        if (best != null && best.first.split(' ').any { !hasVowel(it) }) return null
        return best?.first
    }

    private fun hasVowel(part: String): Boolean =
        part.any { it.lowercaseChar() in "aeiouy" } || part.equals("hmm", ignoreCase = true)

    /**
     * A split built from guessed halves is a last resort. Zen (Nov 27): a slipped "minutes" came
     * out "i'm he's", and "thanks" came out "That js". A guessed split never invents
     * contractions the user did not type, and loses to one common word that is a close match.
     */
    private fun fuzzySplitAllowed(
        typed: String, letters: String, split: String, words: WordSource, distance: (Char, Char) -> Float,
    ): Boolean {
        val typedApostrophe = typed.any { it == '\'' || it == '’' }
        if (!typedApostrophe && split.any { it == '\'' || it == '’' }) return false
        // "much" must not come out "um u": a guessed half is never slang or a lone letter.
        if (split.split(' ').any { part -> SlangWords.isSlang(part) || (part.length == 1 && part != "a" && part != "I") }) return false
        val single = correct(typed, words, distance) ?: return true
        if (single.any { it == ' ' }) return true
        val singleLetters = AutocorrectPolicy.lettersOf(single)
        val probability = words.exact(singleLetters)?.second ?: return true
        if (probability < 100) return true
        return alignmentCost(letters, singleLetters, distance, 2.6f) > 2.0f
    }

    /**
     * "iamgoing" is three common words even when the dictionary has no bigram row.
     * A two-word concatenation is left to [bestSplit], which still requires a bigram.
     */
    private fun exactThree(letters: String, words: WordSource): String? {
        if (letters.length !in 6..18) return null
        fun piece(slice: String): Pair<String, Int>? {
            if (slice == "i") return "I" to 210
            if (slice == "a") return "a" to 180
            if (slice.length < 2) return null
            val hit = words.exact(slice) ?: return null
            if (hit.second < 150) return null
            return hit
        }
        var best: Pair<String, Int>? = null
        for (i in 1 until letters.length - 2) {
            val left = piece(letters.substring(0, i)) ?: continue
            for (j in i + 1 until letters.length) {
                val mid = piece(letters.substring(i, j)) ?: continue
                val right = piece(letters.substring(j)) ?: continue
                val score = left.second + mid.second + right.second
                if (best == null || score > best.second) {
                    best = "${left.first} ${mid.first} ${right.first}" to score
                }
            }
        }
        return best?.first
    }

    /**
     * True when [typed] is at least 7 letters and an exact split into two or three
     * dictionary words outscores the single-word candidate. The caller then leaves
     * [typed] unchanged instead of committing that candidate.
     */
    @JvmStatic
    fun blockedByHigherSplit(typed: String, single: String, words: WordSource): Boolean {
        val letters = AutocorrectPolicy.lettersOf(typed)
        if (letters.length < 7 || single.any { it == ' ' }) return false
        val cover = unigramCoverScore(letters, words)
        val singleProb = words.exact(AutocorrectPolicy.lettersOf(single))?.second ?: 0
        return cover > singleProb
    }

    /** Highest sum of dictionary probabilities for an exact 2- or 3-word cover. Zero when there is none. */
    @JvmStatic
    fun unigramCoverScore(letters: String, words: WordSource): Int {
        if (letters.length !in 4..24) return 0
        fun piece(slice: String): Int {
            if (slice == "i" || slice == "a") return if (slice == "i") 210 else 180
            if (slice.length < 2) return -1
            val prob = words.exact(slice)?.second ?: -1
            // A rare fragment must not outscore a real correction such as "remember".
            if (prob < 100) return -1
            return prob
        }
        var best = 0
        for (i in 1 until letters.length) {
            val left = piece(letters.substring(0, i))
            if (left < 0) continue
            val right = piece(letters.substring(i))
            if (right >= 0) best = maxOf(best, left + right)
            for (j in i + 1 until letters.length) {
                val mid = piece(letters.substring(i, j))
                if (mid < 0) continue
                val tail = piece(letters.substring(j))
                if (tail >= 0) best = maxOf(best, left + mid + tail)
            }
        }
        return best
    }

    /** Names that must not be split into ordinary words. */
    private val DO_NOT_SPLIT = setOf(
        "webull", "robinhood", "coinbase", "venmo", "grab", "shopee", "revolut", "whatsapp",
    )

    /**
     * Two dictionary words, where one side may be a short slip ("mornonf" → "morning")
     * after a space-bar letter was removed. AOSP's dictionary walk does the same kind of
     * space omission; this commits it when that suggestion is not already the top one.
     */
    private fun fuzzyPair(
        letters: String,
        words: WordSource,
        distance: (Char, Char) -> Float,
    ): Pair<String, Int>? {
        if (letters.length < 6) return null
        var best: Pair<String, Int>? = null
        for (i in 3 until letters.length - 2) {
            val left = letters.substring(0, i)
            val right = letters.substring(i)
            val rightExact = words.exact(right) ?: continue
            if (rightExact.second < 80) continue
            val leftExact = words.exact(left)
            val leftText: String
            val leftProb: Int
            val raw: Float
            if (leftExact != null && leftExact.second >= 40) {
                leftText = leftExact.first
                leftProb = leftExact.second
                raw = 0f
            } else {
                val fixed = correct(left, words, distance, slips = false) ?: continue
                val fixedLetters = AutocorrectPolicy.lettersOf(fixed)
                raw = alignmentCost(left, fixedLetters, distance, 2.6f)
                if (raw > 2.4f || kotlin.math.abs(left.length - fixedLetters.length) > 1) continue
                leftProb = words.exact(fixedLetters)?.second ?: continue
                if (leftProb < 100) continue
                leftText = fixed
            }
            val score = leftProb + rightExact.second - (raw * 40f).toInt()
            if (best == null || score > best.second) best = (leftText + " " + rightExact.first) to score
        }
        return best
    }

    /**
     * Both sides of a missed space may themselves be short slips ("idnyi" → "if you"
     * after the space-bar n is set aside, or directly when each half corrects).
     */
    private fun fuzzyBothSides(
        letters: String,
        words: WordSource,
        distance: (Char, Char) -> Float,
    ): Pair<String, Int>? {
        var best = fuzzyBothOn(letters, words, distance)
        if (letters.length >= 5) {
            for (i in letters.indices) {
                val ch = letters[i]
                if (ch != 'c' && ch != 'v' && ch != 'b' && ch != 'n' && ch != 'm') continue
                val cut = letters.removeRange(i, i + 1)
                val split = fuzzyBothOn(cut, words, distance)
                if (split != null && (best == null || split.second > best.second)) best = split
            }
        }
        return best
    }

    private fun fuzzyBothOn(
        letters: String,
        words: WordSource,
        distance: (Char, Char) -> Float,
    ): Pair<String, Int>? {
        if (letters.length < 4) return null
        var best: Pair<String, Int>? = null
        for (i in 2 until letters.length - 1) {
            val left = letters.substring(0, i)
            val right = letters.substring(i)
            for (leftText in halfOptions(left, words, distance)) {
                for (rightText in halfOptions(right, words, distance)) {
                    val pair = words.pairScore(leftText, rightText)
                    if (pair <= 0) continue
                    val score = 200 + pair
                    if (best == null || score > best.second) best = "$leftText $rightText" to score
                }
            }
        }
        return best
    }

    /** The best reading of a half, plus a one-key neighbour when that neighbour is a real word. */
    private fun halfOptions(slice: String, words: WordSource, distance: (Char, Char) -> Float): List<String> {
        val out = LinkedHashSet<String>()
        resolvedHalf(slice, words, distance)?.let { out.add(it) }
        if (slice.length == 2) {
            val first = slice[0]
            val second = slice[1]
            for (ch in 'a'..'z') {
                if (ch == second || !oneKey(second, ch, distance)) continue
                val hit = words.exact("" + first + ch) ?: continue
                if (hit.second >= 80) out.add(hit.first)
            }
        }
        return out.toList()
    }

    private fun resolvedHalf(slice: String, words: WordSource, distance: (Char, Char) -> Float): String? {
        if (slice == "i") return "I"
        if (slice == "a") return "a"
        val exact = words.exact(slice)
        if (exact != null && exact.second >= 40 && AutocorrectPolicy.lettersOf(exact.first) == slice) return exact.first
        val fixed = correct(slice, words, distance, slips = false) ?: return null
        val letters = AutocorrectPolicy.lettersOf(fixed)
        if (kotlin.math.abs(slice.length - letters.length) > 1) return null
        val raw = alignmentCost(slice, letters, distance, 2.6f)
        if (raw > 2.4f) return null
        return fixed
    }

    private fun bestSplit(letters: String, words: WordSource): Pair<String, Int>? {
        val n = letters.length
        if (n < 4) return null
        val score = IntArray(n + 1) { Int.MIN_VALUE }
        val prev = IntArray(n + 1) { -1 }
        val count = IntArray(n + 1)
        val piece = arrayOfNulls<String>(n + 1)
        score[0] = 0
        for (i in 0 until n) {
            if (i != 0 && prev[i] < 0) continue
            val leftWord = if (i == 0) null else piece[i]
            val end = min(n, i + 12)
            for (j in i + 1..end) {
                val slice = letters.substring(i, j)
                if (slice.length == 1 && slice != "i" && slice != "a") continue
                val entry = when (slice) {
                    "i" -> "I" to 210
                    "a" -> "a" to 180
                    else -> words.exact(slice) ?: continue
                }
                // Each piece of a run-on has to be common. A rare fragment is not a word boundary.
                if (slice != "i" && slice != "a" && entry.second < 120) continue
                val wordsSoFar = if (i == 0) 1 else count[i] + 1
                if (wordsSoFar > 4) continue
                val bonus = if (leftWord == null) 0 else words.pairScore(leftWord, entry.first)
                val next = score[i] + entry.second + bonus
                if (next > score[j]) {
                    score[j] = next
                    prev[j] = i
                    count[j] = wordsSoFar
                    piece[j] = entry.first
                }
            }
        }
        if (prev[n] < 0 || count[n] < 2) return null
        if (score[n] / count[n] < 70) return null
        // A token shorter than six letters is one word. "wayan" must not become "way an".
        // Longer run-ons still need a dictionary bigram, enforced below.
        if (n < 6) return null
        val parts = ArrayList<String>(count[n])
        var k = n
        while (k > 0) {
            parts.add(piece[k]!!)
            k = prev[k]
        }
        parts.reverse()
        // A two-word run needs a recorded bigram. Three common words ("i am going")
        // are a missed space even when that bigram row is missing.
        val commonRun = count[n] >= 3 && parts.all { part ->
            val letters = AutocorrectPolicy.lettersOf(part)
            letters == "i" || letters == "a" || (words.exact(letters)?.second ?: 0) >= 150
        }
        if (!commonRun) {
            for (i in 0 until parts.size - 1) {
                if (words.pairScore(parts[i], parts[i + 1]) <= 0) return null
            }
        }
        return parts.joinToString(" ") to score[n]
    }

    /** "NASA" is intentional. AOSP does not rewrite an all-caps word. */
    private fun isAllCaps(typed: String): Boolean {
        val letters = typed.filter { it.isLetter() }
        return letters.length >= 2 && letters.all { it.isUpperCase() }
    }

    private fun isMixedCase(typed: String): Boolean {
        val letters = typed.filter { it.isLetter() }
        if (letters.length < 2 || letters.all { it.isUpperCase() }) return false
        return letters.drop(1).any { it.isUpperCase() }
    }

    private fun knownWord(typed: String, words: WordSource, distance: (Char, Char) -> Float): String? =
        knownEntry(typed, words, distance)?.first

    private fun knownEntry(typed: String, words: WordSource, distance: (Char, Char) -> Float): Pair<String, Int>? {
        val letters = AutocorrectPolicy.lettersOf(typed)
        if (letters.isEmpty()) return null
        val indexes = words.indexesNear(letters[0], distance)
        var best: Pair<String, Int>? = null
        for (index in indexes) {
            val word = words.word(index)
            val same = word.equals(letters, ignoreCase = true)
                    || (word.none { it == '\'' || it == '’' }
                    && AutocorrectPolicy.lettersOf(word) == letters
                    && word.length == letters.length)
            if (!same) continue
            val probability = words.probability(index)
            if (best == null || probability > best.second) best = word to probability
        }
        return best
    }

    private fun plainVocabularyHit(word: String, letters: String): Boolean {
        if (word.equals(letters, ignoreCase = true)) return true
        // "don't" is stored under "dont". That is a missing apostrophe, not a known spelling.
        return word.none { it == '\'' || it == '’' }
            && AutocorrectPolicy.lettersOf(word) == letters
            && word.length == letters.length
    }

    private fun isExactVocabularyWord(typed: String, words: WordSource, distance: (Char, Char) -> Float): Boolean {
        val letters = AutocorrectPolicy.lettersOf(typed)
        if (letters.isEmpty()) return false
        val hit = words.exact(letters)
        if (hit != null && plainVocabularyHit(hit.first, letters)) return true
        // "To'" can share the letters of "to". That hit is not the word, so keep looking.
        val indexes = words.indexesNear(letters[0], distance)
        for (index in indexes) {
            val word = words.word(index)
            if (plainVocabularyHit(word, letters)) return true
        }
        return false
    }

    private fun rank(raw: Float, probability: Int, sharedLetters: Int, lenDiff: Int): Float {
        // A very common word ("this") beats a rarer one-slip neighbour ("thus")
        // when the extra cost is only another adjacent key.
        val freq = (1f - probability.coerceIn(0, 255) / 255f) * 0.15f
        return raw - 0.22f * sharedLetters + freq + 0.45f * lenDiff
    }

    private fun overlap(a: String, b: String): Int {
        val counts = IntArray(26)
        for (ch in a) {
            if (ch in 'a'..'z') counts[ch - 'a']++
        }
        var n = 0
        for (ch in b) {
            if (ch in 'a'..'z' && counts[ch - 'a'] > 0) {
                counts[ch - 'a']--
                n++
            }
        }
        return n
    }

    fun applyCase(typed: String, corrected: String, sentenceStart: Boolean): String {
        val letters = typed.filter { it.isLetter() }
        if (letters.length > 1 && letters.all { it.isUpperCase() }) {
            return corrected.uppercase(Locale.ROOT)
        }
        val capitalize = sentenceStart || typed.firstOrNull()?.isUpperCase() == true
        if (!capitalize) return corrected
        return corrected.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
        }
    }

    /**
     * Weighted Damerau–Levenshtein.
     * Adjacent substitution is cheap. A far substitution costs more than inserting and deleting,
     * so a shifted typo ("xoredrt" / "correct") is not forced into a bad column-by-column match.
     * Returns a value greater than [limit] when every alignment exceeds it.
     */
    /**
     * The custom correction and the dictionary's own suggestions. The closer edit wins,
     * so a native "else" is not replaced by a farther custom "sense".
     */
    @JvmStatic
    fun prefer(typed: String, ours: String?, alternatives: List<String>): String? {
        fun cost(candidate: String): Float = alignmentCost(
            AutocorrectPolicy.lettersOf(typed),
            AutocorrectPolicy.lettersOf(candidate),
            KeyGeometry::qwertyDistance,
            20f,
        )
        var best = ours
        var bestCost = if (ours == null) INF else cost(ours)
        for (alternative in alternatives) {
            if (AutocorrectPolicy.lettersOf(alternative)
                    .equals(AutocorrectPolicy.lettersOf(typed), ignoreCase = true)) continue
            val next = cost(alternative)
            if (best == null || next + 0.05f < bestCost) {
                best = alternative
                bestCost = next
            }
        }
        return best
    }

    fun alignmentCost(
        typed: String,
        target: String,
        distance: (Char, Char) -> Float,
        limit: Float,
        touches: Array<FloatArray?>? = null,
        centreOf: ((Char) -> FloatArray?)? = null,
    ): Float {
        val n = typed.length
        val m = target.length
        if (n == 0 || m == 0) return INF
        // row i-2, row i-1, row i
        var before = FloatArray(m + 1) { INF }
        var prev = FloatArray(m + 1) { INF }
        var curr = FloatArray(m + 1) { INF }
        prev[0] = 0f
        for (j in 1..m) prev[j] = prev[j - 1] + indelCost(target[j - 1], null, distance)
        for (i in 1..n) {
            curr[0] = prev[0] + indelCost(typed[i - 1], null, distance)
            var rowBest = curr[0]
            for (j in 1..m) {
                val sub = if (typed[i - 1] == target[j - 1]) 0f
                    else substitutionCost(typed[i - 1], target[j - 1], distance, touches?.getOrNull(i - 1), centreOf)
                var best = min(prev[j - 1] + sub, prev[j] + indelCost(typed[i - 1], target[j - 1], distance))
                best = min(best, curr[j - 1] + indelCost(target[j - 1], typed[i - 1], distance))
                if (i > 1 && j > 1 && typed[i - 1] == target[j - 2] && typed[i - 2] == target[j - 1]) {
                    val swap = if (distance(typed[i - 1], typed[i - 2]) <= KeyGeometry.ADJACENT) 0.62f else 0.90f
                    best = min(best, before[j - 2] + swap)
                }
                curr[j] = best
                if (best < rowBest) rowBest = best
            }
            // A shifted typo is expensive in the middle and cheap at the end ("xoredrt" → "correct").
            // Abandoning the row as soon as it exceeds the limit drops those matches.
            val oldest = before
            before = prev
            prev = curr
            curr = oldest
        }
        return prev[m]
    }

    private fun substitutionCost(
        a: Char,
        b: Char,
        distance: (Char, Char) -> Float,
        touch: FloatArray?,
        centreOf: ((Char) -> FloatArray?)?,
    ): Float {
        // A press recorded closer to another key than to the key that was emitted
        // is charged by that distance, not by the two key centres.
        val d = if (touch != null && centreOf != null) {
            val target = centreOf(b)
            if (target == null) distance(a, b)
            else hypot(touch[0] - target[0], touch[1] - target[1])
        } else distance(a, b)
        // A same-row skip of one key ("i" for "p" in "tyies") is still a slip.
        // It costs more than a neighbour, and less than a far key.
        return when {
            d <= KeyGeometry.ADJACENT -> 0.42f + 0.28f * d
            // One skipped key on the same row ("i" tapped for "p"). A diagonal is still far.
            KeyGeometry.sameRow(a, b) && d <= 2.15f -> 1.20f
            else -> 2.55f
        }
    }

    private fun indelCost(ch: Char, neighbor: Char?, distance: (Char, Char) -> Float): Float {
        if (neighbor == null) return 0.95f
        return if (distance(ch, neighbor) <= KeyGeometry.ADJACENT) 0.78f else 1.15f
    }
}

