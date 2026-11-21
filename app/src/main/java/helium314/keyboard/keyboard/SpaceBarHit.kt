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
}
