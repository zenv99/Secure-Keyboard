// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodSubtype
import com.android.inputmethod.keyboard.ProximityInfo
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.Key.KeyParams
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyDetector
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardId
import helium314.keyboard.keyboard.KeyboardMode
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.internal.KeySpecParser.KeySpecParserError
import helium314.keyboard.keyboard.internal.KeyboardBuilder
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.keyboard.internal.PopupKeySpec
import helium314.keyboard.keyboard.internal.TouchPositionCorrection
import helium314.keyboard.keyboard.internal.UniqueKeysCache
import helium314.keyboard.keyboard.internal.keyboard_parser.LayoutParser
import helium314.keyboard.keyboard.internal.keyboard_parser.LocaleKeyboardInfos
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.utils.LayoutUtilsCustom
import helium314.keyboard.latin.utils.POPUP_KEYS_LAYOUT
import helium314.keyboard.latin.utils.SubtypeUtilsAdditional
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(StallGuardRunner::class)
@Config(shadows = [
    ShadowInputMethodManager2::class,
    ShadowProximityInfo::class,
])
class ParserTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val params = KeyboardParams()

    init {
        ShadowLog.setupLogging()
        ShadowLog.stream = System.out
        params.mId = KeyboardLayoutSet.getFakeKeyboardId(KeyboardElement.ALPHABET)
        params.mPopupKeyOrder.add(POPUP_KEYS_LAYOUT)
        params.mPopupKeyHintOrder.add(POPUP_KEYS_LAYOUT)
        LocaleKeyboardInfos.addLocaleKeyTextsToParams(latinIME, params, LocaleKeyboardInfos.POPUP_KEYS_NORMAL)
    }

    @Test fun simpleParser() {
        val layoutStrings = listOf(
"""
a
b
c

d
e
f
""", // normal
"""
a
b
c

d
e
f
""", // spaces in the empty line
"""
a
b
c

d
e
f
""".replace("\n", "\r\n"), // windows file endings
"""
a
b
c


d
e
f

""", // too many newlines
"""
a
b x
c v

d
e
f
""", // spaces in the end
"""
a
b
c

d
e
f""", // no newline at the end
        )
        val wantedKeyLabels = listOf(listOf("a", "b", "c"), listOf("d", "e", "f"))
        layoutStrings.forEach { layout ->
            val keyLabels = LayoutParser.parseSimpleString(layout)
                .map { row -> row.map { it.toKeyParams(params).mLabel } }
            assertEquals(wantedKeyLabels, keyLabels)
        }
    }

    @Test fun simpleKey() {
        assertIsExpected("""[[{ "$": "auto_text_key" "label": "a" }]]""", Expected('a'.code, "a"))
        assertIsExpected("""[[{ "$": "text_key" "label": "a" }]]""", Expected('a'.code, "a"))
        assertIsExpected("""[[{ "label": "a" }]]""", Expected('a'.code, "a"))
    }

    @Test fun labelAndExplicitCode() {
        assertIsExpected("""[[{ "$": "text_key" "label": "a", "code": 98 }]]""", Expected('b'.code, "a"))
    }

    @Test fun labelAndImplicitCode() {
        assertIsExpected("""[[{ "$": "text_key" "label": "a|b" }]]""", Expected('b'.code, "a"))
    }

    @Test fun labelAndImplicitText() {
        assertIsExpected("""[[{ "$": "text_key" "label": "a|bb" }]]""", Expected(KeyCode.MULTIPLE_CODE_POINTS, "a", text = "bb"))
        assertIsExpected("""[[{ "$": "text_key" "label": "a|" }]]""", Expected(KeyCode.MULTIPLE_CODE_POINTS, "a", text = ""))
    }

    @Test fun labelAndImplicitAndExplicitCode() { // explicit code overrides implicit code
        assertIsExpected("""[[{ "code": 32, "label": "a|b" }]]""", Expected(' '.code, "a"))
        assertIsExpected("""[[{ "code": 32, "label": "a|!code/key_delete" }]]""", Expected(' '.code, "a"))
        assertIsExpected("""[[{ "code": 32, "label": "a|!code/-1" }]]""", Expected(' '.code, "a"))
        assertIsExpected("""[[{ "code": -1, "label": "a|!code/key_delete" }]]""", Expected(KeyCode.CTRL, "a"))
        assertIsExpected("""[[{ "code": 32, "label": "a|bb" }]]""", Expected(' '.code, "a"))
        assertIsExpected("""[[{ "code": 32, "label": "a|bb", "popup": { "main": { "code": 32, "label": "!icon/undo|!code/key_delete" } } }]]""", Expected(' '.code, "a", popups = listOf(null to ' '.code)))
        assertIsExpected("""[[{ "code": 32, "label": "a|bb", "popup": { "main": { "code": -1, "label": "!icon/undo|!code/key_delete" } } }]]""", Expected(' '.code, "a", popups = listOf(null to KeyCode.CTRL)))
        assertIsExpected("""[[{ "code": 32, "label": "a|bb", "popup": { "main": { "code": 32, "label": "a|!code/key_delete" } } }]]""", Expected(' '.code, "a", popups = listOf("a" to ' '.code)))
        assertIsExpected("""[[{ "code": 32, "label": "a|bb", "popup": { "main": { "code": -1, "label": "a|!code/key_delete" } } }]]""", Expected(' '.code, "a", popups = listOf("a" to KeyCode.CTRL)))
    }

    @Test fun keyWithIconAndExplicitCode() {
        assertIsExpected("""[[{ "label": "!icon/clipboard", "code": 55 }]]""", Expected(55, icon = "clipboard"))
        assertIsExpected("""[[{ "label": "!icon/clipboard", "code": -1 }]]""", Expected(KeyCode.CTRL, icon = "clipboard"))
    }

    @Test fun keyWithIconAndImplicitCode() {
        assertIsExpected("""[[{ "label": "!icon/clipboard_action_key|!code/key_clipboard" }]]""", Expected(KeyCode.CLIPBOARD, icon = "clipboard_action_key"))
        assertIsExpected("""[[{ "label": "!icon/clipboard_action_key|!code/key_clipboard", "popup": { "main": { "label": "!icon/undo|!code/key_delete" } } }]]""", Expected(KeyCode.CLIPBOARD, icon = "clipboard_action_key", popups = listOf(null to KeyCode.DELETE)))
    }

    @Test fun popupKeyWithIconAndExplicitCode() {
        assertIsExpected("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key", "code": 32 }
      ]
    } }]]""", Expected('a'.code, "a", popups = listOf(null to ' '.code)))
    }

    @Test fun popupKeyWithIconAndExplicitAndImplicitCode() {
        assertIsExpected("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key|", "code": 32 }
      ]
    } }]]""", Expected('a'.code, "a", popups = listOf(null to ' '.code)))
        assertIsExpected("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key|abc", "code": 32 }
      ]
    } }]]""", Expected('a'.code, "a", popups = listOf(null to ' '.code)))
    }

    @Test fun labelAndImplicitCodeForPopup() {
        assertIsExpected("""[[{ "$": "text_key" "label": "a|b", "popup": { "main": { "label": "b|a" } } }]]""", Expected('b'.code, "a", popups = listOf("b" to 'a'.code)))
        assertIsExpected("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key|" }
      ]
    } }]]""", Expected('a'.code, "a",
            popups = listOf(null to KeyCode.MULTIPLE_CODE_POINTS))
        )
    }

    @Test fun `| works`() {
        assertIsExpected("""[[{ "label": "|", "popup": { "main": { "label": "|" } } }]]""", Expected('|'.code, "|", popups = listOf("|" to '|'.code)))
    }

    @Test fun currencyKey() {
        assertIsExpected("""[[{ "label": "$$$" }]]""", Expected('$'.code, "$", popups = listOf("£", "¢", "€", "¥", "₱").map { it to it.first().code }))
    }

    @Test fun currencyKeyWithOtherCurrencyCode() {
        assertIsExpected("""[[{ "label": "$$$", code: -805 }]]""", Expected('¥'.code, "$", popups = listOf("£", "¢", "€", "¥", "₱").map { it to it.first().code }))
    }

    @Test fun currencyPopup() {
        assertIsExpected("""[[{ "label": "p", "popup": { "main": { "label": "$$$" } } }]]""", Expected('p'.code, "p", null, null, listOf("$" to '$'.code)))
        assertIsExpected("""[[{ "label": "p", "popup": { "main": { "label": "a", "code": -804 } } }]]""", Expected('p'.code, "p", null, null, listOf("a" to '€'.code)))
        assertIsExpected("""[[{ "label": "p", "popup": { "main": { "label": "!icon/clipboard_action_key", "code": -804 } } }]]""", Expected('p'.code, "p", null, null, listOf(null to '€'.code)))
    }

    @Test fun weirdCurrencyKey() {
        assertIsExpected("""[[{ "code": -801, "label": "currency_slot_1", "popup": {
      "main": { "code": -802, "label": "currency_slot_2" },
      "relevant": [
        { "code": -806, "label": "currency_slot_6" },
        { "code": -803, "label": "currency_slot_3" },
        { "code": -804, "label": "currency_slot_4" },
        { "code": -805, "label": "currency_slot_5" },
        { "code": -804, "label": "$$$4" }
      ]
    } }]]""", Expected('$'.code, "$", popups = listOf("£" to '£'.code, "₱" to '₱'.code, "¢" to '¢'.code, "€" to '€'.code, "¥" to '¥'.code, "¥" to '€'.code)))
    }

    @Test fun caseSelector() {
        assertIsExpected("""[[{ "$": "case_selector",
      "lower": { "code":  105, "label": "i" },
      "upper": { "code":  304, "label": "İ" }
    }]]""", Expected(105, "i"))
    }

    @Test fun caseSelectorWithPopup() {
        assertIsExpected("""[[{ "$": "case_selector",
      "lower": { "code":   59, "label": ";", "popup": {
        "relevant": [
          { "code":   58, "label": ":" }
        ]
      } },
      "upper": { "code":   58, "label": ":", "popup": {
        "relevant": [
          { "code":   59, "label": ";" }
        ]
      } }
    }]]""", Expected(';'.code, ";", popups = listOf(":").map { it to it.first().code }))
    }

    @Test fun shiftSelector() {
        assertIsExpected("""[[{ "$": "shift_state_selector",
      "shiftedManual": { "code":   62, "label": ">", "popup": {
        "relevant": [
          { "code":   46, "label": "." }
        ]
      } },
      "default": { "code":   46, "label": ".", "popup": {
        "relevant": [
          { "code":   62, "label": ">" }
        ]
      } }
    }]]""", Expected('.'.code, ".", popups = listOf(">").map { it to it.first().code }))
    }

    @Test fun nestedSelectors() {
        assertIsExpected("""[[{ "$": "shift_state_selector",
      "shiftedManual": { "code":   34, "label": "\"", "popup": {
        "relevant": [
          { "code":   33, "label": "!" },
          { "code":   39, "label": "'"}
        ]
      } },
      "default": { "$": "variation_selector",
        "email":   { "code":   64, "label": "@" },
        "uri":     { "code":   47, "label": "/" },
        "default": { "code":   39, "label": "'", "popup": {
          "relevant": [
            { "code":   33, "label": "!" },
            { "code":   34, "label": "\"" }
          ]
        } }
      }
    }]]""", Expected('\''.code, "'", popups = listOf("!", "\"").map { it to it.first().code }))
    }

    @Test fun layoutDirectionSelector() {
        assertIsExpected("""[[{ "$": "layout_direction_selector",
      "ltr": { "code":   40, "label": "(", "popup": {
        "main": { "code":   60, "label": "<" },
        "relevant": [
          { "code":   91, "label": "[" },
          { "code":  123, "label": "{" }
        ]
      } },
      "rtl": { "code":   41, "label": "(", "popup": {
        "main": { "code":   62, "label": "<" },
        "relevant": [
          { "code":   93, "label": "[" },
          { "code":  125, "label": "{" }
        ]
      } }
    }]]""", Expected('('.code, "(", popups = listOf("<", "[", "{").map { it to it.first().code }))
    }

    @Test fun autoMultiTextKey() {
        assertIsExpected("""[[{ "label": "্র" }]]""", Expected(KeyCode.MULTIPLE_CODE_POINTS, "্র", text = "্র"))
    }

    @Test fun multiTextKey() { // pointless without codepoints!
        assertIsExpected("""[[{ "$": "multi_text_key", "codePoints": [2509, 2480], "label": "্র" }]]""", Expected(KeyCode.MULTIPLE_CODE_POINTS, "্র", text = "্র"))
        assertIsExpected("""[[{ "$": "multi_text_key", "codePoints": [2509, 2480], "label": "x" }]]""", Expected(KeyCode.MULTIPLE_CODE_POINTS, "x", text = "্র"))
    }

    @Test fun negativeCode() {
        assertIsExpected("""[[{ "code":   -7, "label": "delete" }]]""", Expected(-7, icon = "delete_key", background = Key.BACKGROUND_TYPE_FUNCTIONAL))
    }

    @Test fun keyWithType() {
        assertIsExpected("""[[{ "code":   57, "label": "9", "type": "numeric" }]]""", Expected(57, "9"))
        assertIsExpected("""[[{ "code":   -7, "label": "delete", "type": "enter_editing" }]]""", Expected(-7, icon = "delete_key", background = Key.BACKGROUND_TYPE_ACTION))
        // -207 gets translated to -202 in Int.toKeyEventCode and view_phone2 to symbol
        assertIsExpected("""[[{ "code": -207, "label": "view_phone2", "type": "system_gui" }]]""", Expected(-202, "!?#", background = Key.BACKGROUND_TYPE_FUNCTIONAL))
    }

    @Test fun spaceKey() {
        assertIsExpected("""[[{ "code":   32, "label": "space" }]]""", Expected(32, icon = "space_key", background = Key.BACKGROUND_TYPE_SPACEBAR))
    }

    @Test fun emojiKey() {
        assertIsExpected("""[[{ "label": "emoji" }]]""", Expected(KeyCode.EMOJI, icon = "emoji", background = Key.BACKGROUND_TYPE_FUNCTIONAL))
    }

    @Test fun invalidKeys() {
        assertFailsWith<KeySpecParserError> {
            LayoutParser.parseJsonString("""[[{ "label": "!icon/clipboard_action_key" }]]""")
                .map { row -> row.mapNotNull { it.compute(params)?.toKeyParams(params) } }
        }
    }

    @Test fun removeRedundantPopupKeys() {
        val keyParams = LayoutParser.parseJsonString("""[[{"label": "k"}, { "label": "w", "popup": {
          "relevant": [{ "label": "!hasLabels!" }, { "label": "k" }, { "label": "m" }]
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params)?.toKeyParams(params) } }
        keyParams[1].mAbsoluteWidth = 1f
        keyParams[1].mAbsoluteHeight = 1f
        val key = keyParams[1].createKey()
        assertEquals(null, key.hintLabel)
        assertEquals(2, key.popupKeys?.size)
        val lettersOnBaseLayout = PopupKeySpec.LettersOnBaseLayout()
        lettersOnBaseLayout.addLetter(keyParams[0])
        val keyWithoutRedundantPopups = Key.removeRedundantPopupKeys(key, lettersOnBaseLayout)
        assertEquals(1, keyWithoutRedundantPopups.popupKeys?.size)
        assertEquals(null, keyWithoutRedundantPopups.hintLabel)
    }

    @Test fun popupWithCodeAndLabel() {
        val key = LayoutParser.parseJsonString("""[[{ "label": "w", "popup": {
          "main": { "code":   55, "label": "!" }
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals("!", key.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals('7'.code, key.toKeyParams(params).mPopupKeys?.first()?.mCode)
        assertEquals("!", key.toKeyParams(params).mHintLabel)
    }

    @Test fun popupWithCodeAndIcon() {
        val key = LayoutParser.parseJsonString("""[[{ "label": "w", "popup": {
          "main": { "code":   55, "label": "!icon/clipboard_action_key" }
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals("clipboard_action_key", key.toKeyParams(params).mPopupKeys?.first()?.mIconName)
        assertEquals('7'.code, key.toKeyParams(params).mPopupKeys?.first()?.mCode)
    }

    @Test fun popupToolbarKey() {
        val key = LayoutParser.parseJsonString("""[[{ "label": "x", "popup": {
          "main": { "label": "undo" }
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals("undo", key.toKeyParams(params).mPopupKeys?.first()?.mIconName)
        assertEquals(KeyCode.UNDO, key.toKeyParams(params).mPopupKeys?.first()?.mCode)
        assertEquals("undo", key.toKeyParams(params).mHintIconName)
    }

    @Test fun popupKeyWithIconAndImplicitText() {
        val key = LayoutParser.parseJsonString("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key|aa" }
      ]
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals("go_key", key.toKeyParams(params).mPopupKeys?.first()?.mIconName)
        assertEquals(KeyCode.MULTIPLE_CODE_POINTS, key.toKeyParams(params).mPopupKeys?.first()?.mCode)
        assertEquals("aa", key.toKeyParams(params).mPopupKeys?.first()?.mOutputText)
        assertEquals("go_key", key.toKeyParams(params).mHintIconName)

        val key2 = LayoutParser.parseJsonString("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key|" }
      ]
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key2.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals("go_key", key2.toKeyParams(params).mPopupKeys?.first()?.mIconName)
        assertEquals(KeyCode.MULTIPLE_CODE_POINTS, key2.toKeyParams(params).mPopupKeys?.first()?.mCode)
        assertEquals("", key2.toKeyParams(params).mPopupKeys?.first()?.mOutputText)
    }

    // output text is null here, maybe should be changed?
    @Test fun popupKeyWithIconAndCodeAndImplicitText() {
        val key = LayoutParser.parseJsonString("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key|", "code": 55 }
      ]
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals("go_key", key.toKeyParams(params).mPopupKeys?.first()?.mIconName)
        assertEquals(55, key.toKeyParams(params).mPopupKeys?.first()?.mCode)
        assertEquals(null, key.toKeyParams(params).mPopupKeys?.first()?.mOutputText)

        val key2 = LayoutParser.parseJsonString("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key|a", "code": 55 }
      ]
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key2.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals("go_key", key2.toKeyParams(params).mPopupKeys?.first()?.mIconName)
        assertEquals(55, key2.toKeyParams(params).mPopupKeys?.first()?.mCode)
        assertEquals(null, key2.toKeyParams(params).mPopupKeys?.first()?.mOutputText)

        val key3 = LayoutParser.parseJsonString("""[[{ "label": "a", "popup": { "relevant": [
       { "label": "!icon/go_key|aa", "code": 55 }
      ]
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key3.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals("go_key", key3.toKeyParams(params).mPopupKeys?.first()?.mIconName)
        assertEquals(55, key3.toKeyParams(params).mPopupKeys?.first()?.mCode)
        assertEquals(null, key3.toKeyParams(params).mPopupKeys?.first()?.mOutputText)
    }

    @Test fun invalidPopupKeys() {
        assertFailsWith<KeySpecParserError> {
            LayoutParser.parseJsonString("""[[{ "label": "a", "popup": {
          "main": { "label": "!icon/clipboard_action_key" }
    } }]]""").map { row -> row.mapNotNull { it.compute(params)?.toKeyParams(params) } }
        }
    }

    @Test fun popupSymbolAlpha() {
        val key = LayoutParser.parseJsonString("""[[{ "label": "c", "popup": {
          "main": { "code":   -10001, "label": "x" }
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals("x", key.toKeyParams(params).mPopupKeys?.first()?.mLabel)
        assertEquals(-10001, key.toKeyParams(params).mPopupKeys?.first()?.mCode)
    }

    @Test fun canLoadKeyboard() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val (kb, keys) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET)
        assertEquals(kb.sortedKeys.size, keys.sumOf { it.size })
    }

    @Test fun `dvorak has 4 rows`() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "dvorak", true)
        val (_, keys) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET)
        assertEquals(keys.size, 4)
    }

    @Test fun `de_DE has extra keys`() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.GERMANY, "qwertz+", true)
        val (_, keys) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET)
        assertEquals(11, keys[0].size)
        assertEquals(11, keys[1].size)
        assertEquals(10, keys[2].size)
        val (_, keys2) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET_AUTOMATIC_SHIFTED)
        assertEquals(11, keys2[0].size)
        assertEquals(11, keys2[1].size)
        assertEquals(10, keys2[2].size)
    }

    @Test fun `popup key count does not depend on shift for (for simple layout)`() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val (kb, keys) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET)
        val (kb2, keys2) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET_AUTOMATIC_SHIFTED)
        assertEquals(kb.sortedKeys.size, kb2.sortedKeys.size)
        keys.forEachIndexed { i, kpList -> kpList.forEachIndexed { j, kp ->
            assertEquals(kp.mPopupKeys?.size, keys2[i][j].mPopupKeys?.size)
        } }
        kb.sortedKeys.forEachIndexed { index, key ->
            assertEquals(key.popupKeys?.size, kb2.sortedKeys[index].popupKeys?.size)
        }
    }

    @Test fun parseExistingLayouts() {
        val dir = File("src/main/assets/layouts")
        dir.walk().forEach {
            if (it.isDirectory) return@forEach
            val content = it.readText()
            val data = if (it.name.endsWith(".json"))
                LayoutParser.parseJsonString(content)
            else LayoutParser.parseSimpleString(content)
            data.flatten().forEach { key -> key.compute(params)?.toKeyParams(params) }
        }
    }

    @Test fun letterBottomRowIsNumbersSpacePeriodAndTheActionKey() {
        val editorInfo = EditorInfo()
        editorInfo.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val (_, keys) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET, emojiKey = true)
        val bottom = keys.last()
        val codes = bottom.map { it.mCode }
        assertFalse(codes.contains(KeyCode.EMOJI))
        val space = bottom.indexOfFirst { it.mCode == Constants.CODE_SPACE }
        assertTrue(space > 0)
        assertEquals(KeyCode.SYMBOL_ALPHA, bottom.first().mCode)
        val period = bottom[space + 1]
        assertEquals(".", period.mLabel)
        assertTrue((period.mPopupKeys?.size ?: 0) > 1)
        assertEquals(Constants.CODE_ENTER, bottom.last().mCode)
        val spaceWidth = bottom[space].mWidth.toFloat()
        var row = 0f
        for (key in bottom) row += key.mWidth
        assertTrue(spaceWidth > row * 0.45f)
    }

    @Test fun letterCentersWinAtPhoneSize() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val layoutParams = KeyboardLayoutSet.Params()
        KeyboardLayoutSet.Params::class.java.getDeclaredField("editorInfo").apply { isAccessible = true }.set(layoutParams, editorInfo)
        KeyboardLayoutSet.Params::class.java.getDeclaredField("subtype").apply { isAccessible = true }.set(layoutParams, RichInputMethodSubtype.get(subtype))
        KeyboardLayoutSet.Params::class.java.getDeclaredField("keyboardWidth").apply { isAccessible = true }.setInt(layoutParams, 1080)
        KeyboardLayoutSet.Params::class.java.getDeclaredField("keyboardHeight").apply { isAccessible = true }.setInt(layoutParams, 585)
        layoutParams.mode = KeyboardMode.TEXT
        val id = KeyboardId(KeyboardElement.ALPHABET, layoutParams)
        val builder = KeyboardBuilder(latinIME, KeyboardParams(UniqueKeysCache.NO_CACHE))
        builder.load(id)
        val keyboard = builder.build()
        fun winner(x: Int, y: Int): helium314.keyboard.keyboard.Key? {
            var best: helium314.keyboard.keyboard.Key? = null
            var bestDist = Int.MAX_VALUE
            for (key in keyboard.sortedKeys) {
                if (key.isSpacer || !key.hitBox.contains(x, y)) continue
                val distance = key.squaredDistanceToEdge(x, y)
                if (best == null || distance < bestDist || (distance == bestDist && key.code > best.code)) {
                    best = key
                    bestDist = distance
                }
            }
            return best
        }
        for (ch in 'a'..'z') {
            val key = keyboard.sortedKeys.first { it.label == ch.toString() }
            val cx = key.x + key.width / 2
            val cy = key.y + key.height / 2
            val hit = winner(cx, cy)
            assertEquals(ch.toString(), hit?.label, "$ch center hit ${hit?.label} box=${key.hitBox}")
            val nearest = keyboard.getNearestKeys(cx, cy)
            assertTrue(nearest.any { it.label == ch.toString() }, "$ch missing from ${nearest.map { it.label }}")
        }
    }

    /**
     * Zen (Nov 27): left-thumb taps on the bottom part of the keyboard typed a period. A thumb
     * lands below and to the right of where it aims. 200 such noisy taps aimed at z-m and the
     * left and middle of the space bar must never give a period; the period's own centre must.
     * The printed table shows where each aim went, to compare builds.
     */
    @Test fun leftThumbTapsNeverTypeAPeriod() {
        val editorInfo = EditorInfo()
        editorInfo.inputType = InputType.TYPE_CLASS_TEXT
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val (keyboard, _) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET)
        val detector = KeyDetector()
        detector.setKeyboard(keyboard, 0f, 0f)
        val space = keyboard.sortedKeys.first { it.code == Constants.CODE_SPACE }
        val period = keyboard.sortedKeys.first { it.code == Constants.CODE_PERIOD }
        val w = keyboard.mMostCommonKeyWidth
        val h = keyboard.mMostCommonKeyHeight
        val aims = "zxcvbnm".map { ch ->
            val k = keyboard.sortedKeys.first { it.code == ch.code }
            ch.toString() to Pair(k.x + k.width / 2, k.y + k.height / 2)
        } + listOf(
            "space-left" to Pair(space.x + space.width / 5, space.y + space.height / 2),
            "space-mid" to Pair(space.x + space.width / 2, space.y + space.height / 2),
        )
        val random = java.util.Random(27)
        val results = LinkedHashMap<String, MutableMap<String, Int>>()
        var periods = 0
        repeat(200) { i ->
            val (name, aim) = aims[i % aims.size]
            // Down and right of the aim, as a thumb lands, with scatter.
            val dx = (w * (0.12 + 0.18 * random.nextGaussian().coerceIn(-1.5, 1.5))).toInt()
            val dy = (h * (0.15 + 0.15 * random.nextGaussian().coerceIn(-1.5, 1.5))).toInt()
            val hit = detector.detectHitKey(aim.first + dx, aim.second + dy)
            val label = when (hit?.code) {
                null -> "none"
                Constants.CODE_SPACE -> "space"
                Constants.CODE_PERIOD -> "PERIOD"
                else -> hit.label ?: hit.code.toString()
            }
            if (hit?.code == Constants.CODE_PERIOD) periods++
            results.getOrPut(name) { LinkedHashMap() }.merge(label, 1, Int::plus)
        }
        println("THUMB_TAPS " + results + " period=" + period.x + ".." + (period.x + period.width) +
            " space=" + space.x + ".." + (space.x + space.width))
        assertEquals(0, periods, "taps aimed at letters or space typed a period: $results")
        assertEquals(Constants.CODE_PERIOD,
            detector.detectHitKey(period.x + period.width / 2, period.y + period.height / 2)?.code)
    }

    /**
     * Zen (Nov 28): "think" came out "this k", "minutes" "i'm he's", "thanks" "that js". Taps on the
     * lower part of the z-m row typed a space. Every point inside a letter's visible face must give
     * that letter, with or without a large downward tap shift, and the space bar must still answer
     * across its whole face.
     */
    @Test fun everyPointOnAZToMKeyFaceIsThatLetterNeverSpace() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val (keyboard, _) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET)
        val space = keyboard.sortedKeys.first { it.code == Constants.CODE_SPACE }
        val wrong = ArrayList<String>()
        for (shift in listOf(0, 4, 9, -9)) {
            val detector = KeyDetector()
            detector.setKeyboard(keyboard, 0f, 0f)
            detector.setTestShiftY(shift)
            for (ch in "zxcvbnm") {
                val key = keyboard.sortedKeys.first { it.code == ch.code }
                for (pct in 0..99 step 3) {
                    val y = key.y + key.height * pct / 100
                    for (xPct in listOf(20, 50, 80)) {
                        val x = key.x + key.width * xPct / 100
                        val hit = detector.detectHitKey(x, y)
                        if (hit?.code != ch.code) wrong.add("$ch y=$pct% x=$xPct% shift=$shift -> ${hit?.label ?: hit?.code}")
                    }
                }
                // the last pixel row of the face, the case that typed "this k"
                val bottom = detector.detectHitKey(key.x + key.width / 2, key.y + key.height - 1)
                if (bottom?.code != ch.code) wrong.add("$ch last row shift=$shift -> ${bottom?.label ?: bottom?.code}")
            }
        }
        assertTrue(wrong.isEmpty(), wrong.take(20).joinToString("\n"))
        val detector = KeyDetector()
        detector.setKeyboard(keyboard, 0f, 0f)
        for (pct in 5..95 step 15) for (xPct in listOf(5, 25, 50, 75, 95)) {
            val hit = detector.detectHitKey(space.x + space.width * xPct / 100, space.y + space.height * pct / 100)
            assertEquals(Constants.CODE_SPACE, hit?.code, "space face at y=$pct% x=$xPct%")
        }
    }

    @Test fun letterTapsAreNotSwallowedByTheBottomRow() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val (keyboard, _) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET)
        val space = keyboard.sortedKeys.first { it.code == Constants.CODE_SPACE }
        val period = keyboard.sortedKeys.first { it.code == Constants.CODE_PERIOD }
        // The space bar fills the band under the bottom row (Zen, Nov 27), so the pad is measured
        // on the other keys, and the space bar must reach to within its 3dp margin of the bottom.
        val lowestFace = keyboard.sortedKeys.filter { it.code != Constants.CODE_SPACE && !it.isSpacer }
            .maxOf { it.y + it.height }
        val pad = keyboard.mOccupiedHeight - lowestFace
        assertTrue(pad > keyboard.mOccupiedHeight * 0.03, "pad $pad of ${keyboard.mOccupiedHeight}")
        assertTrue(pad < keyboard.mOccupiedHeight * 0.06, "pad $pad of ${keyboard.mOccupiedHeight}")
        val margin = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_DIP, 3f,
            latinIME.resources.displayMetrics)
        val spaceGap = keyboard.mOccupiedHeight - (space.y + space.height)
        assertTrue(spaceGap >= 0 && spaceGap <= margin + 2, "space bar ends $spaceGap px above the bottom, margin $margin")
        for (ch in 'a'..'z') {
            val key = keyboard.sortedKeys.first { it.label == ch.toString() }
            val cx = key.x + key.width / 2
            val cy = key.y + key.height / 2
            assertTrue(key.hitBox.contains(cx, cy), "$ch center missed its own key")
            assertTrue(!space.hitBox.contains(cx, cy), "$ch center is inside the space bar")
            assertTrue(!period.hitBox.contains(cx, cy), "$ch center is inside the period key")
            val nearest = keyboard.getNearestKeys(cx, cy)
            assertTrue(nearest.size <= 16, "$ch cell has ${nearest.size} neighbors")
            assertTrue(nearest.any { it.code == key.code }, "$ch is missing from its own cell")
        }
    }

    @Test fun periodSitsAgainstEnterAndTheSpaceBarTakesThatGap() {
        val layouts = listOf(
            Locale.ENGLISH to "qwerty",
            Locale.FRENCH to "azerty",
            Locale.US to "dvorak",
            Locale.US to "colemak",
        )
        for ((locale, layout) in layouts) {
            for (mode in listOf(KeyboardMode.TEXT, KeyboardMode.EMAIL, KeyboardMode.URL)) {
                assertPeriodAgainstEnter(locale, layout, mode, expectLabels = locale == Locale.ENGLISH && layout == "qwerty")
            }
        }
    }

    private fun assertPeriodAgainstEnter(locale: Locale, layout: String, mode: KeyboardMode, expectLabels: Boolean) {
        val editorInfo = EditorInfo()
        editorInfo.inputType = InputType.TYPE_CLASS_TEXT
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(locale, layout, true)
        val (keyboard, _) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET, mode = mode)
        // The space bar grows up into the row gap and down into the bottom band, so the bottom
        // row is every key whose middle sits below the letter m.
        val m = keyboard.sortedKeys.first { it.code == 'm'.code }
        val bottom = keyboard.sortedKeys.filter { !it.isSpacer && it.y + it.height / 2 > m.y + m.height }
            .sortedBy { it.x }
        val shown = bottom.map { key ->
            when {
                key.code == Constants.CODE_SPACE -> "space"
                key.code == Constants.CODE_ENTER -> "enter"
                key.label == "?123" || key.code == KeyCode.SYMBOL_ALPHA -> "?123"
                else -> key.label ?: ""
            }
        }
        if ("." !in shown || "enter" !in shown) return
        if (expectLabels) {
            val labels = when (mode) {
                KeyboardMode.EMAIL -> listOf("?123", "@", "space", ".", "enter")
                KeyboardMode.URL -> listOf("?123", "/", "space", ".", "enter")
                else -> listOf("?123", "space", ".", "enter")
            }
            assertEquals(labels.filter { it != "." && it != "enter" }, shown.filter { it != "." && it != "enter" })
        }
        val enter = bottom.first { it.code == Constants.CODE_ENTER }
        val period = bottom.first { it.label == "." }
        val gap = enter.horizontalGap
        val spaceKey = bottom.first { it.code == Constants.CODE_SPACE }
        val spaceToPeriod = period.x - (spaceKey.x + spaceKey.width)
        assertTrue(kotlin.math.abs(spaceToPeriod - gap) <= 2, "space-to-period $spaceToPeriod gap $gap")
        val density = latinIME.resources.displayMetrics.density
        val oval = 52.5f * density
        val checkLeft = (enter.x + enter.width) - oval
        val faceGap = checkLeft - (period.x + period.width)
        assertTrue(kotlin.math.abs(period.width - oval) <= 2f, "period width ${period.width} oval $oval")
        assertTrue(kotlin.math.abs(period.height - enter.height) <= 2, "period height ${period.height} enter ${enter.height}")
        assertTrue(kotlin.math.abs(faceGap - gap) <= 2, "period-to-check $faceGap gap $gap")
        assertTrue(period.x + period.width < checkLeft, "period overlaps the check mark")
        val enterCenterX = enter.x + enter.width / 2
        val enterCenterY = enter.y + enter.height / 2
        assertTrue(!period.hitBox.contains(enterCenterX, enterCenterY), "period hit box covers the check")
        val detector = KeyDetector()
        detector.setKeyboard(keyboard, 0f, 0f)
        assertEquals(Constants.CODE_ENTER, detector.detectHitKey(enterCenterX, enterCenterY)?.code)
        assertEquals(Constants.CODE_PERIOD, detector.detectHitKey(period.x + period.width / 2, period.y + period.height / 2)?.code)
        assertTrue(spaceKey.width > enter.width, "space ${spaceKey.width} check ${enter.width}")
        assertTrue(spaceKey.height > enter.height, "space ${spaceKey.height} should be taller than check ${enter.height}")
        assertEquals(Constants.CODE_SPACE, detector.detectHitKey(spaceKey.x + spaceKey.width / 2, spaceKey.y + 1)?.code)
        // Zen (Nov 27): the gap just above the space bar counts as space; the middle of b is still b.
        val b = keyboard.sortedKeys.first { it.code == 'b'.code }
        val edgeY = spaceKey.y - 1 // the thin gap between b's face and the space bar
        assertEquals(Constants.CODE_SPACE, detector.detectHitKey(b.x + b.width / 2, edgeY)?.code)
        assertEquals('b'.code, detector.detectHitKey(b.x + b.width / 2, b.y + b.height / 2)?.code)
        // Zen (Nov 28): "tonight" came out "to jut". A low tap on n stays n.
        val n = keyboard.sortedKeys.first { it.code == 'n'.code }
        if (n.x + n.width / 2 in spaceKey.x until spaceKey.x + spaceKey.width) {
            assertEquals('n'.code, detector.detectHitKey(n.x + n.width / 2, n.y + n.height - 2)?.code)
        }
        // The space bar fills the band under the bottom row.
        assertTrue(spaceKey.y + spaceKey.height > enter.y + enter.height, "space reaches lower than the check")
        val letter = keyboard.sortedKeys.firstOrNull { it.label == "q" || it.label == "a" }
        if (letter != null) assertTrue(spaceKey.width > letter.width, "space ${spaceKey.width} letter ${letter.width}")
        val delete = keyboard.sortedKeys.first { it.code == KeyCode.DELETE }
        assertTrue(kotlin.math.abs((delete.x + delete.width) - (enter.x + enter.width)) <= 2)
        assertTrue(period.hitBox.left >= spaceKey.x + spaceKey.width - 2)
        if (expectLabels && mode != KeyboardMode.TEXT) {
            val symbol = bottom.first()
            val variation = bottom[1]
            // @ is 0.10 of the row and ?123 is 0.15, so the slots stay in that ratio.
            val symbolSlot = symbol.width + gap
            val variationSlot = variation.width + gap
            assertTrue(kotlin.math.abs(variationSlot * 15 - symbolSlot * 10) <= 15)
        }
    }

    @Test fun simpleWithLabelPopupHasCode() {
        val keys = LayoutParser.parseSimpleString("""
            a symbol_alpha
            b esc
            c undo

            d $$$
            e $$$1
            f blah
            tab timestamp
    """).flatMap { row -> row.mapNotNull { it.compute(params)?.toKeyParams(params) } }
        assertEquals("?123", keys[0].mPopupKeys?.first()?.mLabel)
        assertEquals(KeyCode.SYMBOL_ALPHA, keys[0].mPopupKeys?.first()?.mCode)
        assertEquals("ESC", keys[1].mPopupKeys?.first()?.mLabel)
        assertEquals(KeyCode.ESCAPE, keys[1].mPopupKeys?.first()?.mCode)
        assertEquals(null, keys[2].mPopupKeys?.first()?.mLabel)
        assertEquals("undo", keys[2].mPopupKeys?.first()?.mIconName)
        assertEquals(KeyCode.UNDO, keys[2].mPopupKeys?.first()?.mCode)
        assertEquals("$", keys[3].mPopupKeys?.first()?.mLabel)
        assertEquals('$'.code, keys[3].mPopupKeys?.first()?.mCode)
        assertEquals("£", keys[4].mPopupKeys?.first()?.mLabel)
        assertEquals('£'.code, keys[4].mPopupKeys?.first()?.mCode)
        assertEquals("blah", keys[5].mPopupKeys?.first()?.mLabel)
        assertEquals(KeyCode.MULTIPLE_CODE_POINTS, keys[5].mPopupKeys?.first()?.mCode)
        assertEquals("tab_key", keys[6].mIconName)
        assertEquals(KeyCode.TAB, keys[6].mCode)
        assertEquals("⌚", keys[6].mPopupKeys?.first()?.mLabel)
        assertEquals(KeyCode.TIMESTAMP, keys[6].mPopupKeys?.first()?.mCode)
    }

    @Test fun keyRepeatPopup() {
        val key = LayoutParser.parseJsonString("""[[{ "label": "c", "popup": {
          "main": { "code":   -11000, "label": "x" }
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key.toKeyParams(params).mPopupKeys)
        assertEquals(1, key.toKeyParams(params).mActionFlags and 0x01 )
        val key2 = LayoutParser.parseSimpleString("a b|!code/-11000").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(null, key2.toKeyParams(params).mPopupKeys)
        assertEquals(1, key2.toKeyParams(params).mActionFlags and 0x01 )
    }

    @Test fun keyRepeatKeyDoesNotWork() {
        assertFails {
            LayoutParser.parseJsonString("""[[{ "label": "c", "code":   -11000 }} }]]""")
                .flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        }
        // but unfortunately the following does work:
        LayoutParser.parseSimpleString("a|!code/-11000").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
    }

    private data class Expected(
        val code: Int,
        val label: String? = null,
        val icon: String? = null,
        val text: String? = null,
        val popups: List<Pair<String?, Int>>? = null,
        val background: Int = Key.BACKGROUND_TYPE_NORMAL
    )

    private fun assertIsExpected(json: String, expected: Expected) {
        assertAreExpected(json, listOf(expected))
    }

    private fun assertAreExpected(json: String, expected: List<Expected>) {
        val keys = LayoutParser.parseJsonString(json)
            .map { row -> row.mapNotNull { it.compute(params) } }.flatten()
        keys.forEachIndexed { index, keyData ->
            println("data: key ${keyData.label}: code ${keyData.code}, popups: ${keyData.popup.getPopupKeyLabels(params)}")
            val keyParams = keyData.toKeyParams(params)
            println("params: key ${keyParams.mLabel}: code ${keyParams.mCode}, popups: ${keyParams.mPopupKeys?.toList()}")
            assertEquals(expected[index].label, keyParams.mLabel)
            assertEquals(expected[index].icon, keyParams.mIconName)
            assertEquals(expected[index].code, keyParams.mCode)
            assertEquals(expected[index].popups, keyParams.mPopupKeys?.mapNotNull { it.mLabel to it.mCode })
            assertEquals(expected[index].text, keyParams.outputText)
            assertEquals(expected[index].background, keyParams.mBackgroundType)
            assertTrue(LayoutUtilsCustom.checkKeys(listOf(listOf(keyParams))))
        }
    }

    private fun buildKeyboard(editorInfo: EditorInfo, subtype: InputMethodSubtype, element: KeyboardElement, emojiKey: Boolean = false, mode: KeyboardMode = KeyboardMode.TEXT): Pair<Keyboard, List<List<KeyParams>>> {
        val layoutParams = KeyboardLayoutSet.Params()
        val editorInfoField = KeyboardLayoutSet.Params::class.java.getDeclaredField("editorInfo").apply { isAccessible = true }
        editorInfoField.set(layoutParams, editorInfo)
        val subtypeField = KeyboardLayoutSet.Params::class.java.getDeclaredField("subtype").apply { isAccessible = true }
        subtypeField.set(layoutParams, RichInputMethodSubtype.get(subtype))
        val widthField = KeyboardLayoutSet.Params::class.java.getDeclaredField("keyboardWidth").apply { isAccessible = true }
        widthField.setInt(layoutParams, 500)
        val heightField = KeyboardLayoutSet.Params::class.java.getDeclaredField("keyboardHeight").apply { isAccessible = true }
        heightField.setInt(layoutParams, 300)

        val keysInRowsField = KeyboardBuilder::class.java.getDeclaredField("keysInRows").apply { isAccessible = true }

        layoutParams.mode = mode
        val id = KeyboardId(element, layoutParams).let { if (emojiKey) it.copy(emojiKeyEnabled = true) else it }
        val builder = KeyboardBuilder(latinIME, KeyboardParams(UniqueKeysCache.NO_CACHE))
        builder.load(id)
        @Suppress("UNCHECKED_CAST")
        return builder.build() to keysInRowsField.get(builder) as ArrayList<ArrayList<KeyParams>>
    }

    @Test fun letterCentersMatchTheProximityRows() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val (keyboard, _) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET, emojiKey = true)
        fun key(label: String) = keyboard.sortedKeys.first { it.label == label }
        val t = key("t"); val h = key("h"); val e = key("e"); val a = key("a"); val r = key("r")
        fun center(k: helium314.keyboard.keyboard.Key) = k.hitBox.exactCenterX() to k.hitBox.exactCenterY()
        fun dist(p: Pair<Float, Float>, q: Pair<Float, Float>): Float {
            val dx = p.first - q.first; val dy = p.second - q.second
            return kotlin.math.hypot(dx, dy)
        }
        val tc = center(t); val hc = center(h); val ec = center(e)
        assertTrue(dist(tc, center(t)) < dist(tc, center(a)))
        assertTrue(dist(tc, center(t)) < dist(tc, center(r)))
        assertTrue(dist(hc, center(h)) < dist(hc, center(r)))
        assertTrue(dist(ec, center(e)) < dist(ec, center(a)))
        val stride = keyboard.mMostCommonKeyHeight
        val rows = keyboard.sortedKeys.filter { (it.label?.length == 1) && it.label!!.first().isLetter() }
            .groupBy { it.y / stride }
        // t and e share the top letter row. h is the row below, not the row of a if a were shifted onto t.
        assertEquals(t.y / stride, e.y / stride)
        assertTrue(h.y / stride > t.y / stride)
        assertEquals(a.y / stride, h.y / stride)
        assertTrue(rows.size >= 3)
    }

    @Test fun iosSymbolsPagesMatchThePhoneLayout() {
        val editorInfo = EditorInfo()
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.ENGLISH, "qwerty", true)
        val (_, letters) = buildKeyboard(editorInfo, subtype, KeyboardElement.ALPHABET, emojiKey = true)
        val (_, symbols) = buildKeyboard(editorInfo, subtype, KeyboardElement.SYMBOLS, emojiKey = true)
        val (_, more) = buildKeyboard(editorInfo, subtype, KeyboardElement.SYMBOLS_SHIFTED, emojiKey = true)
        assertEquals("?123", labels(letters.last()).first())
        assertTrue("#+=" !in labels(letters[2]))
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), labels(symbols[0]))
        assertEquals(listOf("-", "/", ":", ";", "(", ")", "$", "&", "@", "\""), labels(symbols[1]))
        assertEquals(listOf("#+=", ".", ",", "?", "!", "'", "delete_key"), labels(symbols[2]))
        assertEquals(listOf("ABC", "space_key"), labels(symbols[3]).take(2))
        assertTrue(labels(symbols[3]).none { it == "emoji" || it == "." || it == "," })
        assertEquals(listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "="), labels(more[0]))
        assertEquals(listOf("_", "\\", "|", "~", "<", ">", "€", "£", "¥", "•"), labels(more[1]))
        assertEquals(listOf("123", ".", ",", "?", "!", "'", "delete_key"), labels(more[2]))
        assertEquals(listOf("ABC", "space_key"), labels(more[3]).take(2))
        assertTrue(labels(more[3]).none { it == "emoji" || it == "." || it == "," })
    }

    private fun labels(row: List<KeyParams>): List<String> =
        row.filter { !it.isSpacer }.map { it.mLabel ?: it.mIconName ?: "" }

    @Test fun placeholderAsOnlyPopup() { // https://github.com/HeliBorg/HeliBoard/issues/1324
        val keyParams = LayoutParser.parseJsonString("""[[{ "label": "ক", "popup": { "relevant": [
       { "type": "placeholder" }
      ]
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params)?.toKeyParams(params) } }.single()
        assertEquals(null, keyParams.mPopupKeys)
        keyParams.mAbsoluteWidth = 1f
        keyParams.mAbsoluteHeight = 1f
        val key = keyParams.createKey()
        assertEquals(false, key.isLongPressEnabled)
    }

    @Test fun placeholderNextToOtherPopup() {
        val key = LayoutParser.parseJsonString("""[[{ "label": "ক", "popup": { "relevant": [
       { "type": "placeholder" }, { "label": "k" }
      ]
    } }]]""").flatMap { row -> row.mapNotNull { it.compute(params) } }.single()
        assertEquals(1, key.toKeyParams(params).mPopupKeys?.size)
        assertEquals("k", key.toKeyParams(params).mPopupKeys?.first()?.mLabel)
    }

}

@Implements(ProximityInfo::class)
class ShadowProximityInfo {
    @Implementation
    fun createNativeProximityInfo(tpc: TouchPositionCorrection): Long = 0
}
