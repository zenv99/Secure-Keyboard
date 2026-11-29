// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.keyboard.TouchAdapter
import helium314.keyboard.latin.LearnedDataFiles
import org.junit.runner.RunWith
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The $2.99 dictation unlock. The keys below were made by
 * securekeyboard-project/tools/unlock_keys.py with a throwaway test seed (bytes 0..31), not the
 * real signing key, which is never in the repository.
 */
@RunWith(StallGuardRunner::class)
class DictationAccessTest {
    private val testPublicKey = UnlockKey.decode("A6EHv_POEL4dcN0Y50vAmWfk1jCbpQ1fHdyGZBJVMbg")!!
    private val goodKey = "SK1-U0tEMTpvcmRlci0x.nHkc9CWn5P4pIjBZwyB41u0tbI-Q59ruTtkHkx6y0VyhaZOZIYlc7OfXZBSBtDKwgHxwQ7raQMMybhX--m90Cg"
    private val day = 24L * 60 * 60 * 1000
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

    @Test fun trialEndsAfter20UsesOr7DaysWhicheverIsFirst() {
        val start = 1_000_000_000_000L
        assertEquals(DictationAccess.State.Trial(20, 7), DictationAccess.state(true, false, 0, 0L, start))
        assertEquals(DictationAccess.State.Trial(1, 7), DictationAccess.state(true, false, 19, start, start + 1000))
        assertEquals(DictationAccess.State.TrialOver, DictationAccess.state(true, false, 20, start, start + 1000))
        assertEquals(DictationAccess.State.Trial(15, 1), DictationAccess.state(true, false, 5, start, start + 6 * day))
        assertEquals(DictationAccess.State.TrialOver, DictationAccess.state(true, false, 5, start, start + 7 * day))
        // A clock set back does not give more days, and uses still count.
        assertEquals(DictationAccess.State.Trial(10, 7), DictationAccess.state(true, false, 10, start, start - 30 * day))
        assertEquals(DictationAccess.State.Unlocked, DictationAccess.state(true, true, 99, start, start + 99 * day))
        assertEquals(DictationAccess.State.Free, DictationAccess.state(false, false, 99, start, start + 99 * day))
    }

    @Test fun withoutABuiltInKeyDictationStaysFreeAndIsNotCounted() {
        // Payments off (no public key or no checkout link in this build): free and never counted.
        // Checked with payments=false explicitly so a release build that sets skStripeLink runs the same test.
        assertFalse(DictationAccess.paymentsOn(null, ""))
        repeat(30) {
            assertTrue(DictationAccess.mayStartDictation(context, payments = false))
            DictationAccess.noteDictationUsed(context, payments = false)
        }
        assertEquals(0, DictationAccess.prefs(context).getInt("uses", 0))
    }

    @Test fun onlyRealDictationsCountAndTheTwentiethEndsTheTrial() {
        val t0 = 1_000_000_000_000L
        // Pressing the big key (an accidental tap included) counts nothing.
        repeat(50) { assertTrue(DictationAccess.mayStartDictation(context, t0, payments = true)) }
        assertEquals(0, DictationAccess.prefs(context).getInt("uses", 0))
        repeat(19) { DictationAccess.noteDictationUsed(context, t0 + it, payments = true) }
        assertEquals(DictationAccess.State.Trial(1, 7), DictationAccess.current(context, t0 + 100, payments = true))
        assertTrue(DictationAccess.mayStartDictation(context, t0 + 100, payments = true))
        DictationAccess.noteDictationUsed(context, t0 + 200, payments = true)
        assertFalse(DictationAccess.mayStartDictation(context, t0 + 300, payments = true))
        // The trial clock started at the first real dictation.
        assertEquals(t0, DictationAccess.prefs(context).getLong("started", 0L))
        // A valid key opens it again, for good.
        assertTrue(DictationAccess.unlock(context, goodKey, testPublicKey))
        assertTrue(DictationAccess.mayStartDictation(context, t0 + 400, payments = true))
    }

    @Test fun validKeyUnlocks() {
        assertTrue(UnlockKey.isValid(testPublicKey, goodKey))
        assertTrue(UnlockKey.isValid(testPublicKey, "  " + goodKey.substring(0, 30) + "\n" + goodKey.substring(30) + " "))
        assertTrue(DictationAccess.unlock(context, goodKey, testPublicKey))
        assertTrue(DictationAccess.prefs(context).getBoolean("unlocked", false))
    }

    @Test fun invalidKeysDoNotUnlock() {
        for (bad in listOf("", "hello", "SK1-", "SK1-abc", "SK1-abc.def", goodKey.replace("SK1-", "SK2-"),
                goodKey.substringBefore('.'), "SK1-" + "A".repeat(500))) {
            assertFalse(UnlockKey.isValid(testPublicKey, bad), bad)
        }
        assertFalse(DictationAccess.unlock(context, "SK1-abc.def", testPublicKey))
        assertFalse(DictationAccess.prefs(context).getBoolean("unlocked", false))
        assertFalse(UnlockKey.isValid(null, goodKey))
    }

    @Test fun tamperedKeysDoNotUnlock() {
        val dot = goodKey.indexOf('.')
        val i = dot + 10
        val flippedSignature = goodKey.substring(0, i) + (if (goodKey[i] == 'B') 'C' else 'B') + goodKey.substring(i + 1)
        val otherPayload = "SK1-U0tEMTpvcmRlci0y" + goodKey.substring(dot) // "SKD1:order-2", same signature
        val otherSigner = testPublicKey.copyOf().also { it[5] = (it[5] + 1).toByte() }
        assertFalse(UnlockKey.isValid(testPublicKey, flippedSignature))
        assertFalse(UnlockKey.isValid(testPublicKey, otherPayload))
        assertFalse(UnlockKey.isValid(otherSigner, goodKey))
    }

    @Test fun unlockSurvivesWipingLearnedData() {
        assertTrue(DictationAccess.unlock(context, goodKey, testPublicKey))
        LearnedDataFiles.deleteUserHistoryFiles(context.filesDir)
        TouchAdapter.wipe(context)
        assertTrue(DictationAccess.prefs(context).getBoolean("unlocked", false))
    }

    @Test fun paymentsNeedBothAPublicKeyAndACheckoutLink() {
        // Without a way to pay, nobody is ever locked out of dictation.
        assertFalse(DictationAccess.paymentsOn(null, "https://buy.stripe.com/x"))
        assertFalse(DictationAccess.paymentsOn(testPublicKey, ""))
        assertFalse(DictationAccess.paymentsOn(testPublicKey, "http://buy.stripe.com/x"))
        assertFalse(DictationAccess.paymentsOn(ByteArray(31), "https://buy.stripe.com/x"))
        assertTrue(DictationAccess.paymentsOn(testPublicKey, "https://buy.stripe.com/x"))
    }
}
