// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.view.inputmethod.InputMethodManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import helium314.keyboard.latin.LatinIME
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Open and close follow the system, as in v1.0.7. The keyboard does not ask to be shown,
 * and it does not hide itself while the text field still has focus.
 */
class ImeVisibilitySmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    @After fun close() {
        device.executeShellCommand("input keyevent 224")
        device.executeShellCommand("wm dismiss-keyguard")
        device.executeShellCommand("cmd statusbar collapse")
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    @Test fun systemFocusChangesDoNotPopOrDismissTheKeyboard() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_PAIR, waitForKey = false, quiet = true)
        val activity = KeyboardTestActivity.instance ?: throw AssertionError("activity was not created")
        assertHidden("at launch")

        device.pressHome()
        Thread.sleep(600)
        resume()
        assertHidden("after leaving and returning")

        device.executeShellCommand("am start -a android.settings.SETTINGS")
        Thread.sleep(900)
        resume()
        assertHidden("after switching apps")

        instrumentation.runOnMainSync {
            val browser = activity.browser ?: throw AssertionError("no browser field")
            browser.requestFocus()
            val imm = activity.getSystemService(InputMethodManager::class.java)
            imm?.restartInput(browser)
        }
        Thread.sleep(600)
        assertHidden("after moving focus without a tap")

        val field = device.wait(Until.findObject(By.desc("smoke-field")), 5000)
            ?: throw AssertionError("whatsapp field was not on screen")
        field.click()
        assertShown("after a tap in the text field")

        val ime = LatinIME.instanceForTest ?: throw AssertionError("keyboard was not created")
        val hides = LatinIME.hideRequestsForTest
        instrumentation.runOnMainSync {
            val current = KeyboardTestActivity.instance!!.field
            current.requestFocus()
            val imm = KeyboardTestActivity.instance!!.getSystemService(InputMethodManager::class.java)
            imm?.restartInput(current)
        }
        Thread.sleep(700)
        var focused = false
        instrumentation.runOnMainSync {
            focused = KeyboardTestActivity.instance!!.field.hasFocus()
        }
        assertTrue("field lost focus while the user was still in it", focused)
        assertTrue("keyboard hid while the field was focused", ime.isInputViewShown)
        assertTrue(
            "the keyboard asked to hide while the field was focused ($hides -> ${LatinIME.hideRequestsForTest})",
            LatinIME.hideRequestsForTest == hides,
        )

        val browser = device.wait(Until.findObject(By.desc("browser-field")), 3000)
            ?: throw AssertionError("browser field was not on screen")
        browser.click()
        assertShown("after a tap in the browser field")
    }

    private fun resume() {
        val context = instrumentation.targetContext
        val intent = android.content.Intent().apply {
            component = android.content.ComponentName(context.packageName, KeyboardTestActivity::class.java.name)
            putExtra(KeyboardTestActivity.EXTRA_FIELD, KeyboardTestActivity.FIELD_PAIR)
            putExtra(KeyboardTestActivity.EXTRA_QUIET, true)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        instrumentation.startActivitySync(intent)
        Thread.sleep(400)
    }

    private fun assertHidden(where: String) {
        val ime = LatinIME.instanceForTest
        var shown = false
        instrumentation.runOnMainSync {
            shown = ime?.isInputViewShown == true
        }
        assertFalse("keyboard was showing $where", shown)
    }

    private fun assertShown(where: String) {
        val end = System.currentTimeMillis() + 8000
        var shown = false
        while (System.currentTimeMillis() < end) {
            instrumentation.runOnMainSync {
                shown = LatinIME.instanceForTest?.isInputViewShown == true
            }
            if (shown) return
            Thread.sleep(200)
        }
        assertTrue("keyboard was hidden $where", shown)
    }
}
