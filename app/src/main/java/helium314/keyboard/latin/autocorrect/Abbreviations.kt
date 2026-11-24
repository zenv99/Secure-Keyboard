// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * Short forms people type on purpose. An adjacent transposition must not
 * rewrite one of these into a different dictionary word.
 */
object Abbreviations {
    private val words = setOf(
        "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
        "mon", "tue", "tues", "wed", "thu", "thur", "thurs", "fri", "sat", "sun",
        "mr", "mrs", "ms", "dr", "st", "ave", "blvd", "rd",
    )

    @JvmStatic
    fun isAbbreviation(word: String): Boolean {
        val letters = AutocorrectPolicy.lettersOf(word)
        return letters in words
    }
}
