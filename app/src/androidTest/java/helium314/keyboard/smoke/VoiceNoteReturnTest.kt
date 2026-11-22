// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import helium314.keyboard.latin.LatinIME
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * WhatsApp's own voice-note button, stood in for: record, hide the keyboard, clear focus,
 * then focus the same field and restart input without asking the keyboard to show.
 * v1.0.7 left it hidden. v1.0.8 asked to be shown again, which also popped the keyboard
 * open on unrelated focus changes. It stays hidden until the user taps the field.
 */
class VoiceNoteReturnTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    @After fun close() {
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    @Test fun whatsAppVoiceNoteDoesNotReshowTheKeyboard() {
        grantMic()
        staysHidden(KeyboardTestActivity.FIELD_WHATSAPP)
        staysHidden(KeyboardTestActivity.FIELD_SINGLE)
    }

    private fun staysHidden(field: String) {
        open(field)
        val ime = LatinIME.instanceForTest ?: throw AssertionError("keyboard service was not created")
        val hides = LatinIME.hideRequestsForTest
        instrumentation.runOnMainSync {
            KeyboardTestActivity.instance!!.field.setText("still here")
            KeyboardTestActivity.instance!!.beginWhatsAppVoiceNote()
        }
        Thread.sleep(700)
        instrumentation.runOnMainSync { KeyboardTestActivity.instance!!.endWhatsAppVoiceNote() }
        // Long enough to catch a posted requestShowSelf.
        val end = System.currentTimeMillis() + 1500
        var shown = false
        while (System.currentTimeMillis() < end) {
            instrumentation.runOnMainSync {
                val activity = KeyboardTestActivity.instance!!
                shown = ime.isInputViewShown && activity.field.hasFocus()
            }
            if (shown) break
            Thread.sleep(150)
        }
        assertFalse("$field keyboard came back without a tap", shown)
        assertEquals("the keyboard asked to hide during $field", hides, LatinIME.hideRequestsForTest)
        var text = ""
        instrumentation.runOnMainSync { text = KeyboardTestActivity.instance!!.field.text.toString() }
        assertEquals("still here", text)
        println("voice note recorded=${KeyboardTestActivity.instance?.voiceNoteRecorded} field=$field shown=$shown")
    }

    private fun grantMic() {
        val pkg = instrumentation.targetContext.packageName
        instrumentation.uiAutomation.executeShellCommand("pm grant $pkg android.permission.RECORD_AUDIO").close()
    }

    private fun open(field: String) {
        SmokeDevice.openKeyboard(device, field)
    }
}
