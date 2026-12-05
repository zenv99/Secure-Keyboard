// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The shipped autocorrect set is the full 1.0.13 one. A change here changes what users get. */
class TypingAddonsShippedSetTest {
    @AfterTest fun restore() = TypingAddons.setDefaults()

    private fun shipped() = mapOf(
        "hitTesting" to TypingAddons.hitTesting,
        "slangKeep" to TypingAddons.slangKeep, "variantKeep" to TypingAddons.variantKeep,
        "abbrevCommonKeep" to TypingAddons.abbrevCommonKeep, "literalTokens" to TypingAddons.literalTokens,
        "mustKeep" to TypingAddons.mustKeep, "learnedWords" to TypingAddons.learnedWords,
        "realWordKeep" to TypingAddons.realWordKeep, "proximityFallback" to TypingAddons.proximityFallback,
        "proximityFallbackUnchanged" to TypingAddons.proximityFallbackUnchanged,
        "nameKeep" to TypingAddons.nameKeep, "swapKeep" to TypingAddons.swapKeep,
        "undoKeep" to TypingAddons.undoKeep, "contextGuard" to TypingAddons.contextGuard,
        "farKeep" to TypingAddons.farKeep, "splitRescue" to TypingAddons.splitRescue,
        "proximityBlocks" to TypingAddons.proximityBlocks, "spaceSlip" to TypingAddons.spaceSlip,
        "contextPrefer" to TypingAddons.contextPrefer, "contextRepair" to TypingAddons.contextRepair,
        "lookBack" to TypingAddons.lookBack, "correctionChoices" to TypingAddons.correctionChoices,
        "spacing" to TypingAddons.spacing, "promotions" to TypingAddons.promotions, "caps" to TypingAddons.caps,
        "personalModel" to TypingAddons.personalModel,
    )

    @Test fun runtimeDefaultsAreTheShippedSet() {
        val before = shipped()
        TypingAddons.setDefaults()
        assertEquals(before, shipped())
        assertTrue(shipped().values.all { it })
    }

    @Test fun theThreeTroublesomeAddOnsStayOff() {
        TypingAddons.setDefaults()
        assertFalse(TypingAddons.spaceEdge)
        assertFalse(TypingAddons.spaceForLetter)
        assertFalse(TypingAddons.slipRules)
        assertFalse(TypingAddons.autocorrect)
    }
}
