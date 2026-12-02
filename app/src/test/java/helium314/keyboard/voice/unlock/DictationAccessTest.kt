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
 * The unlock covers dictation in downloaded languages only. The keys below were made by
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

    @Test fun englishStaysFreeWithNoTrialAndNoCount() {
        repeat(100) { assertTrue(DictationAccess.mayDictate(context, "en", payments = true)) }
        assertFalse(DictationAccess.isUnlocked(context))
        assertTrue(DictationAccess.prefs(context).all.isEmpty(), "nothing is counted for English")
    }

    @Test fun otherLanguagesAreLockedWithoutAKey() {
        assertFalse(DictationAccess.mayDictate(context, "id", payments = true))
        assertFalse(DictationAccess.mayDictate(context, "auto", payments = true))
        // and a locked language quietly dictates English instead of asking while typing
        assertEquals("en", DictationLanguage.resolve("id", "en", packInstalled = true, mayUsePremium = false))
        assertEquals("en", DictationLanguage.resolve(DictationLanguage.KEYBOARD, "in", packInstalled = true, mayUsePremium = false))
    }

    @Test fun aValidKeyUnlocksOtherLanguages() {
        assertTrue(DictationAccess.unlock(context, "  $goodKey\n", testPublicKey))
        assertTrue(DictationAccess.isUnlocked(context))
        assertTrue(DictationAccess.mayDictate(context, "id", payments = true))
        assertEquals("id", DictationLanguage.resolve(DictationLanguage.KEYBOARD, "in", packInstalled = true, mayUsePremium = true))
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
        assertFalse(DictationAccess.mayDictate(context, "es", payments = true))
    }

    @Test fun withoutAWayToPayNothingIsLocked() {
        assertFalse(DictationAccess.paymentsOn(null, "https://buy.stripe.com/x"))
        assertFalse(DictationAccess.paymentsOn(testPublicKey, ""))
        assertTrue(DictationAccess.paymentsOn(testPublicKey, "https://buy.stripe.com/x"))
        assertTrue(DictationAccess.mayDictate(context, "id", payments = false))
    }
}
