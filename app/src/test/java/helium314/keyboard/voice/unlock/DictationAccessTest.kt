// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import helium314.keyboard.voice.unlock.DictationAccess.State
import helium314.keyboard.voice.unlock.PurchaseRules.Outcome
import helium314.keyboard.voice.unlock.PurchaseRules.PlayState
import helium314.keyboard.voice.unlock.PurchaseRules.PurchaseInfo
import kotlin.test.Test
import kotlin.test.assertEquals

/** Pure rules: plain JUnit, no Robolectric app start. */
class DictationAccessTest {
    private val day = 24L * 60 * 60 * 1000
    private val start = 1_800_000_000_000L

    @Test fun freshInstallIsInTrial() {
        assertEquals(State.Trial(20, 7), DictationAccess.state(false, 0, 0L, start))
    }

    @Test fun twentyDictationsEndTheTrial() {
        assertEquals(State.Trial(1, 7), DictationAccess.state(false, 19, start, start + 1000))
        assertEquals(State.TrialOver, DictationAccess.state(false, 20, start, start + 1000))
    }

    @Test fun sevenDaysEndTheTrialEvenWithUsesLeft() {
        assertEquals(State.Trial(19, 1), DictationAccess.state(false, 1, start, start + 7 * day - 1))
        assertEquals(State.TrialOver, DictationAccess.state(false, 1, start, start + 7 * day))
    }

    @Test fun clockSetBackDoesNotResetUses() {
        assertEquals(State.TrialOver, DictationAccess.state(false, 20, start, start - 30 * day))
        assertEquals(State.Trial(5, 7), DictationAccess.state(false, 15, start, start - 30 * day))
    }

    @Test fun unlockedNeverEnds() {
        assertEquals(State.Unlocked, DictationAccess.state(true, 500, start, start + 400 * day))
    }

    private fun purchase(state: PlayState, acknowledged: Boolean = false, token: String = "t1",
                         products: List<String> = listOf(DictationAccess.PRODUCT_ID)) =
        PurchaseInfo(products, state, acknowledged, token)

    @Test fun purchasedAndNotAcknowledgedIsOwnedAndAcknowledged() {
        assertEquals(Outcome.Owned(listOf("t1")), PurchaseRules.decide(listOf(purchase(PlayState.PURCHASED))))
    }

    @Test fun restoredAcknowledgedPurchaseNeedsNoSecondAcknowledge() {
        assertEquals(Outcome.Owned(emptyList()), PurchaseRules.decide(listOf(purchase(PlayState.PURCHASED, acknowledged = true))))
    }

    @Test fun pendingIsNotAnUnlock() {
        assertEquals(Outcome.Pending, PurchaseRules.decide(listOf(purchase(PlayState.PENDING))))
    }

    @Test fun purchasedWinsOverAnOlderPending() {
        val list = listOf(purchase(PlayState.PENDING, token = "p"), purchase(PlayState.PURCHASED, token = "b"))
        assertEquals(Outcome.Owned(listOf("b")), PurchaseRules.decide(list))
    }

    @Test fun otherProductsAndUnknownStatesUnlockNothing() {
        assertEquals(Outcome.None, PurchaseRules.decide(emptyList()))
        assertEquals(Outcome.None, PurchaseRules.decide(listOf(purchase(PlayState.PURCHASED, products = listOf("something_else")))))
        assertEquals(Outcome.None, PurchaseRules.decide(listOf(purchase(PlayState.OTHER))))
    }
}
