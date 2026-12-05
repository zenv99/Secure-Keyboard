// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.os.Messenger
import androidx.test.core.app.ApplicationProvider
import app.securekeyboard.asr.AsrService
import app.securekeyboard.asr.VoicePacks
import helium314.keyboard.StallGuardRunner
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals

/** The dictation language reaches the voice service with MSG_START, so whisper gets it instead of a fixed "en". */
@RunWith(StallGuardRunner::class)
class DictationLanguagePassedTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val starts = mutableListOf<String?>()

    private fun connectFakeService() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val handler = Handler(Looper.getMainLooper()) { m ->
            if (m.what == AsrService.MSG_START) starts += m.data?.getString(AsrService.KEY_LANGUAGE)
            true
        }
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, AsrService::class.java), Messenger(handler).binder
        )
    }

    /** Looks like an installed pack to the keyboard (size and fingerprint marker); never decoded here. */
    private fun fakeInstalledPack() {
        val pack = VoicePacks.MULTILINGUAL
        val dir = VoicePacks.dir(app).apply { mkdirs() }
        RandomAccessFile(VoicePacks.modelFile(dir, pack), "rw").use { it.setLength(pack.bytes) }
        java.io.File(dir, pack.id + ".sha256").writeText(pack.sha256)
    }

    private fun holdOnce(): String? {
        val controller = PushToTalkController(app, {})
        controller.onPress()
        shadowOf(Looper.getMainLooper()).idle()
        controller.onRelease()
        shadowOf(Looper.getMainLooper()).idle()
        return starts.last()
    }

    @After fun cleanUp() {
        helium314.keyboard.voice.unlock.DictationAccess.paymentsOverrideForTests = null
        VoicePacks.dir(app).deleteRecursively()
        helium314.keyboard.voice.unlock.DictationAccess.prefs(app).edit().clear().commit()
        DictationLanguage.setChoice(app, DictationLanguage.DEFAULT)
    }

    @Test fun englishByDefault() {
        connectFakeService()
        assertEquals("en", holdOnce())
        assertEquals("en", DictationLanguage.lastSessionLanguage)
    }

    @Test fun aChosenLanguageWithItsPackIsPassedOn() {
        connectFakeService()
        fakeInstalledPack()
        // a build that sells the unlock: this phone has it
        helium314.keyboard.voice.unlock.DictationAccess.prefs(app).edit().putBoolean("unlocked", true).commit()
        DictationLanguage.setChoice(app, "id")
        assertEquals("id", holdOnce())
        DictationLanguage.setChoice(app, "auto")
        assertEquals("auto", holdOnce())
    }

    @Test fun withoutThePackDictationStaysEnglish() {
        connectFakeService()
        DictationLanguage.setChoice(app, "id")
        assertEquals("en", holdOnce())
    }

    private val day = helium314.keyboard.voice.unlock.DictationAccess.DAY_MS

    @Test fun afterTheTrialAPressOpensTheUnlockScreenAndRecordsNothing() {
        // The trial only exists in a build that sells the unlock. Payments are off in the shipped builds, so this
        // test turns them on itself and checks the paid-build behaviour instead of skipping.
        helium314.keyboard.voice.unlock.DictationAccess.paymentsOverrideForTests = true
        connectFakeService()
        val access = helium314.keyboard.voice.unlock.DictationAccess
        access.prefs(app).edit().putLong("trial_start", System.currentTimeMillis() - 8 * day).commit()
        var finished: Boolean? = null
        val controller = PushToTalkController(app, {}, { finished = it })
        assertEquals(false, controller.onPress())
        shadowOf(Looper.getMainLooper()).idle()
        controller.onRelease()
        assertEquals(0, starts.size, "no recording session after the trial")
        assertEquals(false, finished, "the mic key is released")
        val shown = shadowOf(app).nextStartedActivity
        assertEquals(helium314.keyboard.voice.unlock.UnlockActivity::class.java.name, shown?.component?.className)
    }

    @Test fun anUnlockedPhoneStillDictatesAfterTheTrial() {
        connectFakeService()
        val access = helium314.keyboard.voice.unlock.DictationAccess
        access.prefs(app).edit().putLong("trial_start", System.currentTimeMillis() - 90 * day).putBoolean("unlocked", true).commit()
        assertEquals("en", holdOnce())
    }

    @Test fun theFirstHoldStartsTheTrialClock() {
        // The trial only exists in a build that sells the unlock. Payments are off in the shipped builds, so this
        // test turns them on itself and checks the paid-build behaviour instead of skipping.
        helium314.keyboard.voice.unlock.DictationAccess.paymentsOverrideForTests = true
        connectFakeService()
        val access = helium314.keyboard.voice.unlock.DictationAccess
        assertEquals(false, access.trial(app).started)
        holdOnce()
        assertEquals(true, access.trial(app).started)
    }
}
