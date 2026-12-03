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

    /** The unit-test build sells the unlock like the release APK, so these phones have paid. */
    @org.junit.Before fun unlockThisPhone() {
        helium314.keyboard.voice.unlock.DictationAccess.prefs(app).edit().putBoolean("unlocked", true).commit()
    }

    @After fun cleanUp() {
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

    @Test fun whenLockedAPressOpensTheUnlockScreenAndRecordsNothing() {
        connectFakeService()
        helium314.keyboard.voice.unlock.DictationAccess.prefs(app).edit().clear().commit()
        var finished: Boolean? = null
        val controller = PushToTalkController(app, {}, { finished = it })
        assertEquals(false, controller.onPress())
        shadowOf(Looper.getMainLooper()).idle()
        controller.onRelease()
        assertEquals(0, starts.size, "no recording session while locked")
        assertEquals(false, finished, "the mic key is released")
        val shown = shadowOf(app).nextStartedActivity
        assertEquals(helium314.keyboard.voice.unlock.UnlockActivity::class.java.name, shown?.component?.className)
    }
}
