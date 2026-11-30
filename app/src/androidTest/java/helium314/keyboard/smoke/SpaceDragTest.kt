// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.common.Constants
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Real finger drags on the space bar, injected as touch events, in a Messages-style compose box
 * and in a WebView textarea. Each stroke starts at the left of the space bar and runs to the
 * right edge of the screen (or back), and the caret is logged after every move.
 */
class SpaceDragTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    @After fun close() {
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    @Test fun messageBoxDragsRightFromStartToEndAndBack() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_MESSAGE)
        val text = LONG
        instrumentation.runOnMainSync {
            val field = KeyboardTestActivity.instance!!.field
            field.setText(text)
            field.setSelection(0)
        }
        Thread.sleep(400)
        val right = strokes("MSG_RIGHT", +1, text.length) { fieldCaret() }
        assertEquals("right drag stopped at ${right.last()} of ${text.length}: $right", text.length, right.last())
        assertTrue("right drag went back: $right", right.zipWithNext().all { (a, b) -> b >= a })

        val left = strokes("MSG_LEFT", -1, 0) { fieldCaret() }
        assertEquals("left drag stopped at ${left.last()}: $left", 0, left.last())
        assertTrue("left drag went forward: $left", left.zipWithNext().all { (a, b) -> b <= a })
    }

    @Test fun messageBoxDragsRightAfterTyping() {
        // Zen's case: type, tap back near the start, drag right.
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_MESSAGE)
        val ime = LatinIME.instanceForTest!!
        for (ch in "see you at the station tomorrow morning then we walk") {
            instrumentation.runOnMainSync {
                ime.onEvent(helium314.keyboard.event.Event.createEventForCodePointFromUnknownSource(ch.code))
            }
            Thread.sleep(30)
        }
        Thread.sleep(600)
        val typed = fieldText()
        instrumentation.runOnMainSync { KeyboardTestActivity.instance!!.field.setSelection(2) }
        Thread.sleep(400)
        val right = strokes("MSG_TYPED_RIGHT", +1, typed.length) { fieldCaret() }
        assertEquals("right drag after typing stopped at ${right.last()} of ${typed.length} in '$typed': $right", typed.length, right.last())
    }

    @Test fun webTextareaDragsRightFromStartToEndAndBack() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WEB_PAGE, waitForKey = false)
        val activity = KeyboardTestActivity.instance!!
        val web = activity.web ?: throw AssertionError("webview missing")
        val loaded = System.currentTimeMillis() + 15000
        while (!activity.webLoaded && System.currentTimeMillis() < loaded) Thread.sleep(100)
        js(web, "var b=document.getElementById('box'); b.value=${jsString(LONG)}; b.focus(); b.setSelectionRange(0,0); 1")
        instrumentation.runOnMainSync { web.requestFocus() }
        Thread.sleep(1500)
        js(web, "var b=document.getElementById('box'); b.focus(); b.setSelectionRange(0,0); 1")
        Thread.sleep(800)
        val caret = { js(web, "document.getElementById('box').selectionStart")?.trim('"')?.toIntOrNull() ?: -1 }
        val right = strokes("WEB_RIGHT", +1, LONG.length, caret)
        assertEquals("web right drag stopped at ${right.last()} of ${LONG.length}: $right", LONG.length, right.last())
        val left = strokes("WEB_LEFT", -1, 0, caret)
        assertEquals("web left drag stopped at ${left.last()}: $left", 0, left.last())
    }

    @Test fun xComposerKeepsTheKeyboardThroughLongDragsAndVerticalDrift() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_X)
        val ime = LatinIME.instanceForTest!!
        val text = "Long drags past both ends must never close the keyboard"
        instrumentation.runOnMainSync {
            val field = KeyboardTestActivity.instance!!.field
            field.setText(text)
            field.setSelection(text.length / 2)
        }
        Thread.sleep(400)
        val (spaceLeft, spaceRight, y) = spaceBar()
        val width = device.displayWidth
        // Up and down past the only line, then far right and far left past both ends, twice.
        for (round in 1..2) {
            sweep(spaceLeft + (spaceRight - spaceLeft) / 2, y, 0, -360)
            assertShown("X up round $round", ime)
            sweep(spaceLeft + (spaceRight - spaceLeft) / 2, y, 0, 200)
            assertShown("X down round $round", ime)
            repeat(3) { sweep(spaceLeft + 20, y, width - 4 - spaceLeft - 20, -30) }
            assertShown("X right round $round", ime)
            assertEquals(text.length, fieldCaret())
            repeat(3) { sweep(spaceRight - 20, y, 4 - spaceRight + 20, 30) }
            assertShown("X left round $round", ime)
            assertEquals(0, fieldCaret())
        }
    }

    @Test fun webTextareaKeepsTheKeyboardPastBothEnds() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WEB_PAGE, waitForKey = false)
        val activity = KeyboardTestActivity.instance!!
        val web = activity.web ?: throw AssertionError("webview missing")
        val loaded = System.currentTimeMillis() + 15000
        while (!activity.webLoaded && System.currentTimeMillis() < loaded) Thread.sleep(100)
        instrumentation.runOnMainSync { web.requestFocus() }
        js(web, "var b=document.getElementById('box'); b.value='short line'; b.focus(); b.setSelectionRange(5,5); 1")
        Thread.sleep(1500)
        val ime = LatinIME.instanceForTest!!
        val (spaceLeft, spaceRight, y) = spaceBar()
        val width = device.displayWidth
        repeat(3) { sweep(spaceLeft + 20, y, width - 4 - spaceLeft - 20, -30) }
        repeat(3) { sweep(spaceRight - 20, y, 4 - spaceRight + 20, 30) }
        sweep(spaceLeft + (spaceRight - spaceLeft) / 2, y, 0, 200)
        var shown = false
        instrumentation.runOnMainSync { shown = ime.isInputViewShown && web.hasFocus() }
        val active = js(web, "document.activeElement && document.activeElement.id")
        println("WEB_EDGES shown=$shown active=$active caret=${js(web, "document.getElementById('box').selectionStart")}")
        assertTrue("keyboard closed or focus left the textarea (active=$active)", shown && active?.contains("box") == true)
    }

    /** One stroke from (x, y) by (dx, dy) in small steps. */
    private fun sweep(x0: Int, y0: Int, dx: Int, dy: Int) {
        val steps = maxOf(1, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) / STEP_PX)
        val downAt = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, downAt, x0, y0)
        Thread.sleep(16)
        for (i in 1..steps) {
            touch(MotionEvent.ACTION_MOVE, downAt, x0 + dx * i / steps, y0 + dy * i / steps)
            Thread.sleep(16)
        }
        touch(MotionEvent.ACTION_UP, downAt, x0 + dx, y0 + dy)
        Thread.sleep(400)
    }

    private fun assertShown(what: String, ime: LatinIME) {
        var shown = false
        var focused = false
        instrumentation.runOnMainSync {
            shown = ime.isInputViewShown
            focused = KeyboardTestActivity.instance?.field?.hasFocus() == true
        }
        println("X_DRAG $what shown=$shown focused=$focused caret=${fieldCaret()} hides=${LatinIME.hideRequestsForTest}/${LatinIME.hideWindowsForTest}")
        assertTrue("$what: keyboard closed (shown=$shown focused=$focused)", shown && focused)
    }

    /** Up to [MAX_STROKES] strokes in [direction]; returns the caret after every move. */
    private fun strokes(tag: String, direction: Int, goal: Int, caret: () -> Int): List<Int> {
        val trace = java.util.Collections.synchronizedList(mutableListOf<String>())
        helium314.keyboard.keyboard.KeyboardActionListenerImpl.traceForTest = trace
        val (spaceLeft, spaceRight, y) = spaceBar()
        val width = device.displayWidth
        val log = mutableListOf(caret())
        println("$tag start=${log.last()} goal=$goal space=$spaceLeft..$spaceRight y=$y")
        for (stroke in 1..MAX_STROKES) {
            if (log.last() == goal) break
            val from = if (direction > 0) spaceLeft + 20 else spaceRight - 20
            val to = if (direction > 0) width - 4 else 4
            var x = from
            var fingerY = y
            val downAt = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, downAt, x, y)
            Thread.sleep(16)
            val moves = mutableListOf<Int>()
            while ((direction > 0 && x < to) || (direction < 0 && x > to)) {
                x = if (direction > 0) minOf(to, x + STEP_PX) else maxOf(to, x - STEP_PX)
                // A thumb rises a little as it sweeps across the bar.
                if (moves.size % ARC_EVERY == ARC_EVERY - 1) fingerY -= 1
                touch(MotionEvent.ACTION_MOVE, downAt, x, fingerY)
                Thread.sleep(16)
                val c = caret()
                moves.add(c)
                log.add(c)
            }
            touch(MotionEvent.ACTION_UP, downAt, x, fingerY)
            Thread.sleep(300)
            log.add(caret())
            println("$tag stroke=$stroke moves=$moves after_up=${log.last()}")
            synchronized(trace) {
                trace.forEach { println("$tag trace $it") }
                trace.clear()
            }
        }
        println("$tag end=${log.last()} goal=$goal")
        helium314.keyboard.keyboard.KeyboardActionListenerImpl.traceForTest = null
        return log
    }

    private fun touch(action: Int, downAt: Long, x: Int, y: Int) {
        val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, x.toFloat(), y.toFloat(), 0)
        instrumentation.uiAutomation.injectInputEvent(event, true)
        event.recycle()
    }

    private fun spaceBar(): Triple<Int, Int, Int> {
        var result: Triple<Int, Int, Int>? = null
        instrumentation.runOnMainSync {
            val view = KeyboardSwitcher.getInstance().mainKeyboardView!!
            val key = view.keyboard!!.sortedKeys.first { it.code == Constants.CODE_SPACE }
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            result = Triple(at[0] + key.x, at[0] + key.x + key.width, at[1] + key.y + key.height / 2)
        }
        return result!!
    }

    private fun fieldCaret(): Int {
        var value = -1
        instrumentation.runOnMainSync { value = KeyboardTestActivity.instance!!.field.selectionStart }
        return value
    }

    private fun fieldText(): String {
        var value = ""
        instrumentation.runOnMainSync { value = KeyboardTestActivity.instance!!.field.text.toString() }
        return value
    }

    private fun js(web: WebView, script: String): String? {
        val latch = CountDownLatch(1)
        val result = AtomicReference<String>()
        instrumentation.runOnMainSync {
            web.evaluateJavascript(script, ValueCallback { value ->
                result.set(value)
                latch.countDown()
            })
        }
        latch.await(3, TimeUnit.SECONDS)
        return result.get()
    }

    private fun jsString(s: String) = "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"

    companion object {
        private const val STEP_PX = 12
        private const val MAX_STROKES = 12
        private const val ARC_EVERY = 2
        private const val LONG = "Hey, are we still meeting at the cafe near the station tomorrow? " +
            "I can bring the documents and we can walk to the office after lunch if that works for you."
    }
}
