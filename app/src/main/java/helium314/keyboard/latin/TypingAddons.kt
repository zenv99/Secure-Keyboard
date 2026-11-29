// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

/**
 * Fork-only typing and autocorrect add-ons on top of stock HeliBoard.
 * User text replacements and backspace-undo of a correction stay on regardless of these flags.
 */
object TypingAddons {
    /** Tap learner, next-key bias, space-bar/period split, and the all-key hit test. */
    @JvmField var hitTesting: Boolean = true

    /** Every autocorrect add-on below at once. Tests only. */
    @JvmField var autocorrect: Boolean = false

    /** Slang ("lowkey", "yall", "aint") is kept as typed. */
    @JvmField var slangKeep: Boolean = true
    /** British spellings ("centre", "colour") are kept as typed. */
    @JvmField var variantKeep: Boolean = true
    /** Abbreviations and common words are kept, and are not swapped by a transposition. */
    @JvmField var abbrevCommonKeep: Boolean = false
    /** Literal tokens (numbers, codes, handles) are kept. */
    @JvmField var literalTokens: Boolean = false
    /** Brands, user dictionary, typing history and restored words are kept. */
    @JvmField var mustKeep: Boolean = false
    /** Words the user typed often count as real words. */
    @JvmField var learnedWords: Boolean = false
    /** A real dictionary word is never replaced (suggestion gate and commit check). */
    @JvmField var realWordKeep: Boolean = false
    /** On-device proximity guess for any non-word, replacing the stock guess. */
    @JvmField var proximityFallback: Boolean = false
    /** On-device proximity guess only for a non-word that stock left unchanged. */
    @JvmField var proximityFallbackUnchanged: Boolean = true
    /** First-letter and far-key checks that undo a stock correction. */
    @JvmField var proximityBlocks: Boolean = false
    /** Joins a word split by a space-bar slip. */
    @JvmField var spaceSlip: Boolean = false
    /** their/there style bigram swaps, and undoing ungrounded swaps. */
    @JvmField var contextPrefer: Boolean = false
    /** Replaces a real word that does not fit the previous word. */
    @JvmField var contextRepair: Boolean = false
    /** Re-checks the previous word after the next one. */
    @JvmField var lookBack: Boolean = false
    /** Remembers a correction after one accept. */
    @JvmField var correctionChoices: Boolean = false
    /** Keeps punctuation tight against a corrected word. */
    @JvmField var spacing: Boolean = false
    /** Often-typed words move up in the strip. */
    @JvmField var promotions: Boolean = false
    /** Corrected words follow the typed capitalization. */
    @JvmField var caps: Boolean = false

    @JvmStatic fun hitTesting(): Boolean = hitTesting

    @JvmStatic fun on(flag: Boolean): Boolean = autocorrect || flag

    /** Every autocorrect add-on off. */
    @JvmStatic
    fun autocorrectOff() {
        autocorrect = false
        slangKeep = false; variantKeep = false; abbrevCommonKeep = false; literalTokens = false
        mustKeep = false; learnedWords = false; realWordKeep = false; proximityFallback = false
        proximityFallbackUnchanged = false; proximityBlocks = false; spaceSlip = false
        contextPrefer = false; contextRepair = false; lookBack = false; correctionChoices = false
        spacing = false; promotions = false; caps = false
    }

    /** The shipped set: hit testing, slang and British spellings kept, and a guess for a non-word stock left unchanged. */
    @JvmStatic
    fun setDefaults() {
        hitTesting = true
        autocorrectOff()
        slangKeep = true; variantKeep = true; proximityFallbackUnchanged = true
    }

    /** Turns every fork typing add-on off (stock HeliBoard). */
    @JvmStatic
    fun setStock() {
        hitTesting = false
        autocorrectOff()
    }

    /** Turns every fork typing add-on on. */
    @JvmStatic
    fun setAll() {
        hitTesting = true
        autocorrect = true
    }
}
