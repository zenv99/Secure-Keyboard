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
    fun repairRealWord(word: String, previous: String?, ngram: NgramScore): String? {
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
        // Slang is meant ("my boo" stays). Only a clipped "you" ("are yo", "see ya") is repaired.
        if (SlangWords.isSlang(key) && best != "you") return null
        // A slip to a far key ("was" for "way") needs a much clearer winner than a neighbour.
        val need = if (bestFar) STRONG_FAR else STRONG
        val margin = if (bestFar) 80 else 50
        val factor = if (bestFar) 4 else 3
        if (bestScore < need || bestScore < kept + margin || bestScore < kept * factor) return null
        return best
    }

    /** A bigram this strong is a common pair ("are you", "the way"). */
    private const val STRONG = 100
    private const val STRONG_FAR = 140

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
