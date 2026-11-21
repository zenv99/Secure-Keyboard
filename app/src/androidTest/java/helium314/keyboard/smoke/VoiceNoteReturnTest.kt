// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.content.ComponentName
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import helium314.keyboard.latin.LatinIME
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WhatsApp's own voice-note button, stood in for: record, hide the keyboard, clear focus,
 * then focus the same field and restart input without asking the keyboard to show.
 */
class VoiceNoteReturnTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    @After fun close() {
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    @Test fun whatsAppVoiceNoteKeepsTheKeyboard() {
        grantMic()
        returnsAfterVoiceNote(KeyboardTestActivity.FIELD_WHATSAPP)
        returnsAfterVoiceNote(KeyboardTestActivity.FIELD_SINGLE)
    }

    private fun returnsAfterVoiceNote(field: String) {
        open(field)
        val ime = LatinIME.instanceForTest ?: throw AssertionError("keyboard service was not created")
        val hides = LatinIME.hideRequestsForTest
        instrumentation.runOnMainSync {
            KeyboardTestActivity.instance!!.field.setText("still here")
            KeyboardTestActivity.instance!!.beginWhatsAppVoiceNote()
        }
        Thread.sleep(700)
        instrumentation.runOnMainSync { KeyboardTestActivity.instance!!.endWhatsAppVoiceNote() }
        val end = System.currentTimeMillis() + 5000
        var shown = false
        while (System.currentTimeMillis() < end) {
            instrumentation.runOnMainSync {
                val activity = KeyboardTestActivity.instance!!
                shown = ime.isInputViewShown && activity.field.hasFocus()
            }
            if (shown) break
            Thread.sleep(200)
        }
        assertTrue("$field keyboard after a voice note", shown)
        assertEquals("the keyboard asked to hide during $field", hides, LatinIME.hideRequestsForTest)
        var text = ""
        instrumentation.runOnMainSync { text = KeyboardTestActivity.instance!!.field.text.toString() }
        assertEquals("still here", text)
        println("voice note recorded=${KeyboardTestActivity.instance?.voiceNoteRecorded} field=$field")
    }

    private fun grantMic() {
        val pkg = instrumentation.targetContext.packageName
        instrumentation.uiAutomation.executeShellCommand("pm grant $pkg android.permission.RECORD_AUDIO").close()
    }

    private fun open(field: String) {
        KeyboardTestActivity.instance?.finish()
        val context = instrumentation.targetContext
        val intent = Intent().apply {
            component = ComponentName(context.packageName, KeyboardTestActivity::class.java.name)
            putExtra(KeyboardTestActivity.EXTRA_FIELD, field)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        instrumentation.startActivitySync(intent)
        val pkg = context.packageName
        val end = System.currentTimeMillis() + 20000
        while (System.currentTimeMillis() < end) {
            device.findObject(By.desc("smoke-field"))?.click()
            if (device.wait(Until.findObject(By.res(pkg, "sk_voice_key")), 1500) != null
                && LatinIME.instanceForTest != null) return
        }
        throw AssertionError("keyboard did not open for $field")
    }
}
