// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * The 20,000 most common English words. A transposition must not rewrite one
 * of these, even when the main dictionary does not list that spelling.
 */
object FrequentWords {
    private val words: Set<String> by lazy { load() }

    @JvmStatic
    fun contains(word: String): Boolean {
        val letters = AutocorrectPolicy.lettersOf(word)
        return letters.isNotEmpty() && letters in words
    }

    private fun load(): Set<String> {
        val stream = FrequentWords::class.java.classLoader?.getResourceAsStream("top20k.txt")
            ?: return emptySet()
        return stream.bufferedReader().useLines { lines ->
            lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toHashSet()
        }
    }
}
