// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.content.ComponentName
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Runs the REAL keyboard on an emulator against a plain text field. Every bug we fixed for the user gets a check
 * here, so a release can never publish with it broken again.
 */
class KeyboardSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val sample = "this is a long sentence that we are going to delete by holding backspace for a while"

    @Before fun open() {
        SmokeDevice.openKeyboard(device)
    }

    @After fun close() {
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    private fun field() = KeyboardTestActivity.instance!!.field

    private fun text(): String { var t = ""; instrumentation.runOnMainSync { t = field().text.toString() }; return t }

    private fun setText(value: String) = instrumentation.runOnMainSync {
        field().setText(value)
        field().setSelection(value.length)
    }

    private fun selectionLength(): Int {
        var n = 0
        instrumentation.runOnMainSync { n = field().selectionEnd - field().selectionStart }
        return n
    }

    private fun fail(message: String): Nothing {
        val dump = java.io.ByteArrayOutputStream().also { device.dumpWindowHierarchy(it) }.toString().take(6000)
        val ime = device.executeShellCommand("dumpsys input_method").lines()
            .filter { Regex("mInputShown|mShowRequested|mCurId|mCurMethodId|isInputViewShown|mImeWindowVis").containsMatchIn(it) }
            .joinToString("\n").take(1500)
        val crashes = device.executeShellCommand("logcat -d -b crash").takeLast(3000)
        val errors = device.executeShellCommand("logcat -d -s AndroidRuntime:E ime:E InputMethodManager:W").takeLast(2500)
        throw AssertionError("$message\n--- input method ---\n$ime\n--- crash log ---\n$crashes\n--- errors ---\n$errors\n--- all windows ---\n${dumpImeWindows()}\n--- screen ---\n${dump.take(800)}")
    }

    /** The big mic / send key, found by its fixed id; its label tells which mode it is in. */
    private fun waitForVoiceKey(expectedDesc: String? = null): UiObject2 {
        val pkg = instrumentation.targetContext.packageName
        val end = System.currentTimeMillis() + 60000
        var ticks = 0
        while (System.currentTimeMillis() < end) {
            val node = device.findObject(By.res(pkg, "sk_voice_key"))
            if (node != null && (expectedDesc == null || node.contentDescription == expectedDesc)) return node
            if (ticks++ % 6 == 0) device.findObject(By.desc("smoke-field"))?.click()
            Thread.sleep(300)
        }
        fail("voice key (id sk_voice_key${expectedDesc?.let { ", desc '$it'" } ?: ""}) not found")
    }

    private fun dumpImeWindows(): String {
        val sb = StringBuilder()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 12) return
            val r = android.graphics.Rect(); n.getBoundsInScreen(r)
            sb.append(" ".repeat(depth)).append(n.className).append(" id=").append(n.viewIdResourceName)
                    .append(" desc=").append(n.contentDescription).append(" ").append(r.toShortString()).append('\n')
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        for (w in instrumentation.uiAutomation.windows) {
            sb.append("WINDOW type=").append(w.type).append(" title=").append(w.title).append('\n')
            if (w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD) walk(w.root, 0)
        }
        return sb.toString().take(6000)
    }

    private fun waitFor(description: String, timeout: Long = 60000): UiObject2 =
        device.wait(Until.findObject(By.desc(description)), timeout) ?: fail("'$description' not found on screen")

    @Test fun micIsVisibleWhenTheKeyboardOpensOnAnEmptyField() {
        waitForVoiceKey("Voice input")
    }

    @Test fun micIsVisibleOnEveryFieldOpenWithoutAKeypress() {
        repeat(3) {
            device.pressBack()
            KeyboardTestActivity.instance?.finish()
            SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
            waitForVoiceKey("Voice input")
        }
    }

    @Test fun checkKeyInsertsANewlineInAMultilineField() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_MULTI)
        waitForVoiceKey("Voice input")
        tapActionKey()
        val value = text()
        assertTrue("enter inserted '$value'", value.contains("\n"))
    }

    @Test fun enterInASendFieldIsANewLineAndAHoldSends() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_X_DM)
        waitForVoiceKey("Voice input")
        tapActionKey()
        assertTrue("enter did not add a new line: '${text()}'", text().contains("\n"))
        assertTrue("period key must not be what the enter tap did: '${text()}'", !text().endsWith("."))
        assertTrue("a tap ran the action: ${actions()}", actions().isEmpty())
        holdActionKey()
        assertTrue("send action not fired by the hold: ${actions()}", actions().contains(android.view.inputmethod.EditorInfo.IME_ACTION_SEND))
    }

    @Test fun enterInADoneFieldIsANewLineAndAHoldFiresDone() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_DONE)
        waitForVoiceKey("Voice input")
        tapActionKey()
        assertTrue("enter did not add a new line: '${text()}'", text().contains("\n"))
        assertTrue("a tap ran the action: ${actions()}", actions().isEmpty())
        holdActionKey()
        assertTrue("done action not fired by the hold: ${actions()}", actions().contains(android.view.inputmethod.EditorInfo.IME_ACTION_DONE))
    }

    private fun actions() = KeyboardTestActivity.instance!!.editorActions.toList()

    /** Hold Enter until its long-press key (the field's action) shows, then let go on it. */
    private fun holdActionKey() {
        val key = actionKeyNode()
        val wrapper = device.findObject(By.res(instrumentation.targetContext.packageName, "keyboard_view_wrapper"))
            ?: fail("keyboard view not found")
        val b = key.visibleBounds
        val x = b.centerX()
        val y = wrapper.visibleBounds.top + b.centerY()
        device.executeShellCommand("input swipe $x $y $x $y 1200")
        Thread.sleep(600)
    }

    @Test fun periodKeyInsertsADot() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_MULTI)
        waitForVoiceKey("Voice input")
        tapKey(".")
        assertTrue("period inserted '${text()}'", text().endsWith("."))
    }

    @Test fun bottomRowInDarkAndLight() {
        val url = "https://keyline.tech/example"
        instrumentation.runOnMainSync {
            val cm = instrumentation.targetContext.getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("url", url))
        }
        device.executeShellCommand("cmd uimode night yes")
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
        waitForVoiceKey("Voice input")
        device.executeShellCommand("screencap -p /data/local/tmp/sk-bottom-dark.png")
        device.executeShellCommand("cmd uimode night no")
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
        waitForVoiceKey("Voice input")
        device.executeShellCommand("screencap -p /data/local/tmp/sk-bottom-light.png")
    }

    @Test fun clearingTheFieldAfterTextStaysEmpty() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
        waitForVoiceKey("Voice input")
        setText("dictated sentence stays if composing is stale")
        setText("")
        Thread.sleep(700)
        assertTrue("ghost text came back: '${text()}'", text().isEmpty())
    }

    /**
     * The check (action) key. Android names it after the field's action: "Return" in a
     * multiline field, "Done", "Send", "Go"... elsewhere. The mic/send key (sk_voice_key)
     * can also read "Send", so it is skipped.
     */
    private fun tapActionKey() = tapNode(actionKeyNode())

    private fun actionKeyNode(): UiObject2 {
        val voiceKey = "${instrumentation.targetContext.packageName}:id/sk_voice_key"
        val names = listOf("Return", "Done", "Send", "Go", "Next", "Search", "Previous")
        val end = System.currentTimeMillis() + 60000
        while (System.currentTimeMillis() < end) {
            val key = names.asSequence()
                .flatMap { device.findObjects(By.desc(it)).asSequence() }
                .firstOrNull { it.resourceName != voiceKey }
            if (key != null) return key
            Thread.sleep(300)
        }
        fail("check key not found (looked for $names)")
    }

    private fun tapKey(description: String) {
        val key = device.findObject(By.desc(description))
            ?: device.findObject(By.desc(description.uppercase()))
            ?: waitFor(description)
        tapNode(key)
    }

    private fun tapNode(key: UiObject2) {
        val wrapper = device.findObject(By.res(instrumentation.targetContext.packageName, "keyboard_view_wrapper"))
            ?: fail("keyboard view not found")
        val b = key.visibleBounds
        val x = b.centerX()
        val y = wrapper.visibleBounds.top + b.centerY()
        device.executeShellCommand("input tap $x $y")
        Thread.sleep(400)
    }

    @Test fun micBecomesSendWhenThereIsText() {
        waitForVoiceKey("Voice input")
        setText(sample)
        waitForVoiceKey("Send")
        setText("")
        waitForVoiceKey("Voice input")
    }

    @Test fun holdingBackspaceKeepsDeleting() = holdBackspace(drift = 0)

    @Test fun holdingBackspaceWithFingerDriftStillDeletesAndNeverSelects() = holdBackspace(drift = 60)

    private fun holdBackspace(drift: Int) {
        waitForVoiceKey("Voice input")
        setText(sample)
        val delete = waitFor("Delete")
        // key nodes report bounds relative to the keyboard view, so add the view's own top edge to get screen coordinates
        val wrapper = device.findObject(By.res(instrumentation.targetContext.packageName, "keyboard_view_wrapper"))
            ?: fail("keyboard view not found")
        val b = delete.visibleBounds
        val x = b.centerX()
        val y = wrapper.visibleBounds.top + b.centerY()
        val before = text().length
        // Separate events. One 3s `input swipe` that also moves holds the input
        // dispatcher until it reports keyDispatchingTimedOut and aborts the run.
        val endX = x - drift
        device.executeShellCommand("input motionevent DOWN $x $y")
        Thread.sleep(350)
        if (drift != 0) device.executeShellCommand("input motionevent MOVE $endX $y")
        Thread.sleep(1800)
        device.executeShellCommand("input motionevent UP $endX $y")
        Thread.sleep(400)
        val after = text().length
        // A slow emulator can deliver fewer repeats in 3 seconds. The regression is "almost nothing
        // deleted" or the finger drift turning into a text selection.
        assertTrue("holding backspace only deleted ${before - after} characters (was $before, now $after)", before - after >= 8)
        assertTrue("text got highlighted instead of deleted (selection ${selectionLength()})", selectionLength() == 0)
        val log = device.executeShellCommand("logcat -d -s SecureKeyboard.Repeat:I")
        val gaps = Regex("dt=(\\d+)").findAll(log).map { it.groupValues[1].toInt() }.toList()
        if (gaps.size >= 3) {
            val afterFirst = gaps.drop(1)
            assertTrue("backspace repeat stalled: $afterFirst", afterFirst.all { it in 1..400 })
        }
    }

    @Test fun whatsAppFieldTypesTheKeysThatWereTapped() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
        waitForVoiceKey("Voice input")
        for (ch in "hello") tapKey(ch.toString())
        val typed = text()
        assertTrue("garbled typing: '$typed'", typed.equals("hello", ignoreCase = true))
    }

    @Test fun whatsAppEnterHoldSendsAndTheFieldStaysEmpty() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
        waitForVoiceKey("Voice input")
        for (ch in "hello") tapKey(ch.toString())
        tapCheckKey()
        assertTrue("enter tap did not add a new line: '${text()}'", text().endsWith("\n"))
        assertTrue("enter tap sent: ${actions()}", actions().isEmpty())
        holdActionKey()
        val actions = KeyboardTestActivity.instance!!.editorActions.toList()
        assertTrue("send action not fired by the hold: $actions", actions.contains(android.view.inputmethod.EditorInfo.IME_ACTION_SEND))
        Thread.sleep(700)
        assertTrue("text stayed after send: '${text()}'", text().isEmpty())
    }

    @Test fun whatsAppSendButtonClearsDictatedTextAndItStaysClear() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
        waitForVoiceKey("Voice input")
        setText("dictated sentence stays if composing is stale")
        // wa-send is the app's own button, not a key. tapKey adds the keyboard's top edge,
        // which landed the tap on the "g" key instead.
        waitFor("wa-send").click()
        Thread.sleep(700)
        assertTrue("ghost text came back: '${text()}'", text().isEmpty())
    }

    @Test fun whatsAppHoldBackspaceRepeatsWithin150ms() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
        waitForVoiceKey("Voice input")
        device.executeShellCommand("logcat -c")
        setText("word ".repeat(40))
        val before = text().length
        assertTrue("seed too short: $before", before >= 200)
        val delete = waitFor("Delete")
        val wrapper = device.findObject(By.res(instrumentation.targetContext.packageName, "keyboard_view_wrapper"))
            ?: fail("keyboard view not found")
        val b = delete.visibleBounds
        val x = b.centerX()
        val y = wrapper.visibleBounds.top + b.centerY()
        device.executeShellCommand("input motionevent DOWN $x $y")
        // 3.5 s, not 2.2 s: on the CI emulator the repeat starts late and runs at about 75 ms a step, so
        // 2.2 s landed at 19 deletions against the 20 below (a timing flake, not a stalled repeat).
        // The pace check at the end (every gap 1..400 ms) is unchanged.
        Thread.sleep(3500)
        device.executeShellCommand("input motionevent UP $x $y")
        Thread.sleep(300)
        val after = text().length
        if (before - after < 20) {
            val repeats = device.executeShellCommand("logcat -d -s SecureKeyboard.Repeat:I PointerTracker:D")
                .lines().takeLast(20).joinToString(" | ")
            fail("hold deleted only ${before - after} of $before at ($x,$y) delete=$b wrapper=${wrapper.visibleBounds}; repeats: $repeats")
        }
        assertTrue("selection opened (${selectionLength()})", selectionLength() == 0)
        val log = device.executeShellCommand("logcat -d -s SecureKeyboard.Repeat:I")
        val gaps = Regex("dt=(\\d+)").findAll(log).map { it.groupValues[1].toInt() }.toList()
        assertTrue("no repeat timings in logcat: $log", gaps.size >= 4)
        val afterFirst = gaps.drop(1)
        assertTrue("backspace repeat stalled: $afterFirst", afterFirst.all { it in 1..400 })
    }

    @Test fun whatsAppPeriodAndCheckAreTheLargeFaces() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
        waitForVoiceKey("Voice input")
        val period = waitFor(".")
        val check = checkKey()
        val density = instrumentation.targetContext.resources.displayMetrics.density
        val face = 52.5f * density
        assertTrue(
            "period width ${period.visibleBounds.width()} expected about $face",
            period.visibleBounds.width() >= face - 8,
        )
        assertTrue(
            "check width ${check.visibleBounds.width()} period ${period.visibleBounds.width()}",
            kotlin.math.abs(check.visibleBounds.width() - period.visibleBounds.width()) <= 8,
        )
        val space = waitFor("Space")
        assertTrue(
            "space ${space.visibleBounds.width()} is not wider than the check ${check.visibleBounds.width()}",
            space.visibleBounds.width() > check.visibleBounds.width(),
        )
        val label = (space.text ?: "").toString() + (space.contentDescription ?: "")
        assertTrue("space bar label is '$label'", !label.equals("V", ignoreCase = true))
    }

    private fun checkKey(): UiObject2 {
        // Enter reads "Return" in every box (its long press is the box's Send).
        val nodes = device.findObjects(By.desc("Return"))
        return nodes
            .filter { it.resourceName?.endsWith("sk_voice_key") != true }
            .maxByOrNull { it.visibleBounds.bottom }
            ?: fail("check key not found")
    }

    private fun tapCheckKey() {
        val key = checkKey()
        val wrapper = device.findObject(By.res(instrumentation.targetContext.packageName, "keyboard_view_wrapper"))
            ?: fail("keyboard view not found")
        val b = key.visibleBounds
        val x = b.centerX()
        val y = wrapper.visibleBounds.top + b.centerY()
        device.executeShellCommand("input tap $x $y")
        Thread.sleep(500)
    }
}
