// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import helium314.keyboard.latin.autocorrect.AutocorrectPolicy
import helium314.keyboard.latin.autocorrect.KeyGeometry
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosTouchPolicyTest {
    @Test fun validWordIsNeverReplacedExceptCapitalization() {
        assertTrue(AutocorrectPolicy.suppressCorrection("thinking", "drinking", typedIsKnown = true, forced = false))
        assertTrue(AutocorrectPolicy.suppressCorrection("thinking", "thing", typedIsKnown = true, forced = true))
        assertTrue(AutocorrectPolicy.suppressCorrection("Thinking", "thing", typedIsKnown = true, forced = true))
        assertTrue(AutocorrectPolicy.suppressCorrection("thinking", "THINKING", typedIsKnown = true, forced = false))
        assertFalse(AutocorrectPolicy.suppressCorrection("thinking", "Thinking", typedIsKnown = true, forced = false))
        assertFalse(AutocorrectPolicy.suppressCorrection("i", "I", typedIsKnown = true, forced = false))
    }

    @Test fun unsureOrDistantCandidateIsNotCommitted() {
        assertFalse(AutocorrectPolicy.clearlyBetter("tgus", "this", candidateScore = 100, runnerUpScore = 120))
        assertTrue(AutocorrectPolicy.clearlyBetter("tgus", "this", candidateScore = 200, runnerUpScore = 100))
        assertFalse(AutocorrectPolicy.substitutionsAreAdjacent("thinking", "drinking"))
        assertFalse(AutocorrectPolicy.clearlyBetter("hello", "zzzzqqqq", candidateScore = 500, runnerUpScore = 0))
    }

    @Test fun noiseInsideTheKeyDoesNotMoveThinkingTowardDrinking() {
        val letters = "thinking"
        val drinking = "drinking"
        var moved = 0
        repeat(200) { trial ->
            val stream = TapNoise.Stream(TapNoise.trialSeed(42L, letters, trial))
            val typed = StringBuilder()
            for (ch in letters) {
                val centre = KeyGeometry.centre(ch)!!
                val off = stream.offset(1000)
                val x = centre[0] * 1000f + off[0]
                val y = centre[1] * 1000f + off[1]
                val primary = NextKeyBias.Spot(ch, centre[0] * 1000f, centre[1] * 1000f)
                val neighbors = ('a'..'z').map { letter ->
                    val c = KeyGeometry.centre(letter)!!
                    NextKeyBias.Spot(letter, c[0] * 1000f, c[1] * 1000f)
                }
                val likely = setOf('d', 'r', 'i', 'n', 'k', 'g')
                val chosen = NextKeyBias.preferIndex(x, y, primary, 1000f, neighbors, likely)
                typed.append(if (chosen < 0) ch else neighbors[chosen].letter)
            }
            if (typed.toString() == drinking) moved++
            assertEquals(letters, typed.toString(), "trial $trial")
        }
        assertEquals(0, moved)
    }

    @Test fun aTouchInTheGapCanReachTheLikelyNeighbour() {
        val primary = NextKeyBias.Spot('g', 0f, 0f)
        val neighbor = NextKeyBias.Spot('h', 1000f, 0f)
        val touchX = 620f
        val chosen = NextKeyBias.preferIndex(touchX, 0f, primary, 1000f, listOf(neighbor), setOf('h'))
        assertEquals(0, chosen)
        assertTrue(hypot(touchX, 0f) > 1000f * NextKeyBias.LOCK_FRACTION)
    }

    @Test fun likelyKeyIsNotStolenFromItsOwnCentre() {
        val primary = NextKeyBias.Spot('h', 1000f, 0f)
        val other = NextKeyBias.Spot('g', 0f, 0f)
        val chosen = NextKeyBias.preferIndex(1000f, 0f, primary, 1000f, listOf(other), setOf('h'))
        assertEquals(-1, chosen)
    }

    @Test fun nextLetterComesFromWordsThatContinueThePrefix() {
        NextKeyBias.update("thin", listOf("thinking", "thing", "this", "drink"))
        assertEquals(setOf('k', 'g'), NextKeyBias.likelyLetters())
        NextKeyBias.update("", listOf("the", "and"))
        assertEquals(setOf('t', 'a'), NextKeyBias.likelyLetters())
    }

    @Test fun tapNoiseStaysInsideThirtyFivePercent() {
        val stream = TapNoise.Stream(TapNoise.trialSeed(42L, "thinking", 0))
        val off = stream.offset(100)
        val reach = hypot(off[0].toFloat(), off[1].toFloat())
        assertTrue(reach <= 35f + 1f)
        val again = TapNoise.Stream(TapNoise.trialSeed(42L, "thinking", 0)).offset(100)
        assertEquals(off[0], again[0])
        assertEquals(off[1], again[1])
    }
}
