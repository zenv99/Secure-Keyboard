// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * Real-word confusions. These used to live in the non-word fixer, so they never
 * ran while typing a dictionary word. The commit path asks the dictionary for the
 * previous word's bigram and swaps only when that bigram is clearly stronger.
 * A missing bigram keeps the typed word. "ill" stays "ill" unless the bigram
 * strongly prefers "I'll".
 */
object ContextCorrection {
    private val alternative = hashMapOf(
        "their" to "there",
        "there" to "their",
        "its" to "it's",
        "it's" to "its",
        "form" to "from",
        "from" to "form",
        "ill" to "I'll",
    )

    fun interface NgramScore {
        fun score(previous: String, word: String): Int
    }

    /** The other spelling, when [ngram] says it continues [previous] much better. */
    @JvmStatic
    fun prefer(typed: String, previous: String?, ngram: NgramScore): String? {
        val key = surface(typed)
        val other = alternative[key] ?: return null
        // "from" is far too common to be swapped for "form" on a word pair alone.
        if (key == "from") return null
        val prev = previous?.let { surface(it) }.orEmpty()
        if (prev.isEmpty() && key != "ill") return null
        val typedScore = ngram.score(prev, key)
        val otherScore = ngram.score(prev, surface(other))
        if (otherScore >= 80 && otherScore >= typedScore + 40 && otherScore >= typedScore * 2) {
            return other
        }
        return null
    }

    /**
     * A real word that does not fit after [previous], when a word one slip away fits very well.
     * Zen (Nov 27): "the was" for "the way", "are yo" for "are you", "food o the" for "food on
     * the", "just live" for "just love". A slip is one neighbouring key, one missed or extra
     * letter, or two letters swapped. The dictionary's bigram for the previous word decides,
     * and only a clear winner replaces the word; with no strong bigram the word stays.
     */
    @JvmStatic
    fun repairRealWord(word: String, previous: String?, ngram: NgramScore, frequency: ((String) -> Int)? = null): String? {
        val key = surface(word)
        if (key.length !in 1..9 || key.any { it !in 'a'..'z' }) return null
        val prev = previous?.let { surface(it) }.orEmpty()
        if (prev.isEmpty() || prev.any { it !in 'a'..'z' && it != '\'' }) return null
        val kept = ngram.score(prev, key)
        if (kept >= STRONG) return null // the word already fits
        var best: String? = null
        var bestScore = 0
        var bestFar = false
        for ((candidate, far) in slips(key)) {
            val score = ngram.score(prev, candidate)
            if (score > bestScore || (score == bestScore && bestFar && !far)) {
                bestScore = score
                best = candidate
                bestFar = far
            }
        }
        if (best == null) return null
        // Slang is usually meant ("my boo" stays). A clipped "you" is repaired, and so is slang
        // a neighbouring key away from a very common pair with nothing for the slang ("the wat").
        if (SlangWords.isSlang(key) && best != "you" && (bestFar || kept > 0 || bestScore < 150)) return null
        // With the dictionary's word frequencies at hand, a far-key swap ("york" for "work") is not made.
        if (bestFar && frequency != null) return null
        // A slip to a far key ("was" for "way") needs a much clearer winner than a neighbour.
        val need = if (bestFar) STRONG_FAR else STRONG
        val margin = if (bestFar) 80 else 50
        val factor = if (bestFar) 4 else 3
        if (bestScore < need || bestScore < kept + margin || bestScore < kept * factor) return null
        if (!rareEnough(key, best, frequency) && !contextDecides(key, best, kept, bestScore, bestFar)) return null
        return best
    }

    /**
     * A common real word that has no pair at all with the word before it ("will seen") is
     * replaced when one neighbouring-key slip gives a very common pair ("will see").
     */
    private fun contextDecides(word: String, other: String, kept: Int, score: Int, far: Boolean): Boolean {
        if (far || word.length < 3 || other.length < 2) return false
        if (SlangWords.isSlang(word) || Abbreviations.isAbbreviation(word)) return false
        return kept < 20 && score >= CONTEXT_DECIDES && score >= kept + 130
    }

    private const val CONTEXT_DECIDES = 160

    /**
     * A real word is replaced only when it is rare and the other word is clearly commoner
     * ("yo" -> "you", "lynch" -> "lunch"). Offline, on 20,000 correct word pairs this changed
     * 8 words; with no such guard it changed 448. [frequency] is null only in unit tests.
     */
    private fun rareEnough(word: String, other: String, frequency: ((String) -> Int)?): Boolean {
        if (frequency == null) return true
        // A word the dictionary does not list ("i", "usa", a name) is unknown, not rare. It stays.
        if (word.length < 2) return false
        if (Abbreviations.isAbbreviation(word)) return false
        val listed = frequency(word)
        // Unlisted two-letter fragments ("yi", "yo") are typos. Longer unlisted words are names.
        if (listed < 0 && word.length != 2) return false
        val typed = listed.coerceAtLeast(0)
        val better = frequency(surface(other)).coerceAtLeast(0)
        return typed <= RARE_MAX && better >= typed + RARE_GAIN
    }

    private const val RARE_MAX = 90
    private const val RARE_GAIN = 70

    /**
     * Two-slip misses: "do you want to meet" came out "i'd yi what to net" (Zen, Nov 27). The
     * suggestion engine already lists the words that are spatially close to what was typed;
     * this picks one of them when the previous word makes it a very common pair and the word
     * about to be committed is not. [candidates] come from the suggestion strip, best first.
     */
    @JvmStatic
    fun rerankBySentence(commit: String, previous: String?, candidates: List<String>, ngram: NgramScore,
            frequency: ((String) -> Int)? = null): String? {
        val key = surface(commit)
        if (key.isEmpty() || key.length > 14) return null
        val prev = previous?.let { surface(it) }.orEmpty()
        if (prev.isEmpty() || prev.any { it !in 'a'..'z' && it != '\'' }) return null
        val kept = ngram.score(prev, key)
        if (kept >= STRONG) return null
        var best: String? = null
        var bestScore = 0
        for ((rank, raw) in candidates.withIndex()) {
            if (rank >= 5) break
            val candidate = surface(raw)
            if (candidate.isEmpty() || candidate == key || candidate.any { it == ' ' }) continue
            // Two far-key slips ("gobi" -> "good") is a guess, not a typo. It could also be "going"
            // with the space hit instead of the n, which the join step fixes afterwards.
            if (ProximityAutocorrect.channelCost(key, candidate) > RERANK_MAX_COST) continue
            if (!firstLetterClose(key, candidate)) continue
            val score = ngram.score(prev, candidate)
            if (score > bestScore) {
                bestScore = score
                best = raw
            }
        }
        if (best == null || bestScore < STRONG_RERANK) return null
        if (bestScore < kept + 60 || bestScore < kept * 3) return null
        if (!rareEnough(key, best, frequency)) return null
        return best
    }

    private const val STRONG_RERANK = 100

    /** A thumb lands on the same key or one beside it. "york" is not a slip of "work". */
    private fun firstLetterClose(typed: String, candidate: String): Boolean {
        val a = typed.firstOrNull() ?: return true
        val b = candidate.firstOrNull() ?: return true
        return a == b || KeyGeometry.qwertyDistance(a, b) <= KeyGeometry.ADJACENT
    }
    private const val RERANK_MAX_COST = 1.8

    /**
     * Look back, the way iPhone does: once the next word is typed, a word that fits neither
     * neighbour is replaced by one that fits both. "as toy doing" -> "as you doing",
     * "you optic up" -> "you pick up" (Zen, Nov 27). [candidates] are the suggestions that were
     * shown for [word] when it was typed. Only a one-slip neighbour or one of those suggestions
     * can replace it, and only when both pairs around it are clearly better.
     */
    @JvmStatic
    fun lookBack(before: String?, word: String, next: String, candidates: List<String>, ngram: NgramScore,
            frequency: ((String) -> Int)? = null): String? {
        val key = surface(word)
        val after = surface(next)
        if (key.isEmpty() || key.length > 12 || key.any { it !in 'a'..'z' && it != '\'' }) return null
        if (after.isEmpty() || after.any { it !in 'a'..'z' && it != '\'' }) return null
        val left = before?.let { surface(it) }.orEmpty().takeIf { s -> s.all { it in 'a'..'z' || it == '\'' } }.orEmpty()
        if (ngram.score(key, after) >= STRONG) return null // it fits the next word
        fun around(candidate: String) = (if (left.isEmpty()) 0 else ngram.score(left, candidate)) + ngram.score(candidate, after)
        val kept = around(key)
        val options = LinkedHashSet<String>()
        if (key.none { it == '\'' }) for ((candidate, far) in slips(key)) if (!far) options.add(candidate)
        for ((rank, raw) in candidates.withIndex()) {
            if (rank >= 5) break
            val c = surface(raw)
            if (c.isNotEmpty() && c != key && c.none { it == ' ' } && firstLetterClose(key, c)) options.add(c)
        }
        var best: String? = null
        var bestScore = 0
        for (candidate in options) {
            val score = around(candidate)
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }
        if (best == null) return null
        if (SlangWords.isSlang(key) && best != "you") return null
        // A rare word that fits neither side is replaced by a common one that fits at least one
        // side well ("will it cone soon" -> "come"); a common word needs both sides to fit.
        val rare = frequency != null && rareEnough(key, best, frequency)
        if (rare) {
            if (bestScore < LOOK_BACK_RARE || bestScore < kept + 80) return null
            return best
        }
        if (ngram.score(best, after) < STRONG || bestScore < LOOK_BACK_PAIR) return null
        if (bestScore < kept + 100 || bestScore < kept * 2) return null
        if (!rareEnough(key, best, frequency)) return null
        return best
    }

    private const val LOOK_BACK_PAIR = 160
    private const val LOOK_BACK_RARE = 110

    /** A bigram this strong is a common pair ("are you", "the way"). */
    private const val STRONG = 80
    private const val STRONG_FAR = 120

    /** Every word one slip from [word], with true when the slip is a far key. */
    private fun slips(word: String): Map<String, Boolean> {
        val out = LinkedHashMap<String, Boolean>()
        fun put(candidate: String, far: Boolean) {
            if (candidate == word) return
            val had = out[candidate]
            if (had == null || (had && !far)) out[candidate] = far
        }
        val letters = 'a'..'z'
        for (i in word.indices) {
            for (c in letters) {
                if (c == word[i]) continue
                val far = KeyGeometry.qwertyDistance(word[i], c) > KeyGeometry.ADJACENT
                put(word.substring(0, i) + c + word.substring(i + 1), far)
            }
            if (word.length > 1) put(word.removeRange(i, i + 1), false)
            if (i + 1 < word.length && word[i] != word[i + 1]) {
                put(word.substring(0, i) + word[i + 1] + word[i] + word.substring(i + 2), false)
            }
        }
        for (i in 0..word.length) for (c in letters) put(word.substring(0, i) + c + word.substring(i), false)
        return out
    }

    /** True when [commit] is the confusion twin of [typed]. Used to undo an ungrounded swap. */
    @JvmStatic
    fun isUngroundedSwap(typed: String, commit: String): Boolean {
        val other = alternative[surface(typed)] ?: return false
        return surface(commit) == surface(other)
    }

    private fun surface(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word) {
            if (ch.isLetter()) sb.append(ch.lowercaseChar())
            else if (ch == '\'' || ch == '’') sb.append('\'')
        }
        return sb.toString()
    }
}
