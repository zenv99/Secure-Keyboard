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
