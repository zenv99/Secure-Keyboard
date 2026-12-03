// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.text.InputType
import android.view.inputmethod.EditorInfo
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Zen (test 1.0.26): in the X app the big key stayed the mic after dictating and never became Send.
 *
 * The cause was the package rule that kept the mic in "com.twitter.android" boxes with no action.
 * The face must follow the field like it does on iOS: mic while empty, Send as soon as there is text
 * (typed or dictated), mic again once the field is cleared. Every field here carries the real package
 * name, which the older send-button tests left out.
 */
@RunWith(StallGuardRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowKeyboardSwitcher::class,
    ShadowFacilitator2::class,
])
class XFieldSendKeyTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)

    private val noEnter = EditorInfo.IME_FLAG_NO_ENTER_ACTION
    private val noExtract = EditorInfo.IME_FLAG_NO_EXTRACT_UI
    private val multiline = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    private val singleLine = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

    private class Variant(val name: String, val pkg: String, val options: Int, val inputType: Int)

    private fun variants() = listOf(
        Variant("X DM, declared send, multiline", X, EditorInfo.IME_ACTION_SEND or noExtract, multiline),
        Variant("X DM, declared send, no-enter flag", X, EditorInfo.IME_ACTION_SEND or noEnter or noExtract, multiline),
        Variant("X DM, declared send, single line", X, EditorInfo.IME_ACTION_SEND or noExtract, singleLine),
        Variant("X compose, no action, multiline, no-enter", X, EditorInfo.IME_ACTION_UNSPECIFIED or noEnter or noExtract, multiline),
        Variant("X reply, action none, multiline, no-enter", X, EditorInfo.IME_ACTION_NONE or noEnter or noExtract, multiline),
        Variant("X compose, no action, single line", X, EditorInfo.IME_ACTION_UNSPECIFIED or noExtract, singleLine),
        Variant("WhatsApp", "com.whatsapp", EditorInfo.IME_ACTION_SEND or noEnter or noExtract, multiline),
        Variant("Messages", "com.google.android.apps.messaging", EditorInfo.IME_ACTION_SEND, multiline),
    )

    @BeforeTest fun reset() {
        LatinIME.hideRequestsForTest = 0
        LatinIME.hideWindowsForTest = 0
        ShadowInputMethodService.reset()
    }

    @Test fun anEmptyFieldIsTheMicInEveryVariant() {
        for (v in variants()) {
            reset()
            start(v)
            assertEquals(false, LatinIME.voiceKeyIsSendForTest, v.name)
        }
    }

    @Test fun typedTextMakesSendAndClearingBringsTheMicBack() {
        for (v in variants()) {
            reset()
            start(v)
            type("hello")
            assertEquals(true, LatinIME.voiceKeyIsSendForTest, "typed: ${v.name}")
            clear()
            assertEquals("", ShadowInputMethodService.text, v.name)
            assertEquals(false, LatinIME.voiceKeyIsSendForTest, "cleared: ${v.name}")
        }
    }

    @Test fun dictatedTextMakesSendAndClearingBringsTheMicBack() {
        for (v in variants()) {
            reset()
            start(v)
            latinIME.onDictatedText("hello there")
            latinIME.onDictationSessionFinished(true)
            assertEquals(true, LatinIME.voiceKeyIsSendForTest, "dictated: ${v.name}")
            // A second hold appends and the key is still Send.
            latinIME.onDictatedText("again")
            latinIME.onDictationSessionFinished(true)
            assertEquals(true, LatinIME.voiceKeyIsSendForTest, "dictated twice: ${v.name}")
            clear()
            assertEquals("", ShadowInputMethodService.text, v.name)
            assertEquals(false, LatinIME.voiceKeyIsSendForTest, "cleared: ${v.name}")
        }
    }

    @Test fun typedThenDictatedKeepsSend() {
        for (v in variants()) {
            reset()
            start(v)
            type("hi")
            latinIME.onDictatedText("and more")
            latinIME.onDictationSessionFinished(true)
            assertEquals(true, LatinIME.voiceKeyIsSendForTest, v.name)
        }
    }

    @Test fun anEditorThatDropsTheSelectionStillShowsSendAfterDictation() {
        // Compose text fields can be slow to report. The key must not wait for a selection update.
        for (v in variants()) {
            reset()
            ShadowInputMethodService.cursorReadsReturnNull = true
            start(v)
            latinIME.onDictatedText("hello")
            latinIME.onDictationSessionFinished(true)
            assertEquals(true, LatinIME.voiceKeyIsSendForTest, v.name)
            ShadowInputMethodService.cursorReadsReturnNull = false
        }
    }

    @Test fun aMailBodyStillKeepsTheMicWhateverIsTypedOrDictated() {
        // The mail apps have no send action at all. Only the app's own button sends.
        val body = Variant("Gmail body", "com.google.android.gm", EditorInfo.IME_ACTION_NONE or noEnter or noExtract, multiline)
        start(body)
        type("hello")
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
        latinIME.onDictatedText("more words")
        latinIME.onDictationSessionFinished(true)
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
    }

    private fun start(v: Variant) {
        ShadowInputMethodService.currentInputType = v.inputType
        ShadowInputMethodService.currentImeOptions = v.options
        ShadowInputMethodService.currentPackageName = v.pkg
        val info = EditorInfo()
        info.packageName = v.pkg
        info.inputType = v.inputType
        info.imeOptions = v.options
        info.initialSelStart = 0
        info.initialSelEnd = 0
        latinIME.mHandler.onStartInput(info, false)
        latinIME.mHandler.onStartInputView(info, true)
        ShadowLooper.idleMainLooper()
    }

    private fun type(word: String) {
        for (ch in word) {
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(ch.code))
            ShadowLooper.idleMainLooper()
        }
    }

    private fun clear() {
        repeat(ShadowInputMethodService.text.length + 2) {
            if (ShadowInputMethodService.text.isEmpty()) return@repeat
            latinIME.onEvent(Event.createSoftwareKeypressEvent(
                KeyCode.DELETE, 0, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false,
            ))
            ShadowLooper.idleMainLooper()
        }
    }

    private companion object {
        const val X = "com.twitter.android"
    }
}
