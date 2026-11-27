// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.app.Application
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.voice.unlock.DictationAccess.State
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The stored trial and unlock, on Robolectric preferences. */
@RunWith(StallGuardRunner::class)
class DictationAccessStoreTest {
    private val day = 24L * 60 * 60 * 1000
    private val start = 1_800_000_000_000L

    @Test fun pressesAreCountedThenBlockedThenUnlockedByAPurchase() {
        @Suppress("DEPRECATION")
        val app = RuntimeEnvironment.getApplication() as Application
        assertTrue(DictationAccess.isFirstUse(app))
        repeat(20) { assertTrue(DictationAccess.tryStartDictation(app, start + it)) }
        assertFalse(DictationAccess.isFirstUse(app))
        assertFalse(DictationAccess.tryStartDictation(app, start + 100))
        assertEquals(State.TrialOver, DictationAccess.current(app, start + 100))
        DictationAccess.setPending(app, true)
        assertTrue(DictationAccess.isPending(app))
        assertFalse(DictationAccess.tryStartDictation(app, start + 200)) // pending is not paid
        DictationAccess.markUnlocked(app)
        assertFalse(DictationAccess.isPending(app))
        assertTrue(DictationAccess.tryStartDictation(app, start + 300))
        assertEquals(State.Unlocked, DictationAccess.current(app, start + 400 * day))
    }

}
