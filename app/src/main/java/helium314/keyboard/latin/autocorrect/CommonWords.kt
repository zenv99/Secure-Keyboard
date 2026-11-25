// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * The clean list of common English words. These stay as typed.
 * The larger frequency file also contains typo-like tokens, so it is not used here.
 */
object CommonWords {
    private val words: Set<String> by lazy { load() }

    @JvmStatic
    fun contains(word: String): Boolean {
        val letters = AutocorrectPolicy.lettersOf(word)
        return letters.isNotEmpty() && letters in words
    }

    private fun load(): Set<String> {
        val stream = CommonWords::class.java.classLoader?.getResourceAsStream("common1000.txt")
            ?: return emptySet()
        return stream.bufferedReader().useLines { lines ->
            lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toHashSet()
        }
    }
}
