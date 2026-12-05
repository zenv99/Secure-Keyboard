// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.RadioButton
import android.widget.TextView
import app.securekeyboard.asr.VoicePacks
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.latin.R
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(StallGuardRunner::class)
class VoiceLanguagesActivityTest {
    private val controller = Robolectric.buildActivity(VoiceLanguagesActivity::class.java).setup()
    private val activity = controller.get()

    @After fun cleanUp() {
        VoicePacks.dir(activity).deleteRecursively()
        DictationLanguage.setChoice(activity, DictationLanguage.DEFAULT)
    }

    private fun views(root: View = activity.window.decorView): List<View> =
        if (root is ViewGroup) listOf(root) + (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else listOf(root)

    private fun texts() = views().filterIsInstance<TextView>().map { it.text.toString() }

    private fun button(label: Int): Button =
        assertNotNull(views().filterIsInstance<Button>().firstOrNull { it.text == activity.getString(label) }, "no button ${activity.getString(label)} in ${texts()}")

    @Test fun pickingALanguageWithoutItsPackOpensTheBrowserExplainer() {
        val indonesian = views().filterIsInstance<RadioButton>().first { it.text.contains("Indonesia") }
        indonesian.performClick()
        assertEquals("id", DictationLanguage.choice(activity))
        assertTrue(activity.getString(R.string.voice_pack_explainer) in texts())

        button(R.string.voice_pack_option_browser).performClick()
        val browser = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, browser.action)
        assertEquals(VoicePacks.MULTILINGUAL.url, browser.dataString)

        button(R.string.voice_pack_downloaded).performClick()
        val picker = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.action)
    }

    @Test fun englishNeedsNoPack() {
        views().filterIsInstance<RadioButton>().first { it.text == activity.getString(R.string.voice_language_english) }.performClick()
        assertTrue(activity.getString(R.string.voice_pack_explainer) !in texts())
        assertEquals(null, shadowOf(activity).nextStartedActivity)
    }

    @Test fun aWrongFileGetsAPlainMessageAndNothingIsInstalled() {
        button(R.string.voice_pack_add).performClick()
        button(R.string.voice_pack_downloaded).performClick()
        val picker = shadowOf(activity).nextStartedActivity
        val fake = File(activity.cacheDir, "multilingual-base.skvoice").apply { writeBytes(ByteArray(4096) { 7 }) }
        shadowOf(activity).receiveResult(picker, Activity.RESULT_OK, Intent().setData(Uri.fromFile(fake)))
        val deadline = System.currentTimeMillis() + 10_000
        while (activity.getString(R.string.voice_pack_rejected) !in texts() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(activity.getString(R.string.voice_pack_rejected) in texts(), texts().toString())
        assertTrue(VoicePacks.installed(activity).isEmpty())
    }
}
