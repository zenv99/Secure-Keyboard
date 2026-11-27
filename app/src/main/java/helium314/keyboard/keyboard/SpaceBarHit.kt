// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

/**
 * The period key is the small key on the space bar's right, as on iOS.
 * A tap on the half nearest the space bar is a space. The other half stays a period,
 * so a deliberate period still lands, and a long-press there can still offer a colon.
 */
object SpaceBarHit {
    @JvmStatic
    fun prefersSpace(touchX: Int, periodLeft: Int, periodRight: Int): Boolean {
        if (periodRight <= periodLeft) return false
        if (touchX < periodLeft || touchX >= periodRight) return false
        val mid = periodLeft + (periodRight - periodLeft) / 2
        return touchX < mid
    }

    /** Share of a key height, above the space bar's top, that still counts as space. */
    const val LETTER_EDGE_SHARE = 0.22f

    /**
     * A tap on the low edge of a letter right above the space bar (c, v, b, n, m) is a space.
     * Only letters whose face ends at or just above the space bar, and only over its width.
     */
    @JvmStatic
    fun claimsLetterEdge(touchX: Int, touchY: Int, spaceLeft: Int, spaceRight: Int, spaceTop: Int,
                         letterBottom: Int, keyHeight: Int): Boolean {
        if (keyHeight <= 0 || touchX < spaceLeft || touchX >= spaceRight) return false
        if (letterBottom < spaceTop - keyHeight / 2) return false // not the row right above
        val band = (keyHeight * LETTER_EDGE_SHARE).toInt()
        return touchY >= spaceTop - band
    }
}
