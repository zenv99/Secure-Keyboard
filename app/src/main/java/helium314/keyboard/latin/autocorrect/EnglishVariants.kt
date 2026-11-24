// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * Spellings from the other English dictionary we ship beside en-US.
 * A word that is valid in any of those dictionaries is left as typed.
 */
object EnglishVariants {
    private val words = setOf(
        "centre", "centres", "colour", "colours", "coloured", "favour", "favourable",
        "honour", "labour", "neighbour", "metre", "metres", "litre", "litres", "theatre",
        "realise", "realised", "realises", "defence", "offence", "grey", "cheque",
        "tyre", "tyres", "kerb", "programme", "analogue", "catalogue", "dialogue",
        "mould", "jewellery", "travelled", "travelling", "labelled", "cancelled",
        "ageing", "aluminium",
    )

    @JvmStatic
    fun isVariant(word: String): Boolean {
        val letters = AutocorrectPolicy.lettersOf(word)
        return letters.isNotEmpty() && letters in words
    }
}
