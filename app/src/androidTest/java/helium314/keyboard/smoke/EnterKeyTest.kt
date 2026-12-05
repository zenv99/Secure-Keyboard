// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.view.inputmethod.EditorInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import helium314.keyboard.latin.LatinIME
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Enter is a return arrow that adds a new line; holding it runs the box's own action. In a
 * one-line box (URL bar, search box, form field) a new line cannot go in, so a tap shows
 * "Hold Enter for Go" and adds nothing; the hold still runs the action.
 */
class EnterKeyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    @After fun close() {
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    @Test fun chatSendBoxTapIsANewLineHoldSends() {
        open(KeyboardTestActivity.FIELD_WHATSAPP)
        setText("see you")
        tapEnter()
        assertEquals("see you\n", text())
        assertTrue("tap ran an action: ${actions()}", actions().isEmpty())
        holdEnter()
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), actions().take(1))
    }

    @Test fun urlBarTapSaysHoldAndHoldGoes() = oneLine(KeyboardTestActivity.FIELD_URL, "example.com", EditorInfo.IME_ACTION_GO, "Go")

    @Test fun searchBoxTapSaysHoldAndHoldSearches() = oneLine(KeyboardTestActivity.FIELD_SEARCH, "kittens", EditorInfo.IME_ACTION_SEARCH, "Search")

    @Test fun formNextThenDone() {
        open(KeyboardTestActivity.FIELD_FORM)
        setText("Ada")
        tapEnter()
        assertEquals("Ada", text())
        assertEquals("Hold Enter for Next", LatinIME.enterHintForTest)
        holdEnter()
        assertEquals(listOf(EditorInfo.IME_ACTION_NEXT), actions().take(1))
        var second = false
        val end = System.currentTimeMillis() + 5000
        while (!second && System.currentTimeMillis() < end) {
            instrumentation.runOnMainSync { second = KeyboardTestActivity.instance!!.formSecond!!.hasFocus() }
            Thread.sleep(200)
        }
        assertTrue("Next did not move to the second field", second)
        Thread.sleep(800)
        LatinIME.enterHintForTest = null
        tapEnter()
        assertEquals("Hold Enter for Done", LatinIME.enterHintForTest)
        holdEnter()
        assertTrue("Done not fired: ${actions()}", actions().contains(EditorInfo.IME_ACTION_DONE))
    }

    /** What a raw new line does in one-line boxes. Printed for the record; the keyboard never sends one there. */
    @Test fun recordWhatARawNewLineDoesInOneLineBoxes() {
        for (kind in listOf(KeyboardTestActivity.FIELD_URL, KeyboardTestActivity.FIELD_SEARCH)) {
            open(kind)
            setText("abc")
            val ime = LatinIME.instanceForTest ?: throw AssertionError("keyboard service was not created")
            instrumentation.runOnMainSync { ime.currentInputConnection?.commitText("\n", 1) }
            Thread.sleep(500)
            println("ONE_LINE_RAW_NEWLINE $kind text=${text().replace("\n", "\\n")} actions=${actions()}")
            close()
        }
        val chrome = device.executeShellCommand("pm list packages com.android.chrome").trim()
        println("ONE_LINE_CHROME_PRESENT ${chrome.isNotEmpty()}")
    }

    private fun oneLine(kind: String, sample: String, action: Int, name: String) {
        open(kind)
        setText(sample)
        LatinIME.enterHintForTest = null
        tapEnter()
        assertEquals("tap changed the one-line box", sample, text())
        assertTrue("tap ran an action: ${actions()}", actions().isEmpty())
        assertEquals("Hold Enter for $name", LatinIME.enterHintForTest)
        holdEnter()
        assertEquals(listOf(action), actions().take(1))
    }

    private fun open(kind: String) {
        LatinIME.enterHintForTest = null
        SmokeDevice.openKeyboard(device, kind)
    }

    private fun actions() = KeyboardTestActivity.instance!!.editorActions.toList()

    private fun text(): String {
        var value = ""
        instrumentation.runOnMainSync {
            val a = KeyboardTestActivity.instance!!
            val f = if (a.formSecond?.hasFocus() == true) a.formSecond!! else a.field
            value = f.text.toString()
        }
        return value
    }

    private fun setText(value: String) {
        instrumentation.runOnMainSync {
            val field = KeyboardTestActivity.instance!!.field
            field.setText(value)
            field.setSelection(value.length)
        }
        Thread.sleep(300)
    }

    private fun enterNode(): UiObject2 {
        val voiceKey = "${instrumentation.targetContext.packageName}:id/sk_voice_key"
        val end = System.currentTimeMillis() + 30000
        while (System.currentTimeMillis() < end) {
            val key = device.findObjects(By.desc("Return")).firstOrNull { it.resourceName != voiceKey }
            if (key != null) return key
            Thread.sleep(300)
        }
        throw AssertionError("Enter key (Return) not found")
    }

    /** Screen point of a key. Key nodes report bounds inside the keyboard view, as in KeyboardSmokeTest. */
    private fun point(key: UiObject2): Pair<Int, Int> {
        val wrapper = device.findObject(By.res(instrumentation.targetContext.packageName, "keyboard_view_wrapper"))
            ?: throw AssertionError("keyboard view not found")
        val b = key.visibleBounds
        return b.centerX() to wrapper.visibleBounds.top + b.centerY()
    }

    private fun tapEnter() {
        val (x, y) = point(enterNode())
        device.executeShellCommand("input tap $x $y")
        Thread.sleep(600)
    }

    private fun holdEnter() {
        val (x, y) = point(enterNode())
        device.executeShellCommand("input swipe $x $y $x $y 1200")
        Thread.sleep(800)
    }
}
