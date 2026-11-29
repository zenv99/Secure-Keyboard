// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

/**
 * Fork-only typing and autocorrect add-ons.
 * User text replacements and backspace-undo of a correction stay on regardless of these flags.
 */
object TypingAddons {
    /** Tap learner, next-key bias, space-bar/period split, and the all-key hit test.
     *  Replay: ties stock when cold and beats it after warm-up, with fewer lost space taps. */
    @JvmField
    var hitTesting: Boolean = true

    /** Sentence-aware rerank, proximity fallback, look-back, and related scoring gates.
     *  Off by default: the replay scored below stock HeliBoard and blocked some good corrections. */
    @JvmField
    var autocorrect: Boolean = false

    @JvmStatic
    fun hitTesting(): Boolean = hitTesting

    @JvmStatic
    fun autocorrect(): Boolean = autocorrect

    /** Turns every fork typing add-on off (stock HeliBoard). */
    @JvmStatic
    fun setStock() {
        hitTesting = false
        autocorrect = false
    }

    /** Turns every fork typing add-on on. */
    @JvmStatic
    fun setAll() {
        hitTesting = true
        autocorrect = true
    }
}
