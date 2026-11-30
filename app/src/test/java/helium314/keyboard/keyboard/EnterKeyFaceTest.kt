// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.text.InputType
import android.view.View.MeasureSpec
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.accessibility.KeyCodeDescriptionMapper
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Enter shows a return arrow in every box; its long press is the box's own action. */
@RunWith(StallGuardRunner::class)
@Config(shadows = [ShadowInputMethodService::class], qualifiers = "w360dp-h780dp-xhdpi")
class EnterKeyFaceTest {
    private val latinIME: LatinIME = Robolectric.setupService(LatinIME::class.java)

    @AfterTest fun restore() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_ENTER_INSERTS_NEWLINE, Defaults.PREF_ENTER_INSERTS_NEWLINE) }
        Settings.getInstance().loadSettings(latinIME)
        ShadowInputMethodService.reset()
    }

    private fun enterKey(imeOptions: Int, inputType: Int, newline: Boolean = true): Pair<Key, Keyboard> {
        latinIME.prefs().edit { putBoolean(Settings.PREF_ENTER_INSERTS_NEWLINE, newline) }
        Settings.getInstance().loadSettings(latinIME)
        ShadowInputMethodService.currentImeOptions = imeOptions
        ShadowInputMethodService.currentInputType = inputType
        val switcher = KeyboardSwitcher.getInstance()
        switcher.onCreateInputView(latinIME, true)
        switcher.reloadMainKeyboard()
        val view = switcher.mainKeyboardView!!
        view.measure(
            MeasureSpec.makeMeasureSpec(720, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(560, MeasureSpec.EXACTLY),
        )
        val keyboard = view.keyboard!!
        return assertNotNull(keyboard.getKey(Constants.CODE_ENTER), "no enter key") to keyboard
    }

    private val chat = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE

    @Test fun everyActionShowsTheReturnArrowAndHoldsTheAction() {
        val cases = listOf(
            EditorInfo.IME_ACTION_SEND to KeyboardIconsSet.NAME_SEND_KEY,
            EditorInfo.IME_ACTION_GO to KeyboardIconsSet.NAME_GO_KEY,
            EditorInfo.IME_ACTION_SEARCH to KeyboardIconsSet.NAME_SEARCH_KEY,
            EditorInfo.IME_ACTION_NEXT to KeyboardIconsSet.NAME_NEXT_KEY,
            EditorInfo.IME_ACTION_DONE to KeyboardIconsSet.NAME_DONE_KEY,
        )
        for ((action, icon) in cases) {
            val (enter, keyboard) = enterKey(action, chat)
            assertEquals("enter_key", enter.iconName, "action $action shows the return arrow")
            val popups = assertNotNull(enter.popupKeys, "action $action has a long press")
            assertEquals(1, popups.size, "action $action: only the field action on the long press")
            assertEquals(KeyCode.FIELD_ACTION, popups[0].mCode)
            assertEquals(icon, popups[0].mIconName)
            assertEquals("Return", KeyCodeDescriptionMapper.instance.getDescriptionForKey(latinIME, keyboard, enter, false))
        }
    }

    @Test fun noEnterActionFlagStillShowsTheArrowAndHoldsSend() {
        val (enter, _) = enterKey(EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chat)
        assertEquals("enter_key", enter.iconName)
        assertEquals(KeyCode.FIELD_ACTION, enter.popupKeys!!.single().mCode)
    }

    @Test fun settingOffShowsTheActionAgain() {
        val (enter, _) = enterKey(EditorInfo.IME_ACTION_SEND, chat, newline = false)
        assertEquals(KeyboardIconsSet.NAME_SEND_KEY, enter.iconName)
        assert(enter.popupKeys?.none { it.mCode == KeyCode.FIELD_ACTION } != false)
    }
}
