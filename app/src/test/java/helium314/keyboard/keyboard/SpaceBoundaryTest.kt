// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpaceBoundaryTest {
    @Test fun aLowTapAfterACompleteWordIsASpace() {
        // "brown" then a thumb low on c: no likely word continues with c.
        assertTrue(SpaceBoundary.letterBecomesSpace('c', 0.85f, 5, true, setOf('s', 'i', 'e')))
    }

    @Test fun aLowTapThatContinuesALikelyWordStaysALetter() {
        // "the" then n: "then" is likely.
        assertFalse(SpaceBoundary.letterBecomesSpace('n', 0.9f, 3, true, setOf('n', 'y', 'm', 'r')))
    }

    @Test fun aTapAwayFromTheEdgeIsNeverMoved() {
        assertFalse(SpaceBoundary.letterBecomesSpace('c', 0.6f, 5, true, emptySet()))
        assertFalse(SpaceBoundary.spaceBecomesLetter('n', 0.4f, 3, false, setOf('n')))
    }

    @Test fun midWordALowTapIsStillTheLetter() {
        assertFalse(SpaceBoundary.letterBecomesSpace('n', 0.95f, 3, false, emptySet()))
    }

    @Test fun midWordTheTopEdgeOfTheSpaceBarIsTheLikelyLetterAbove() {
        // "tonig" + h is not over the space bar, but "lo" + v at the top edge is "lov".
        assertTrue(SpaceBoundary.spaceBecomesLetter('v', 0.1f, 2, false, setOf('v', 'o', 'n')))
        assertFalse(SpaceBoundary.spaceBecomesLetter('v', 0.1f, 2, false, setOf('o', 'n')))
    }

    @Test fun afterACompleteWordTheSpaceBarStaysASpace() {
        assertFalse(SpaceBoundary.spaceBecomesLetter('n', 0.05f, 2, true, setOf('n')))
    }
}
