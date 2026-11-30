// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.os.SystemClock
import android.view.MotionEvent
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertTrue

/** Holding backspace keeps deleting for as long as the finger stays down. */
@RunWith(StallGuardRunner::class)
@Config(shadows = [ShadowInputMethodService::class])
class BackspaceHoldTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val switcher = KeyboardSwitcher.getInstance()

    init {
        switcher.onCreateInputView(latinIME, true)
        switcher.reloadMainKeyboard()
        ShadowInputMethodService.reset()
    }

    private fun event(action: Int, x: Float, y: Float, downTime: Long) {
        val me = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        switcher.mainKeyboardView!!.onTouchEvent(me)
        me.recycle()
    }

    private fun advance(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(10L, left)
            ShadowSystemClock.advanceBy(Duration.ofMillis(step))
            ShadowLooper.idleMainLooper()
            left -= step
        }
    }

    @Test fun aTwoSecondHoldDeletesManyCharacters() {
        val key = switcher.keyboard!!.getKey(KeyCode.DELETE)!!
        val x = (key.x + key.width / 2).toFloat()
        val y = (key.y + key.height / 2).toFloat()
        // type a long text with the keyboard itself
        val seed = "word ".repeat(40)
        latinIME.onTextInput(seed)
        advance(200)
        val before = ShadowInputMethodService.text.length
        val down = SystemClock.uptimeMillis()
        event(MotionEvent.ACTION_DOWN, x, y, down)
        advance(2200)
        event(MotionEvent.ACTION_UP, x, y, down)
        advance(300)
        val deleted = before - ShadowInputMethodService.text.length
        println("BACKSPACE before=$before deleted=$deleted")
        assertTrue(before >= 200, "seed $before")
        assertTrue(deleted >= 20, "a 2.2 s hold deleted only $deleted of $before")
    }
}
