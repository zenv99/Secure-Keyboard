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
    @JvmField var abbrevCommonKeep: Boolean = true
    /** Literal tokens (numbers, codes, handles) are kept. */
    @JvmField var literalTokens: Boolean = true
    /** Brands, user dictionary, typing history and restored words are kept. */
    @JvmField var mustKeep: Boolean = true
    /** Words the user typed often count as real words. */
    @JvmField var learnedWords: Boolean = true
    /** A real dictionary word is never replaced (suggestion gate and commit check). */
    @JvmField var realWordKeep: Boolean = true
    /** On-device proximity guess for any non-word, replacing the stock guess. */
    @JvmField var proximityFallback: Boolean = true
    /** On-device proximity guess only for a non-word that stock left unchanged. */
    @JvmField var proximityFallbackUnchanged: Boolean = true
    /** Unknown names stay as typed: no split under six letters, and no added last letter or one key making a different proper noun. */
    @JvmField var nameKeep: Boolean = true
    /** After another word, a real word is not swapped for its look-alike (ill/I'll, their/there) unless that word supports it. */
    @JvmField var swapKeep: Boolean = true
    /** A word the user restored with backspace after a correction stays as typed from then on. */
    @JvmField var undoKeep: Boolean = true
    /** Nothing after "://" and no address, email, path, @handle, #tag or identifier is corrected. */
    @JvmField var contextGuard: Boolean = true
    /** An unknown word of five or more letters is not replaced by a guess several far keys away ("lolpm" → "loop"). */
    @JvmField var farKeep: Boolean = true
    /** A missed space around a function word ("isnew" -> "is new"), with name and real-word gates (SplitRescue). */
    @JvmField var splitRescue: Boolean = true
    /** C1 (1.0.17): mid-word, the space bar's top edge under a likely next letter is that letter, and the reverse. Off since 1.0.19. */
    @JvmField var spaceEdge: Boolean = false
    /** C2 (1.0.17): "o er" -> "over", the space bar taken for c/v/b/n/m after a short word. Off since 1.0.19. */
    @JvmField var spaceForLetter: Boolean = false
    /** C3 (1.0.17): neighbour-slip rules ("ocet" -> "over" over "oct", one slip past the budget) and the on-device strip guess. Off since 1.0.19. */
    @JvmField var slipRules: Boolean = false
    /** First-letter and far-key checks that undo a stock correction. */
    @JvmField var proximityBlocks: Boolean = true
    /** Joins a word split by a space-bar slip. */
    @JvmField var spaceSlip: Boolean = true
    /** their/there style bigram swaps, and undoing ungrounded swaps. */
    @JvmField var contextPrefer: Boolean = true
    /** Replaces a real word that does not fit the previous word. */
    @JvmField var contextRepair: Boolean = true
    /** Re-checks the previous word after the next one. */
    @JvmField var lookBack: Boolean = true
    /** Remembers a correction after one accept. */
    @JvmField var correctionChoices: Boolean = true
    /** Keeps punctuation tight against a corrected word. */
    @JvmField var spacing: Boolean = true
    /** Often-typed words move up in the strip. */
    @JvmField var promotions: Boolean = true
    /** Corrected words follow the typed capitalization. */
    @JvmField var caps: Boolean = true
    /** The user's own word pairs and kept corrections add to the context score. */
    @JvmField var personalModel: Boolean = true

    @JvmStatic fun hitTesting(): Boolean = hitTesting

    @JvmStatic fun on(flag: Boolean): Boolean = autocorrect || flag

    /** Every autocorrect add-on off. */
    @JvmStatic
    fun autocorrectOff() {
        autocorrect = false
        slangKeep = false; variantKeep = false; abbrevCommonKeep = false; literalTokens = false
        mustKeep = false; learnedWords = false; realWordKeep = false; proximityFallback = false
        proximityFallbackUnchanged = false; proximityBlocks = false; spaceSlip = false
        nameKeep = false; swapKeep = false; undoKeep = false; contextGuard = false; farKeep = false
        contextPrefer = false; contextRepair = false; lookBack = false; correctionChoices = false
        spaceEdge = false; spaceForLetter = false; slipRules = false
        spacing = false; promotions = false; caps = false; splitRescue = false
        personalModel = false
    }

    /** The shipped set: the full 1.0.13 autocorrect plus the later keep rules; spaceEdge, spaceForLetter and slipRules stay off. */
    @JvmStatic
    fun setDefaults() {
        hitTesting = true
        autocorrectOff()
        slangKeep = true; variantKeep = true; proximityFallbackUnchanged = true
        nameKeep = true; swapKeep = true; undoKeep = true; contextGuard = true; farKeep = true
        splitRescue = true
        // The 1.0.13 autocorrect: every add-on that was always on then, except the three 1.0.17 ones.
        abbrevCommonKeep = true; literalTokens = true; mustKeep = true; learnedWords = true
        realWordKeep = true; proximityFallback = true; proximityBlocks = true; spaceSlip = true
        contextPrefer = true; contextRepair = true; lookBack = true; correctionChoices = true
        spacing = true; promotions = true; caps = true
        personalModel = true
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
