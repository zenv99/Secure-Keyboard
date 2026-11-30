// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.os.SystemClock
import android.view.MotionEvent
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.common.Constants
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A quick tap on the space bar types a space even when the thumb slides a little on the way
 * (toward the next letter, or up toward the letter rows). Only a hold, or a real slide, turns
 * the keyboard into a trackpad.
 */
@RunWith(StallGuardRunner::class)
@Config(shadows = [ShadowInputMethodService::class])
class SpaceTapTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val switcher = KeyboardSwitcher.getInstance()
    private val dp = latinIME.resources.displayMetrics.density

    init {
        switcher.onCreateInputView(latinIME, true)
        switcher.reloadMainKeyboard()
    }

    @BeforeTest fun reset() {
        switcher.reloadMainKeyboard()
        ShadowInputMethodService.reset()
    }

    private fun advance(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        ShadowLooper.idleMainLooper()
    }

    private fun event(action: Int, x: Float, y: Float, downTime: Long) {
        val me = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        switcher.mainKeyboardView!!.onTouchEvent(me)
        me.recycle()
    }

    private fun tap(code: Int, dxDp: Float = 0f, dyDp: Float = 0f, holdMs: Long = 70, gapMs: Long = 160) {
        val key = switcher.keyboard!!.getKey(code)!!
        val x = (key.x + key.width / 2).toFloat()
        val y = (key.y + key.height / 2).toFloat()
        val down = SystemClock.uptimeMillis()
        event(MotionEvent.ACTION_DOWN, x, y, down)
        advance(holdMs / 2)
        event(MotionEvent.ACTION_MOVE, x + dxDp * dp / 2, y + dyDp * dp / 2, down)
        advance(holdMs / 2)
        event(MotionEvent.ACTION_MOVE, x + dxDp * dp, y + dyDp * dp, down)
        event(MotionEvent.ACTION_UP, x + dxDp * dp, y + dyDp * dp, down)
        advance(gapMs)
    }

    private fun type(word: String) = word.forEach { tap(it.code) }

    /** Slides seen on a thumb tap: toward the next letter, back, and up toward the rows. */
    private val drifts = listOf(0f to 0f, 12f to 0f, -12f to 0f, 0f to -14f, 9f to -12f, 22f to -6f, -18f to -10f)

    @Test fun aQuickSpaceTapWithSmallMovementAlwaysTypesASpace() {
        val failures = mutableListOf<String>()
        var words = 0
        for ((dx, dy) in drifts) {
            for (pause in listOf(160L, 700L)) { // typing fast, and after a pause
                type("the")
                advance(pause)
                tap(Constants.CODE_SPACE, dx, dy)
                type("fox")
                tap(Constants.CODE_SPACE) // plain space between scenarios
                words += 2
                val text = ShadowInputMethodService.text
                val ok = text.trim().split(' ').size == words && text.endsWith(" fox ")
                println("SPACETAP drift=($dx,$dy)dp pause=${pause}ms ok=$ok text='${text.takeLast(24)}'")
                if (!ok) {
                    failures += "drift ($dx, $dy) dp after $pause ms: '${text.takeLast(24)}'"
                    words = text.trim().split(' ').size
                }
            }
        }
        assertEquals(emptyList(), failures)
    }

    @Test fun aRealSlideStillMovesTheCaretAndTypesNoSpace() {
        type("the")
        advance(700)
        val key = switcher.keyboard!!.getKey(Constants.CODE_SPACE)!!
        val x = (key.x + key.width / 2).toFloat()
        val y = (key.y + key.height / 2).toFloat()
        val down = SystemClock.uptimeMillis()
        event(MotionEvent.ACTION_DOWN, x, y, down)
        for (i in 1..8) {
            advance(30)
            event(MotionEvent.ACTION_MOVE, x - i * 10 * dp, y, down)
        }
        event(MotionEvent.ACTION_UP, x - 80 * dp, y, down)
        advance(200)
        assertEquals("the", ShadowInputMethodService.text, "a slide types no space")
        assertTrue(ShadowInputMethodService.selectionStart < 3, "the caret moved left: ${ShadowInputMethodService.selectionStart}")
    }

    @Test fun theSlideDistanceIsMoreThanAThumbDrift() {
        assertEquals(30, PointerTracker.spaceSlideDistance(10, 30))
        assertEquals(45, PointerTracker.spaceSlideDistance(10, 60))
    }
}
