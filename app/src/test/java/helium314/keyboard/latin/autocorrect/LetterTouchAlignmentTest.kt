// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import helium314.keyboard.latin.glide.GlideTyping
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LetterTouchAlignmentTest {
    @Test fun apostropheDoesNotShiftTheFollowingTouches() {
        // Pointers are i, apostrophe, t, s. The aligner must see i, t, s.
        val typed = "i'ts"
        val xs = intArrayOf(10, 99, 30, 40)
        val ys = intArrayOf(1, 9, 3, 4)
        val touches = GlideTyping.letterTouches(typed, xs, ys, 10f)
        assertNotNull(touches)
        assertEquals(listOf(1f, 3f, 4f), touches.map { it!![0] })
    }

    @Test fun aTallerRowKeepsTheLockedNeighborCost() {
        // One row step on the locked keyboard and on the taller drawn keyboard.
        val locked = KeyGeometry.inLockedUnits(135.3f, 135.3f, KeyGeometry.LOCKED_ROW_PITCH)
        val taller = KeyGeometry.inLockedUnits(162.2f, 162.2f, KeyGeometry.LOCKED_ROW_PITCH)
        assertTrue(abs(locked - taller) < 0.001f)
        assertTrue(abs(locked - KeyGeometry.LOCKED_ROW_PITCH) < 0.001f)
    }
}
