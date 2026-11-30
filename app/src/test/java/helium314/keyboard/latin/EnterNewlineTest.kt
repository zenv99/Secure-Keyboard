// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.inputlogic.EnterKeyAction
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Enter adds a new line in every box; the box's own action (Send, Go, Search, Next, Done)
 * is on a long press. A one-line box cannot hold a new line, so a tap there says "hold".
 */
@RunWith(StallGuardRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowKeyboardSwitcher::class,
    // Same shadows as InputLogicTest, which runs next in the same Robolectric sandbox: a Handler
    // (QueuedWork's) built here without ShadowHandler made every InputLogicTest prefs apply() fail.
    ShadowHandler::class,
    ShadowFacilitator2::class,
])
class EnterNewlineTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)

    @BeforeTest fun reset() {
        ShadowInputMethodService.reset()
        LatinIME.enterHintForTest = null
        setNewlineMode(true)
    }

    @AfterTest fun restore() = setNewlineMode(Defaults.PREF_ENTER_INSERTS_NEWLINE)

    @Test fun onByDefault() {
        assertTrue(Defaults.PREF_ENTER_INSERTS_NEWLINE)
    }

    @Test fun chatSendFieldTapIsANewLineAndLongPressSends() {
        startField(EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chatInput())
        type("hello")
        tapEnter()
        assertEquals("hello\n", ShadowInputMethodService.text)
        assertNull(ShadowInputMethodService.lastEditorAction)
        longPressAction()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
    }

    @Test fun sendWithoutTheNoEnterFlagIsAlsoANewLine() {
        startField(EditorInfo.IME_ACTION_SEND, chatInput())
        type("hi")
        tapEnter()
        assertEquals("hi\n", ShadowInputMethodService.text)
        assertNull(ShadowInputMethodService.lastEditorAction)
    }

    @Test fun urlBarTapSaysHoldAndLongPressGoes() {
        startField(EditorInfo.IME_ACTION_GO, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        type("example.com")
        tapEnter()
        assertEquals("example.com", ShadowInputMethodService.text)
        assertNull(ShadowInputMethodService.lastEditorAction)
        assertEquals("Hold Enter for Go", LatinIME.enterHintForTest)
        longPressAction()
        assertEquals(EditorInfo.IME_ACTION_GO, ShadowInputMethodService.lastEditorAction)
    }

    @Test fun searchBoxTapSaysHoldAndLongPressSearches() {
        startField(EditorInfo.IME_ACTION_SEARCH, InputType.TYPE_CLASS_TEXT)
        type("kittens")
        tapEnter()
        assertEquals("kittens", ShadowInputMethodService.text)
        assertNull(ShadowInputMethodService.lastEditorAction)
        assertEquals("Hold Enter for Search", LatinIME.enterHintForTest)
        longPressAction()
        assertEquals(EditorInfo.IME_ACTION_SEARCH, ShadowInputMethodService.lastEditorAction)
    }

    @Test fun formNextThenDone() {
        startField(EditorInfo.IME_ACTION_NEXT, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME)
        type("Ada")
        tapEnter()
        assertEquals("Hold Enter for Next", LatinIME.enterHintForTest)
        assertNull(ShadowInputMethodService.lastEditorAction)
        longPressAction()
        assertEquals(EditorInfo.IME_ACTION_NEXT, ShadowInputMethodService.lastEditorAction)

        ShadowInputMethodService.reset()
        LatinIME.enterHintForTest = null
        startField(EditorInfo.IME_ACTION_DONE, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        type("notes")
        tapEnter()
        assertEquals("notes\n", ShadowInputMethodService.text)
        assertNull(LatinIME.enterHintForTest)
        longPressAction()
        assertEquals(EditorInfo.IME_ACTION_DONE, ShadowInputMethodService.lastEditorAction)
    }

    @Test fun aBoxWithNoActionStillGetsANewLineAndLongPressDoesNothing() {
        startField(EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chatInput())
        type("a")
        tapEnter()
        assertEquals("a\n", ShadowInputMethodService.text)
        longPressAction()
        assertNull(ShadowInputMethodService.lastEditorAction)
    }

    @Test fun settingOffKeepsTheOldTapAction() {
        setNewlineMode(false)
        startField(EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chatInput())
        type("hello")
        tapEnter()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
        assertFalse(ShadowInputMethodService.text.endsWith("\n"))
    }

    @Test fun tapRules() {
        val url = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        assertEquals(EnterKeyAction.NEWLINE, EnterKeyAction.tapAction(true, chatInput(), EditorInfo.IME_ACTION_SEND, 0, false))
        assertEquals(EnterKeyAction.HINT, EnterKeyAction.tapAction(true, url, EditorInfo.IME_ACTION_GO, 0, false))
        assertEquals(EnterKeyAction.HINT, EnterKeyAction.tapAction(true, InputType.TYPE_CLASS_NUMBER, EditorInfo.IME_ACTION_DONE, 0, false))
        // Raw key boxes (terminals) take the Enter key.
        assertEquals(EnterKeyAction.NEWLINE, EnterKeyAction.tapAction(true, InputType.TYPE_NULL, EditorInfo.IME_ACTION_GO, 0, false))
        assertEquals(EditorInfo.IME_ACTION_GO, EnterKeyAction.tapAction(false, url, EditorInfo.IME_ACTION_GO, 0, false))
        assertEquals(EnterKeyAction.NEWLINE, EnterKeyAction.tapAction(true, url, EditorInfo.IME_ACTION_NONE, 0, false))
    }

    private fun setNewlineMode(on: Boolean) {
        latinIME.prefs().edit { putBoolean(Settings.PREF_ENTER_INSERTS_NEWLINE, on) }
        Settings.getInstance().loadSettings(latinIME)
    }

    private fun startField(imeOptions: Int, inputType: Int) {
        ShadowInputMethodService.currentInputType = inputType
        ShadowInputMethodService.currentImeOptions = imeOptions
        val info = EditorInfo()
        info.inputType = inputType
        info.imeOptions = imeOptions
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

    private fun tapEnter() {
        latinIME.mKeyboardActionListener.onCodeInput(Constants.CODE_ENTER, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
        ShadowLooper.idleMainLooper()
    }

    private fun longPressAction() {
        latinIME.mKeyboardActionListener.onCodeInput(KeyCode.FIELD_ACTION, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
        ShadowLooper.idleMainLooper()
    }

    private fun chatInput() =
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
}
