// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.content.ComponentName
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.common.Constants
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real finger drags on the space bar, injected as touch events, in a Messages-style compose box
 * and in a web textarea in its own process, as in a browser. Each stroke starts at the left of the space bar and runs to the
 * right edge of the screen (or back), and the caret is logged after every move.
 */
class SpaceDragTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    private var webOpen = false

    @After fun close() {
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
        if (webOpen) {
            val context = instrumentation.targetContext
            context.startActivity(Intent().apply {
                component = ComponentName(context.packageName, WebFieldActivity::class.java.name)
                putExtra(WebFieldActivity.EXTRA_FINISH, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
            Thread.sleep(500)
        }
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
        openWeb(LONG, 0)
        val right = strokes("WEB_RIGHT", +1, LONG.length) { webState()?.caret ?: -1 }
        assertEquals("web right drag stopped at ${right.last()} of ${LONG.length}: $right", LONG.length, right.last())
        val left = strokes("WEB_LEFT", -1, 0) { webState()?.caret ?: -1 }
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
        openWeb("short line", 5)
        val ime = LatinIME.instanceForTest!!
        val (spaceLeft, spaceRight, y) = spaceBar()
        val width = device.displayWidth
        repeat(3) { sweep(spaceLeft + 20, y, width - 4 - spaceLeft - 20, -30) }
        assertWebShown("WEB_EDGES right", ime, 10)
        repeat(3) { sweep(spaceRight - 20, y, 4 - spaceRight + 20, 30) }
        assertWebShown("WEB_EDGES left", ime, 0)
        sweep(spaceLeft + (spaceRight - spaceLeft) / 2, y, 0, 200)
        assertWebShown("WEB_EDGES down", ime, null)
        sweep(spaceLeft + (spaceRight - spaceLeft) / 2, y, 0, -360)
        assertWebShown("WEB_EDGES up", ime, null)
    }

    private data class WebState(val caret: Int, val active: String, val length: Int, val focused: Boolean)

    /** The web page runs in its own process, like a browser; its state line is read through the screen. */
    private fun webState(): WebState? {
        val line = device.findObject(By.textStartsWith("web caret="))?.text ?: return null
        val parts = line.removePrefix("web ").split(' ').associate { it.substringBefore('=') to it.substringAfter('=') }
        return WebState(parts["caret"]?.toIntOrNull() ?: -1, parts["active"] ?: "", parts["length"]?.toIntOrNull() ?: -1,
            parts["focused"] == "true")
    }

    private fun openWeb(text: String, caret: Int) {
        val context = instrumentation.targetContext
        KeyboardTestActivity.instance?.finish()
        device.executeShellCommand("ime enable ${context.packageName}/helium314.keyboard.latin.LatinIME")
        device.executeShellCommand("ime set ${context.packageName}/helium314.keyboard.latin.LatinIME")
        fun send(flags: Int) = context.startActivity(Intent().apply {
            component = ComponentName(context.packageName, WebFieldActivity::class.java.name)
            putExtra(WebFieldActivity.EXTRA_TEXT, text)
            putExtra(WebFieldActivity.EXTRA_CARET, caret)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flags)
        })
        send(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        webOpen = true
        val pkg = context.packageName
        val end = System.currentTimeMillis() + 45_000
        while (System.currentTimeMillis() < end) {
            val s = webState()
            val keyboard = device.findObject(By.res(pkg, "sk_voice_key")) != null
            if (s != null && keyboard && s.active == "box" && s.length == text.length && s.caret == caret) {
                Thread.sleep(500)
                println("WEB_OPEN $s")
                return
            }
            if (s != null && !keyboard) {
                // A browser raises the keyboard on a tap, not on a script focus: tap the textarea.
                // The textarea sits right under the state line, at the top of the page.
                val line = device.findObject(By.textStartsWith("web caret="))
                if (line != null) {
                    val b = line.visibleBounds
                    println("WEB_TAP at ${b.left + 60},${b.bottom + 40}")
                    device.click(b.left + 60, b.bottom + 40)
                    device.wait(androidx.test.uiautomator.Until.findObject(By.res(pkg, "sk_voice_key")), 3000)
                }
            } else if (s != null && keyboard) {
                // The tap moved the caret: put the text and caret back.
                send(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                Thread.sleep(600)
            }
            Thread.sleep(300)
        }
        throw AssertionError("web page or keyboard did not open: ${webState()} keyboard=${device.findObject(By.res(pkg, "sk_voice_key")) != null}")
    }

    private fun assertWebShown(what: String, ime: LatinIME, caret: Int?) {
        Thread.sleep(300)
        var shown = false
        instrumentation.runOnMainSync { shown = ime.isInputViewShown }
        val s = webState()
        println("$what shown=$shown state=$s hides=${LatinIME.hideRequestsForTest}/${LatinIME.hideWindowsForTest}")
        assertTrue("$what: keyboard closed or focus left the textarea (shown=$shown state=$s)",
            shown && s != null && s.active == "box" && s.focused)
        if (caret != null) assertEquals("$what: caret", caret, s!!.caret)
    }

    @Test fun caretStaysSolidAndStepsOneCharacterInAMessageBox() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_MESSAGE)
        val text = "The quick brown fox jumps over the lazy dog"
        var region = android.graphics.Rect()
        instrumentation.runOnMainSync {
            val field = KeyboardTestActivity.instance!!.field
            field.setText(text)
            field.setSelection(0)
        }
        Thread.sleep(600)
        var caretColor = 0
        instrumentation.runOnMainSync {
            // The field's own caret, in the theme's accent colour. A custom caret drawable is not
            // used here: Editor keeps the drawable it already loaded, so setTextCursorDrawable on a
            // focused field changes nothing on screen (the first run found no magenta at all).
            val field = KeyboardTestActivity.instance!!.field
            val value = android.util.TypedValue()
            field.context.theme.resolveAttribute(android.R.attr.colorControlActivated, value, true)
            caretColor = if (value.resourceId != 0) field.context.getColor(value.resourceId) else value.data
            // Only the text rows: the underline below them has the same colour.
            val at = IntArray(2)
            field.getLocationOnScreen(at)
            val layout = field.layout
            val top = at[1] + field.totalPaddingTop - field.scrollY + layout.getLineTop(0)
            val bottom = at[1] + field.totalPaddingTop - field.scrollY + layout.getLineBottom(layout.lineCount - 1)
            region = android.graphics.Rect(at[0], top, at[0] + field.width, bottom)
        }
        caretMatch = { c -> near(c, caretColor) }
        println("CARET_EDIT caretColor=${String.format("%06x", caretColor and 0xffffff)} region=$region")
        Thread.sleep(600)
        // Without the hold first, to show what the app's own blink does to a held drag.
        helium314.keyboard.keyboard.KeyboardActionListenerImpl.holdCaretWhileDragging = false
        try {
            val off = slowDragWithHolds("CARET_EDIT_NOHOLD", region, diag = { editDiag("CARET_EDIT_NOHOLD", region) }) { fieldCaret() }
            reportOnly("CARET_EDIT_NOHOLD", off)
        } finally {
            helium314.keyboard.keyboard.KeyboardActionListenerImpl.holdCaretWhileDragging = true
        }
        instrumentation.runOnMainSync { KeyboardTestActivity.instance!!.field.setSelection(0) }
        Thread.sleep(1200)
        val result = slowDragWithHolds("CARET_EDIT", region, diag = { editDiag("CARET_EDIT", region) }) { fieldCaret() }
        assertCaretHeld("CARET_EDIT", result)
        val caretSteps = result.carets.map { it.second }.zipWithNext().map { (a, b) -> b - a }.filter { it != 0 }
        println("CARET_EDIT char steps=${caretSteps.size} skips=${caretSteps.count { it > 1 }} backs=${caretSteps.count { it < 0 }} " +
            "path=${result.carets.map { it.second }.distinct()}")
        assertTrue("caret skipped or went back: $caretSteps", caretSteps.isNotEmpty() && caretSteps.all { it == 1 })
        caretMatch = ::isMagenta
    }

    @Test fun caretStaysSolidAndStepsOneCharacterInAWebTextarea() {
        openWeb("The quick brown fox jumps over the lazy dog", 0)
        val line = device.findObject(By.textStartsWith("web caret="))!!.visibleBounds
        val region = android.graphics.Rect(0, line.bottom, device.displayWidth, line.bottom + 400)
        helium314.keyboard.keyboard.KeyboardActionListenerImpl.holdCaretWhileDragging = false
        try {
            reportOnly("CARET_WEB_NOHOLD", slowDragWithHolds("CARET_WEB_NOHOLD", region, pollMoves = false,
                diag = { "web $region ${webState()}" }) { webState()?.caret ?: -1 })
        } finally {
            helium314.keyboard.keyboard.KeyboardActionListenerImpl.holdCaretWhileDragging = true
        }
        openWeb("The quick brown fox jumps over the lazy dog", 0)
        val result = slowDragWithHolds("CARET_WEB", region, pollMoves = false,
            diag = { "web $region ${webState()}" }) { webState()?.caret ?: -1 }
        assertCaretHeld("CARET_WEB", result)
        // Monospace text: every caret step is one character width.
        val xs = result.frames.filter { it.x >= 0 && it.t in result.engaged..result.up }.map { it.x }
        val moves = xs.zipWithNext().map { (a, b) -> b - a }.filter { kotlin.math.abs(it) > 2 }
        val unit = moves.filter { it > 0 }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }
        val skips = moves.count { it > unit * 1.5 }
        val state = webState()
        println("CARET_WEB x-steps=${moves.size} unit=${unit}px skips=$skips backs=${moves.count { it < 0 }} final=$state")
        assertTrue("web caret went back: $moves", moves.none { it < 0 })
        assertTrue("web caret did not move", (state?.caret ?: 0) > 0)
    }

    private data class Frame(val t: Long, val x: Int)

    /** Which pixels are the caret. The web page draws a magenta caret; the message box uses its theme colour. */
    private var caretMatch: (Int) -> Boolean = ::isMagenta

    private fun isMagenta(c: Int): Boolean =
        (c shr 16 and 0xff) > 200 && (c and 0xff) > 200 && (c shr 8 and 0xff) < 90

    /** Within 40 per channel of [target], and clearly not grey (text edges are grey). */
    private fun near(c: Int, target: Int): Boolean {
        val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
        val tr = target shr 16 and 0xff; val tg = target shr 8 and 0xff; val tb = target and 0xff
        return kotlin.math.abs(r - tr) <= 40 && kotlin.math.abs(g - tg) <= 40 && kotlin.math.abs(b - tb) <= 40 &&
            maxOf(r, g, b) - minOf(r, g, b) >= 40
    }
    private class HoldResult(val frames: List<Frame>, val carets: List<Pair<Long, Int>>, val engaged: Long, val up: Long,
        val holds: List<LongRange>)

    /**
     * A slow drag to the right with the finger held still in between, like a thumb looking for a spot:
     * move 1.6 s, hold 2 s, move 1.6 s, hold 1 s, lift. Screenshots run the whole time.
     */
    private fun slowDragWithHolds(tag: String, region: android.graphics.Rect, pollMoves: Boolean = true,
                                  diag: (() -> String)? = null, caret: () -> Int): HoldResult {
        val trace = java.util.Collections.synchronizedList(mutableListOf<String>())
        helium314.keyboard.keyboard.KeyboardActionListenerImpl.traceForTest = trace
        val full = java.util.concurrent.atomic.AtomicReference<android.graphics.Bitmap?>(null)
        val misses = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, android.graphics.Bitmap>>())
        val fingerDown = java.util.concurrent.atomic.AtomicBoolean(false)
        val frames = java.util.Collections.synchronizedList(mutableListOf<Frame>())
        val strip = java.util.Collections.synchronizedList(mutableListOf<android.graphics.Bitmap>())
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val holdNow = java.util.concurrent.atomic.AtomicBoolean(false)
        val grabber = Thread {
            while (running.get()) {
                val t = SystemClock.uptimeMillis()
                val shot = instrumentation.uiAutomation.takeScreenshot() ?: continue
                val fx = magentaX(shot, region)
                frames.add(Frame(t, fx))
                if (fx < 0 && fingerDown.get() && misses.size < 6) {
                    val top = region.top.coerceAtLeast(0)
                    misses.add(t to android.graphics.Bitmap.createBitmap(shot, 0, top, shot.width, minOf(region.height(), 160, shot.height - top)))
                }
                if (holdNow.get() && full.get() == null) full.set(shot.copy(android.graphics.Bitmap.Config.ARGB_8888, false))
                if (holdNow.get() && strip.size < 16) {
                    val top = region.top.coerceAtLeast(0)
                    val h = minOf(region.height(), 160, shot.height - top)
                    strip.add(android.graphics.Bitmap.createBitmap(shot, 0, top, shot.width, h))
                }
                shot.recycle()
            }
        }
        val (spaceLeft, _, y) = spaceBar()
        val carets = mutableListOf<Pair<Long, Int>>()
        val holds = mutableListOf<LongRange>()
        carets.add(SystemClock.uptimeMillis() to caret())
        grabber.start()
        var x = spaceLeft + 20
        val downAt = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, downAt, x, y)
        fingerDown.set(true)
        fun move(ms: Long) {
            val end = SystemClock.uptimeMillis() + ms
            while (SystemClock.uptimeMillis() < end) {
                x += 2
                touch(MotionEvent.ACTION_MOVE, downAt, x, y)
                Thread.sleep(16)
                if (pollMoves) carets.add(SystemClock.uptimeMillis() to caret())
            }
            carets.add(SystemClock.uptimeMillis() to caret())
        }
        fun hold(ms: Long, keepStrip: Boolean) {
            val start = SystemClock.uptimeMillis()
            holdNow.set(keepStrip)
            if (keepStrip && diag != null) println("$tag diag ${diag()}")
            Thread.sleep(ms - (SystemClock.uptimeMillis() - start).coerceIn(0, ms))
            holdNow.set(false)
            holds.add(start..SystemClock.uptimeMillis())
            carets.add(SystemClock.uptimeMillis() to caret())
        }
        move(1600); hold(2000, true); move(1600); hold(1000, false)
        val up = SystemClock.uptimeMillis()
        fingerDown.set(false)
        touch(MotionEvent.ACTION_UP, downAt, x, y)
        Thread.sleep(200)
        running.set(false)
        grabber.join(3000)
        val firstX = frames.firstOrNull { it.x >= 0 }?.x
        val engagedByCaret = carets.zipWithNext().firstOrNull { (a, b) -> b.second != a.second }?.second?.first
        val engagedByX = frames.firstOrNull { it.x >= 0 && firstX != null && kotlin.math.abs(it.x - firstX) > 2 }?.t
        val engaged = listOfNotNull(engagedByCaret, engagedByX).minOrNull() ?: downAt
        saveStrip("caret-$tag-hold".lowercase(), strip.toList())
        full.get()?.let { saveStrip("caret-$tag-full".lowercase(), listOf(it)) }
        val missed = misses.filter { it.first in engaged..up }
        println("$tag missFrames=${missed.map { it.first - engaged }} holds=${holds.map { "${it.first - engaged}..${it.last - engaged}" }}")
        saveStrip("caret-$tag-miss".lowercase(), missed.map { it.second })
        helium314.keyboard.keyboard.KeyboardActionListenerImpl.traceForTest = null
        val lines = synchronized(trace) { trace.toList() }
        val stepLines = lines.filter { it.startsWith("steps ") }
        val sumG = stepLines.sumOf { Regex("g=(-?\\d+)").find(it)?.groupValues?.get(1)?.toInt() ?: 0 }
        println("$tag trace begin=${lines.firstOrNull { it.startsWith("begin") }} steps=${stepLines.size} sumG=$sumG " +
            "holds=${lines.count { it.startsWith("hold") }}")
        lines.take(60).forEach { println("$tag trace $it") }
        println("$tag path=${carets.map { (t, c) -> "${t - downAt}:$c" }.distinctBy { it.substringAfter(':') }}")
        return HoldResult(frames.toList(), carets, engaged, up, holds)
    }

    private fun reportOnly(tag: String, r: HoldResult) {
        val window = r.frames.filter { it.t in r.engaged..r.up }
        val inHolds = window.filter { f -> r.holds.any { f.t in it } }
        println("$tag frames=${window.size} hidden=${window.count { it.x < 0 }} holdFrames=${inHolds.size} " +
            "holdHidden=${inHolds.count { it.x < 0 }}")
    }

    private fun assertCaretHeld(tag: String, r: HoldResult) {
        val window = r.frames.filter { it.t in r.engaged..r.up }
        val hidden = window.filter { it.x < 0 }
        var longest = 0L
        var runStart = -1L
        var last = -1L
        for (f in window) {
            if (f.x < 0) { if (runStart < 0) runStart = f.t; last = f.t; longest = maxOf(longest, last - runStart) }
            else runStart = -1
        }
        val gaps = window.zipWithNext().map { (a, b) -> b.t - a.t }
        val inHolds = window.filter { f -> r.holds.any { f.t in it } }
        println("$tag frames=${window.size} visible=${window.size - hidden.size} hidden=${hidden.size} " +
            "longestHiddenMs=$longest frameGapMs avg=${if (gaps.isEmpty()) 0 else gaps.average().toInt()} max=${gaps.maxOrNull()} " +
            "holdFrames=${inHolds.size} holdHidden=${inHolds.count { it.x < 0 }} dragMs=${r.up - r.engaged}")
        // A right drag: the caret on screen never goes left, not even for one frame.
        val back = window.filter { it.x >= 0 }.zipWithNext().filter { (a, b) -> b.x < a.x - 2 }
        println("$tag backFrames=${back.size} ${back.take(5).map { (a, b) -> "${a.x}->${b.x}@${b.t - r.engaged}" }}")
        assertTrue("$tag: too few frames (${window.size})", window.size >= 10)
        assertTrue("$tag: caret jumped back on screen: $back", back.isEmpty())
        assertTrue("$tag: caret hidden in ${hidden.size} of ${window.size} frames while the finger was down " +
            "at ${hidden.map { it.t - r.engaged }}", hidden.isEmpty())
    }

    /** Median x of magenta pixels inside [region], or -1 when there is none. */
    private fun magentaX(b: android.graphics.Bitmap, region: android.graphics.Rect): Int {
        val r = android.graphics.Rect(region)
        if (!r.intersect(0, 0, b.width, b.height)) return -1
        val xs = mutableListOf<Int>()
        val row = IntArray(r.width())
        for (yy in r.top until r.bottom step 2) {
            b.getPixels(row, 0, r.width(), r.left, yy, r.width(), 1)
            for (i in row.indices) {
                val c = row[i]
                if (caretMatch(c)) xs.add(r.left + i)
            }
        }
        if (xs.size < 6) return -1
        xs.sort()
        return xs[xs.size / 2]
    }

    /** Why a message-box caret is or is not found: the field's own state and the pixels where its caret should be. */
    private fun editDiag(tag: String, region: android.graphics.Rect): String {
        val sb = StringBuilder()
        var cx = -1; var cy = -1
        instrumentation.runOnMainSync {
            val f = KeyboardTestActivity.instance!!.field
            val at = IntArray(2); f.getLocationOnScreen(at)
            val sel = f.selectionStart
            val layout = f.layout
            val line = layout?.getLineForOffset(sel) ?: 0
            val hx = layout?.getPrimaryHorizontal(sel) ?: -1f
            cx = (at[0] + f.totalPaddingLeft - f.scrollX + hx).toInt()
            cy = at[1] + f.totalPaddingTop - f.scrollY + ((layout?.getLineTop(line) ?: 0) + (layout?.getLineBottom(line) ?: 0)) / 2
            sb.append("focused=${f.isFocused} windowFocus=${f.hasWindowFocus()} cursorVisible=${f.isCursorVisible} " +
                "drawable=${f.textCursorDrawable?.javaClass?.simpleName} w=${f.textCursorDrawable?.intrinsicWidth} sel=$sel " +
                "field=${at[0]},${at[1]} ${f.width}x${f.height} region=$region caretAt=$cx,$cy")
        }
        val shot = instrumentation.uiAutomation.takeScreenshot()
        if (shot == null) return sb.append(" shot=null").toString()
        var screenMagenta = 0
        val row = IntArray(shot.width)
        for (yy in 0 until shot.height step 2) {
            shot.getPixels(row, 0, shot.width, 0, yy, shot.width, 1)
            for (c in row) if (caretMatch(c)) screenMagenta++
        }
        sb.append(" shot=${shot.width}x${shot.height} screenCaretPixels=$screenMagenta")
        if (cx in 0 until shot.width && cy in 0 until shot.height) {
            sb.append(" around=")
            for (dx in -6..6) sb.append(String.format("%06x ", shot.getPixel((cx + dx).coerceIn(0, shot.width - 1), cy) and 0xffffff))
        }
        shot.recycle()
        return sb.toString()
    }

    /** Frames from the held part of the drag, one under the other, pulled by CI with the screenshots. */
    private fun saveStrip(name: String, crops: List<android.graphics.Bitmap>) {
        if (crops.isEmpty()) return
        val w = crops.maxOf { it.width }
        val out = android.graphics.Bitmap.createBitmap(w, crops.sumOf { it.height + 4 }, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(0xFF000000.toInt())
        var top = 0f
        for (c in crops) { canvas.drawBitmap(c, 0f, top, null); top += c.height + 4 }
        // No shell here: executeShellCommandRw splits on spaces, so "sh -c '...'" never ran (EPIPE).
        val fds = instrumentation.uiAutomation.executeShellCommandRw("dd of=/data/local/tmp/sk-$name.png")
        ParcelFileDescriptor.AutoCloseOutputStream(fds[1]).use { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        ParcelFileDescriptor.AutoCloseInputStream(fds[0]).use { it.readBytes() }
        Thread.sleep(300)
        val size = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("ls -l /data/local/tmp/sk-$name.png")).use { String(it.readBytes()).trim() }
        println("STRIP saved $size")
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

    companion object {
        private const val STEP_PX = 12
        private const val MAX_STROKES = 12
        private const val ARC_EVERY = 2
        private const val LONG = "Hey, are we still meeting at the cafe near the station tomorrow? " +
            "I can bring the documents and we can walk to the office after lunch if that works for you."
    }
}
