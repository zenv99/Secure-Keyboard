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

    /** Zen's sentences on 1.0.15, and what the keyboard made of them. */
    private val zenSentences = listOf(
        "The quick brown fox jumps over the lazy dog" to "Thrbwuiic broke fox jumps over the lazy dog",
        "The quick brown fox jumps over the lazy dog." to "threw ioc broke fox jumps ocet rage Lady dog",
        "Pack my box with five dozen liquor jugs" to "Pack my box djrh five dozen liquid jugs",
        "How razorback-jumping frogs can level six piqued gymnasts." to "How a razodbsck jumping drops can level six piqued gymnasts",
        "Jackdaws love my big sphinx of quartz." to "Jackdaws love my big sojimx of quartz",
        "The five boxing wizards jump quickly." to "The for boxing wizards jumonwuijcky",
        // 1.0.16. The place name is a made-up one; the real one came out as a far-off word.
        "The quick brown fox jumps over the lazy dog near the old barn." to "Thebwuick broke fox jumps ocet the lazy dog meaenrgr old barn",
        "Meet me at the airport at nine tomorrow morning" to "Meet me at the airport at nine tomorrow morning",
        "The meeting starts at nine in the morning" to "The meeting starts at none in the kormkf",
        "I will call you when I land in Kelvaro tonight." to "I will csll you when I land in (a far-off word) to ighg",
        "The weather looks good for flying this afternoon." to "The weather looks good for fkhjf this afyedbikn",
        "Can you pick up some coffee and bread on the way home?" to "Can hit optic up some bread in FBS sat gond",
        "Thanks for your help, I really appreciate it." to "Thanks for the hell I really appreciate it",
        "Let me know if you need anything else from me." to "Letvne know if you need she ibf else from me",
    )

    @Test fun zensSentencesComeOutAsTypedWhenEverySpaceTapDrifts() {
        val failures = mutableListOf<String>()
        for ((index, pair) in zenSentences.withIndex()) {
            val (sentence, broken) = pair
            // The letters are tapped on the key centres, so only the space taps can go wrong.
            // The hyphen is on the symbols layer and is typed as a space; the final period is left out.
            // Commas and the question mark are on the symbols layer too and are left out.
            val typed = sentence.lowercase().replace('-', ' ').replace(",", "").removeSuffix(".").removeSuffix("?")
            ShadowInputMethodService.reset()
            val info = android.view.inputmethod.EditorInfo()
            info.inputType = android.text.InputType.TYPE_CLASS_TEXT
            latinIME.mHandler.onStartInput(info, false)
            latinIME.mHandler.onStartInputView(info, true)
            ShadowLooper.idleMainLooper()
            switcher.reloadMainKeyboard()
            var spaces = 0
            for (ch in typed) {
                if (ch == ' ') {
                    val (dx, dy) = drifts[(index + spaces) % drifts.size]
                    advance(if (spaces % 2 == 0) 700L else 160L) // after a pause, and typing fast
                    tap(Constants.CODE_SPACE, dx, dy)
                    spaces++
                } else tap(ch.code)
            }
            val got = ShadowInputMethodService.text
            println("ZEN '$sentence' -> '$got'")
            // The pronoun "i" is capitalised on commit when the dictionary library is loaded; either form is fine here.
            val pronoun = { text: String -> text.split(' ').joinToString(" ") { if (it == "I") "i" else it } }
            if (pronoun(got) != typed) failures += "'$sentence' came out '$got' (on the phone: '$broken')"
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
