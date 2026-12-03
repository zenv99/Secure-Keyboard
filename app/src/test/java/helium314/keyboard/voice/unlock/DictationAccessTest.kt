// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.voice.DictationLanguage
import org.junit.runner.RunWith
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Typing is free; dictation is free for 7 days or 20 dictations, then needs the unlock. The keys below were made by
 * securekeyboard-project/tools/unlock_keys.py with a throwaway test seed (bytes 0..31), not a
 * real signing key.
 */
@RunWith(StallGuardRunner::class)
class DictationAccessTest {
    private val testPublicKey = UnlockKey.decode("A6EHv_POEL4dcN0Y50vAmWfk1jCbpQ1fHdyGZBJVMbg")!!
    private val goodKey = "SK1-U0tEMTpvcmRlci0x.nHkc9CWn5P4pIjBZwyB41u0tbI-Q59ruTtkHkx6y0VyhaZOZIYlc7OfXZBSBtDKwgHxwQ7raQMMybhX--m90Cg"
    private lateinit var context: Context

    @BeforeTest fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DictationAccess.prefs(context).edit().clear().commit()
    }

    @Test fun rfc8032FirstTestVectorVerifies() {
        val hex = { s: String -> ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
        val pub = hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        val sig = hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")
        assertTrue(Ed25519.verify(pub, ByteArray(0), sig))
        assertFalse(Ed25519.verify(pub, byteArrayOf(1), sig))
    }

    private val day = DictationAccess.DAY_MS
    private val t0 = 1_800_000_000_000L

    @Test fun trialHasNotStartedUntilTheFirstDictation() {
        val trial = DictationAccess.trial(context, t0)
        assertFalse(trial.started)
        assertTrue(trial.active)
        assertEquals(20, trial.dictationsLeft)
        assertTrue(DictationAccess.mayDictate(context, payments = true, now = t0))
        assertTrue(DictationAccess.prefs(context).all.isEmpty(), "checking does not start the clock")
    }

    @Test fun anUpdatingUserGetsAFreshFullTrial() {
        // Nothing stored from an older build (no trial data, no key): a full trial, not locked.
        assertTrue(DictationAccess.mayDictate(context, payments = true, now = t0 + 400 * day))
        DictationAccess.startTrialIfNeeded(context, payments = true, now = t0 + 400 * day)
        val trial = DictationAccess.trial(context, t0 + 400 * day)
        assertEquals(20, trial.dictationsLeft)
        assertEquals(7, trial.daysLeft)
    }

    @Test fun trialEndsAfterTwentyDictations() {
        repeat(19) { DictationAccess.recordDictation(context, payments = true, now = t0 + it * 1000L) }
        assertTrue(DictationAccess.mayDictate(context, payments = true, now = t0 + day))
        assertEquals(1, DictationAccess.trial(context, t0 + day).dictationsLeft)
        DictationAccess.recordDictation(context, payments = true, now = t0 + day)
        assertEquals(0, DictationAccess.trial(context, t0 + day).dictationsLeft)
        assertFalse(DictationAccess.mayDictate(context, payments = true, now = t0 + day))
        assertFalse(DictationAccess.mayDictate(context, payments = true, now = t0 + 2 * day))
    }

    @Test fun trialEndsAfterSevenDays() {
        DictationAccess.startTrialIfNeeded(context, payments = true, now = t0)
        DictationAccess.recordDictation(context, payments = true, now = t0 + 1000)
        assertTrue(DictationAccess.mayDictate(context, payments = true, now = t0 + 7 * day - 1))
        assertEquals(1, DictationAccess.trial(context, t0 + 7 * day - 1).daysLeft)
        assertFalse(DictationAccess.mayDictate(context, payments = true, now = t0 + 7 * day))
        assertFalse(DictationAccess.mayDictate(context, payments = true, now = t0 + 30 * day))
    }

    @Test fun aClockSetBackNeverExtendsTheTrial() {
        DictationAccess.startTrialIfNeeded(context, payments = true, now = t0)
        assertEquals(7 * day, DictationAccess.trial(context, t0 - 100 * day).msLeft)
        assertFalse(DictationAccess.mayDictate(context, payments = true, now = t0 + 8 * day))
    }

    @Test fun englishIsGatedAfterTheTrialToo() {
        DictationAccess.startTrialIfNeeded(context, payments = true, now = t0)
        assertFalse(DictationAccess.mayDictate(context, payments = true, now = t0 + 8 * day))
        // typing is never touched by this, and a missing voice pack still falls back to English
        assertEquals("en", DictationLanguage.resolve("id", "en", packInstalled = false, mayUsePremium = true))
        assertEquals("id", DictationLanguage.resolve(DictationLanguage.KEYBOARD, "in", packInstalled = true, mayUsePremium = true))
    }

    @Test fun aValidKeyUnlocksEverythingForGood() {
        DictationAccess.startTrialIfNeeded(context, payments = true, now = t0)
        assertFalse(DictationAccess.mayDictate(context, payments = true, now = t0 + 30 * day))
        assertTrue(DictationAccess.unlock(context, "  $goodKey\n", testPublicKey))
        assertTrue(DictationAccess.isUnlocked(context))
        assertTrue(DictationAccess.mayDictate(context, payments = true, now = t0 + 30 * day))
        assertTrue(DictationAccess.mayDictate(context, payments = true, now = t0 + 3000 * day))
        val before = DictationAccess.prefs(context).all.toMap()
        DictationAccess.recordDictation(context, payments = true, now = t0 + 31 * day)
        assertEquals(before, DictationAccess.prefs(context).all.toMap(), "nothing is counted once unlocked")
    }

    @Test fun anEarlierBuildsStoredUnlockStaysUnlocked() {
        DictationAccess.prefs(context).edit().putBoolean("unlocked", true).commit()
        assertTrue(DictationAccess.mayDictate(context, payments = true, now = t0 + 900 * day))
    }

    @Test fun whenNothingIsSoldNothingIsCountedOrLocked() {
        repeat(50) { DictationAccess.recordDictation(context, payments = false, now = t0) }
        DictationAccess.startTrialIfNeeded(context, payments = false, now = t0)
        assertTrue(DictationAccess.mayDictate(context, payments = false, now = t0 + 900 * day))
        assertTrue(DictationAccess.prefs(context).all.isEmpty())
    }

    @Test fun pureRulesMatch() {
        val over = DictationAccess.trial(t0, 20, t0)
        assertFalse(over.active)
        assertTrue(DictationAccess.mayDictate(paymentsOn = true, unlocked = true, trial = over))
        assertFalse(DictationAccess.mayDictate(paymentsOn = true, unlocked = false, trial = over))
        assertTrue(DictationAccess.mayDictate(paymentsOn = false, unlocked = false, trial = over))
    }

    @Test fun aServerIssuedOrderKeyUnlocks() {
        // Same "SKD1:SKS-" + 20 hex payload the checkout server issues per paid order.
        val serverKey = "SK1-U0tEMTpTS1MtMDEyMzQ1Njc4OUFCQ0RFRjAxMjM.QS2KYSlud_8x3sl_QR1tO9T2uuLE76uoPz4rHt70oLaKqgvUv-xyNiksHC2tZmhzzQoT3MtsMckFnc3OSpWSBw"
        assertTrue(UnlockKey.isValid(testPublicKey, serverKey))
        assertFalse(UnlockKey.isValid(UnlockKey.decode("AicZk3h3Zux43cYzNFFJ_Fe8-97kGf6VrPajrPFo1p0"), serverKey))
    }

    @Test fun aBadKeyIsRejected() {
        val tampered = goodKey.dropLast(2) + (if (goodKey.endsWith("Cg")) "Cw" else "Cg")
        assertFalse(DictationAccess.unlock(context, tampered, testPublicKey))
        assertFalse(DictationAccess.unlock(context, "SK1-hello.world", testPublicKey))
        assertFalse(DictationAccess.unlock(context, "", testPublicKey))
        assertFalse(DictationAccess.unlock(context, goodKey, null))
        assertFalse(DictationAccess.unlock(context, goodKey, ByteArray(32)))
        assertFalse(DictationAccess.isUnlocked(context))
        DictationAccess.startTrialIfNeeded(context, payments = true, now = t0)
        assertFalse(DictationAccess.mayDictate(context, payments = true, now = t0 + 8 * day))
    }

    @Test fun withoutAWayToPayNothingIsLocked() {
        assertFalse(DictationAccess.paymentsOn(null, "https://buy.stripe.com/x"))
        assertFalse(DictationAccess.paymentsOn(testPublicKey, ""))
        assertTrue(DictationAccess.paymentsOn(testPublicKey, "https://buy.stripe.com/x"))
        assertTrue(DictationAccess.mayDictate(context, payments = false, now = t0 + 900 * day))
    }
}
