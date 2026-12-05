// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

/**
 * What the space bar paints. A custom setting is kept. Otherwise the bar shows the
 * iOS word "space". The subtype or language name is never used: on the narrower bar
 * that name was scaled until it painted as one gray glyph.
 */
object SpaceBarLabel {
    const val WORD = "space"

    /** How long the space bar shows the new language after a switch. */
    const val LANGUAGE_FLASH_MS = 1500L

    @JvmStatic
    fun visibleText(custom: String?): String {
        if (!custom.isNullOrEmpty()) return custom
        return WORD
    }

    /** The first non-empty text that [fits], or null when none does. */
    @JvmStatic
    fun pick(candidates: List<String?>, fits: (String) -> Boolean): String? =
        candidates.firstOrNull { !it.isNullOrEmpty() && fits(it) }
}
