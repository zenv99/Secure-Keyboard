// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.os.Handler
import android.os.Message
import android.text.InputType
import android.view.inputmethod.*
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowInputMethodService.Companion.composingEnd
import helium314.keyboard.ShadowInputMethodService.Companion.composingStart
import helium314.keyboard.ShadowInputMethodService.Companion.selectedText
import helium314.keyboard.ShadowInputMethodService.Companion.selectionEnd
import helium314.keyboard.ShadowInputMethodService.Companion.selectionStart
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.ShadowFacilitator2.Companion.lastAddedWord
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.inputlogic.InputLogic
import helium314.keyboard.latin.inputlogic.SpaceState
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.utils.ScriptUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.getTimestampFormatter
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowSystemClock
import org.mockito.Mockito
import org.robolectric.Robolectric
import helium314.keyboard.StallGuardRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLog
import java.util.*
import kotlin.math.min
import kotlin.streams.asSequence
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(StallGuardRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowKeyboardSwitcher::class,
    ShadowHandler::class,
    ShadowFacilitator2::class,
])
class InputLogicTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val settingsValues get() = Settings.getValues()
    private val inputLogic get() = latinIME.mInputLogic
    private val connection: RichInputConnection get() = inputLogic.mConnection
    private val composerReader = InputLogic::class.java.getDeclaredField("mWordComposer").apply { isAccessible = true }
    private val composer get() = composerReader.get(inputLogic) as WordComposer
    private val spaceStateReader = InputLogic::class.java.getDeclaredField("mSpaceState").apply { isAccessible = true }
    private val spaceState get() = spaceStateReader.get(inputLogic) as Int
    private val beforeComposingReader = RichInputConnection::class.java.getDeclaredField("mCommittedTextBeforeComposingText").apply { isAccessible = true }
    private val connectionTextBeforeComposingText get() = (beforeComposingReader.get(connection) as CharSequence).toString()
    private val composingReader = RichInputConnection::class.java.getDeclaredField("mComposingText").apply { isAccessible = true }
    private val connectionComposingText get() = (composingReader.get(connection) as CharSequence).toString()

    private val textBeforeCursor get() = ShadowInputMethodService.textBeforeCursor
    private val textAfterCursor get() = ShadowInputMethodService.textAfterCursor
    private val composingText get() = ShadowInputMethodService.composingText
    private val text get() = ShadowInputMethodService.text
    private val cursor get() = ShadowInputMethodService.cursor
    private var currentInputType get() = ShadowInputMethodService.currentInputType
        set(value) { ShadowInputMethodService.currentInputType = value }

    init {
        ShadowLog.setupLogging()
        ShadowLog.stream = System.out
    }

    @Test fun inputCode() {
        input('c')
        assertEquals("c", textBeforeCursor)
        assertEquals("c", getTextFromConnection())
        assertEquals("", textAfterCursor)
        assertEquals("c", composingText)
        latinIME.mHandler.onFinishInput()
        assertEquals("", composingText)
    }

    @Test fun delete() {
        setText("hello there ")
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello there", text)
        assertEquals("there", composingText)
    }

    @Test fun deleteMultiCodepointText() {
        setText("hello there \uD83E\uDF00")
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello there ", text)
    }

    @Test fun deleteCombinedText() {
        setText("hello there э́")
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello there ", text)

        setText("hello there H̵̛͕̞̦̰̜͍̰̥̟͆̏͂̌͑́ͅ")
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello there ", text)
    }

    @Test fun deleteInsideWord() {
        setText("hello you there")
        setCursorPosition(8) // after o in you
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello yu there", text)
        assertEquals("yu", composingText)
    }

    @Test fun insertLetterIntoWord() {
        setText("hello")
        setCursorPosition(3) // after first l
        input('i')
        assertEquals("helilo", getWordAtCursor())
        assertEquals("helilo", getTextFromConnection())
        assertEquals(4, getCursorPosition())
        assertEquals(4, cursor)
        assertEquals("", composingText)
    }

    @Test fun insertLetterIntoWordWithWeirdEditor() {
        currentInputType = 180225 // should not change much, but just to be sure
        setText("hello")
        setCursorPosition(3, weirdTextField = true) // after first l
        input('i')
        assertEquals("helilo", getWordAtCursor())
        assertEquals("helilo", getTextFromConnection())
        assertEquals(4, getCursorPosition())
        assertEquals(4, cursor)
    }

    @Test fun insertLetterIntoOneOfSeveralWords() {
        setText("hello my friend")
        setCursorPosition(7) // between m and y
        input('a')
        assertEquals("may", getWordAtCursor())
        assertEquals("hello may friend", getTextFromConnection())
        assertEquals(8, getCursorPosition())
        assertEquals(8, cursor)
    }

    @Test fun combineHangul() {
        val ko = SubtypeSettings.getResourceSubtypesForLocale("ko".constructLocale()).first()
        latinIME.switchToSubtype(ko)
        chainInput("ㅂㄱㅑ")
        assertEquals("ㅂ갸", text)
    }

    @Test fun emojiHangul() {
        val ko = SubtypeSettings.getResourceSubtypesForLocale("ko".constructLocale()).first()
        latinIME.switchToSubtype(ko)
        input(0x1F970)
        assertEquals("\uD83E\uDD70", text)
    }

    // todo: make it work, but it might not be that simple because adding is done in combiner
    //  https://github.com/HeliBorg/HeliBoard/issues/214
    @Test fun insertLetterIntoWordHangulFails() {
        if (BuildConfig.BUILD_TYPE == "runTests") return
        latinIME.switchToSubtype(SubtypeSettings.getResourceSubtypesForLocale("ko".constructLocale()).first())
        chainInput("ㅛㅎㄹㅎㅕㅛ")
        setCursorPosition(3)
        input('ㄲ') // fails, as expected from the hangul issue when processing the event in onCodeInput
        assertEquals("ㅛㅎㄹㄲ혀ㅛ", getWordAtCursor())
        assertEquals("ㅛㅎㄹㄲ혀ㅛ", getTextFromConnection())
        assertEquals("ㅛㅎㄹㄲ혀ㅛ", textBeforeCursor + textAfterCursor)
        assertEquals(4, getCursorPosition())
        assertEquals(4, cursor)
    }

    // see issue 1447
    @Test fun separatorAfterHangul() {
        latinIME.switchToSubtype(SubtypeSettings.getResourceSubtypesForLocale("ko".constructLocale()).first())
        chainInput("ㅛ.")
        assertEquals("ㅛ.", text)
    }

    @Test fun deleteHangulInDebugMode() { // issue 1551, later only happened on phone
        latinIME.switchToSubtype(SubtypeSettings.getResourceSubtypesForLocale("ko".constructLocale()).first())
        setText("ㅛㅛ ")
        functionalKeyPress(KeyCode.DELETE)
        functionalKeyPress(KeyCode.DELETE)
        functionalKeyPress(KeyCode.DELETE)
    }

    @Test fun separatorUnselectsWord() {
        setText("hello")
        assertEquals("hello", composingText)
        input('.')
        assertEquals("", composingText)
    }

    @Test fun autospace() {
        setText("hello")
        input('.')
        input('a')
        assertEquals("hello.a", textBeforeCursor)
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        setText("hello")
        input('.')
        input('a')
        assertEquals("hello. a", textBeforeCursor)
    }

    @Test fun autospaceButWithTextAfter() {
        setText("hello there")
        setCursorPosition(5) // after hello
        input('.')
        input('a')
        assertEquals("hello.a", textBeforeCursor)
        assertEquals("hello.a there", text)
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        setText("hello there")
        setCursorPosition(5) // after hello
        input('.')
        input('a')
        assertEquals("hello. a", textBeforeCursor)
        assertEquals("hello. a there", text)
    }

    @Test fun noAutospaceInUrlField() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        chainInput("example.net")
        assertEquals("example. net", text)
        lastAddedWord = ""
        setText("")
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        chainInput("example.net")
        assertEquals("", lastAddedWord)
        assertEquals("example.net", text)
        assertEquals("example.net", composingText)
    }

    @Test fun noAutospaceInUrlFieldWhenPickingSuggestion() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        chainInput("exam")
        pickSuggestion("example")
        assertEquals("example", text)
        input('.')
        assertEquals("example.", text)
    }

    @Test fun noAutospaceForDetectedUrl() { // "light" version, should work without url detection
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        chainInput("http://example.net")
        assertEquals("http://example.net", text)
        assertEquals("http", lastAddedWord)
        assertEquals("example.net", composingText)
    }

    @Test fun noAutospaceForDetectedEmail() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        chainInput("mail@example.com")
        assertEquals("mail@example.com", text)
        assertEquals("mail@example", lastAddedWord) // todo: do we want this? not really nice, but don't want to be too aggressive with URL detection disabled
        assertEquals("com", composingText) // todo: maybe this should still see the whole address as a single word? or don't be too aggressive?
        setText("")
        lastAddedWord = ""
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("mail@example.com")
        assertEquals("", lastAddedWord)
        assertEquals("mail@example.com", composingText)
    }

    @Test fun urlDetectionThings() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("...h")
        assertEquals("...h", text)
        assertEquals("h", composingText)
        reset()
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("bla..")
        assertEquals("bla..", text)
        assertEquals("", composingText)
        reset()
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("bla.c")
        assertEquals("bla.c", text)
        assertEquals("bla.c", composingText)
        reset()
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        latinIME.prefs().edit { putBoolean(Settings.PREF_SHIFT_REMOVES_AUTOSPACE, true) }
        input("bla")
        input('.')
        functionalKeyPress(KeyCode.SHIFT) // should remove the phantom space (in addition to normal effect)
        input('c')
        assertEquals("bla.c", text)
        assertEquals("bla.c", composingText)
    }

    @Test fun stripSeparatorsBeforeAddingToHistoryWithURLDetection() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("example.com.")
        assertEquals("example.com.", composingText)
        input(' ')
        assertEquals("example.com", lastAddedWord)
    }

    @Test fun dontSelectConsecutiveSeparatorsWithURLDetection() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("bla..")
        assertEquals("", composingText)
        assertEquals("bla..", text)
    }

    @Test fun selectDoesSelect() {
        setText("this is some text")
        setCursorPosition(3, 8)
        assertEquals("s is ", text.substring(3, 8))
    }

    @Test fun noComposingForPasswordFields() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        input('a')
        input('b')
        assertEquals("", composingText)
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        input('.')
        input('c')
        assertEquals("", composingText)
    }

    @Test fun `don't select whole thing as composing word if URL detection disabled`() {
        setText("http://example.com")
        setCursorPosition(13) // between l and e
        assertEquals("example", composingText)
    }

    @Test fun `select whole thing except http(s) as composing word if URL detection enabled and selecting`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setText("http://example.com")
        setCursorPosition(13) // between l and e
        assertEquals("example.com", composingText)
        setText("http://bla.com http://example.com ")
        setCursorPosition(29) // between l and e
        assertEquals("example.com", composingText)
    }

    @Test fun `select whole thing except http(s) as composing word if URL detection enabled and typing`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("http://example.com")
        assertEquals("example.com", composingText)
    }

    @Test fun `don't add partial URL to history`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setText("http:/") // just so lastAddedWord isn't set to http
        chainInput("/bla.com")
        assertEquals("", lastAddedWord)
    }

    @Test fun urlProperlySelected() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        setText("http://example.com/here")
        setCursorPosition(18) // after .com
        functionalKeyPress(KeyCode.DELETE)
        functionalKeyPress(KeyCode.DELETE)
        functionalKeyPress(KeyCode.DELETE) // delete com
        // todo: do we really want no composing text?
        //  probably not... try not to break composing
        assertEquals("", composingText)
        chainInput("net")
        assertEquals("example.net", composingText)
    }

    @Test fun urlProperlySelectedWhenNotDeletingFullTld() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setText("http://example.com/here")
        setCursorPosition(18) // after .com
        functionalKeyPress(KeyCode.DELETE)
        functionalKeyPress(KeyCode.DELETE) // delete om
        // todo: this is a weird difference to deleting the full TLD (see urlProperlySelected)
        //  what do we want here? (probably consistency)
        assertEquals("example.c/here", composingText)
        chainInput("z")
        assertEquals("", composingText) // todo: this is a weird difference to deleting the full TLD
//        assertEquals("example.cz", composingText) // fails, but probably would be better than above
    }

    @Test fun dontCommitPartialUrlBeforeFirstPeriod() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        // type http://bla. -> bla not selected, but clearly url, also means http://bla is committed which we probably don't want
        chainInput("http://bla.")
        assertEquals("bla.", composingText)
    }

    @Test fun `intermediate commits in text field without protocol`() {
        chainInput("bla.")
        assertEquals("bla", lastAddedWord)
        chainInput("com/")
        assertEquals("com", lastAddedWord)
        chainInput("img.jpg")
        assertEquals("img", lastAddedWord)
        assertEquals("jpg", composingText)
    }

    @Test fun `intermediate commit in text field without protocol and with URL detection`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("bla.com/img.jpg")
        assertEquals("bla", lastAddedWord)
        assertEquals("bla.com/img.jpg", composingText)
    }

    @Test fun `only protocol commit in text field with protocol and URL detection`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("http://bla.com/img.jpg")
        assertEquals("http", lastAddedWord)
        assertEquals("bla.com/img.jpg", composingText)
    }

    @Test fun `no intermediate commit in URL field with protocol`() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        chainInput("http://bla.com/img.jpg")
        assertEquals("http", lastAddedWord) // todo: somehow avoid?
        assertEquals("http://bla.com/img.jpg", text)
        assertEquals("bla.com/img.jpg", composingText)
    }

    @Test fun `no intermediate commit in URL field with protocol and URL detection`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        chainInput("http://bla.com/img.jpg")
        assertEquals("http", lastAddedWord) // todo: somehow avoid?
        assertEquals("http://bla.com/img.jpg", text)
        assertEquals("bla.com/img.jpg", composingText)
    }

    @Test fun `no intermediate commit in URL field without protocol`() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        chainInput("bla.com/img.jpg")
        assertEquals("", lastAddedWord)
        assertEquals("bla.com/img.jpg", text)
        assertEquals("bla.com/img.jpg", composingText)
    }

    @Test fun `no intermediate commit in URL field without protocol and with URL detection`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        chainInput("bla.com/img.jpg")
        assertEquals("", lastAddedWord)
        assertEquals("bla.com/img.jpg", text)
        assertEquals("bla.com/img.jpg", composingText)
    }

    @Test fun `don't accidentally detect some other text fields as URI`() {
        // see comment in InputLogic.textBeforeCursorMayBeUrlOrSimilar
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE)
        chainInput("Hey,why")
        assertEquals("Hey, why", text)
    }

    @Test fun `URL detection does not trigger on non-words`() {
        // first make sure it works without URL detection
        chainInput("15:50-17")
        assertEquals("15:50-17", text)
        assertEquals("", composingText)
        // then with URL detection
        reset()
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        chainInput("15:50-17")
        assertEquals("15:50-17", text)
        assertEquals("", composingText)
    }

    @Test fun `autospace after selecting a suggestion`() {
        pickSuggestion("this")
        input('b')
        assertEquals("this b", text)
        assertEquals("b", composingText)
    }

    @Test fun `autospace works in URL field when input isn't URL`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        pickSuggestion("this")
        input('b')
        assertEquals("this b", text)
        assertEquals("b", composingText)
    }

    // https://github.com/HeliBorg/HeliBoard/issues/215
    // https://github.com/HeliBorg/HeliBoard/issues/229
    @Test fun `autospace works in URL field when input isn't URL, also for multiple suggestions`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        pickSuggestion("this")
        pickSuggestion("is")
        assertEquals("this is", text)
        pickSuggestion("not")
        assertEquals("this is not", text)
        input('c')
        assertEquals("this is not c", text)
        assertEquals("c", composingText)
    }

    @Test fun `emoji is added to dictionary`() {
        // check both text and codepoint input
        chainInput("hello ")
        input(0x1F36D)
        assertEquals(StringUtils.newSingleCodePointString(0x1F36D), lastAddedWord)
        reset()
        chainInput("hello ")
        input("🤗")
        assertEquals("\uD83E\uDD17", lastAddedWord)

        reset()
        chainInput("hello ")
        input("why 🤗 ") // not added because it's not only emoji (input can come from pasting)
        assertEquals("hello", lastAddedWord)
    }

    @Test fun `emoji uses phantom space`() {
        // check both text and codepoint input
        pickSuggestion("hi")
        input("🤗")
        assertEquals("\uD83E\uDD17", lastAddedWord)
        assertEquals("hi \uD83E\uDD17", text)
        reset()
        pickSuggestion("hi")
        input(0x1F36D)
        assertEquals(StringUtils.newSingleCodePointString(0x1F36D), lastAddedWord)
        assertEquals("hi ${StringUtils.newSingleCodePointString(0x1F36D)}", text)
    }

    // https://github.com/HeliBorg/HeliBoard/issues/230
    @Test fun `no autospace after opening quotes`() {
        chainInput("\"Hi\" \"h")
        assertEquals("\"Hi\" \"h", text)
        assertEquals("h", composingText)
        reset()
        chainInput("\"Hi\", \"h")
        assertEquals("\"Hi\", \"h", text)
        assertEquals("h", composingText)
    }

    @Test fun `autospace works in URL field when starting with quotes`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_URL_DETECTION, true) }
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        input("\"")
        pickSuggestion("this")
        input("i")
        assertEquals("\"this i", text)
    }

    @Test fun `double space results in period and space, and delete removes the period`() {
        chainInput("hello")
        input(' ')
        input(' ')
        assertEquals("hello. ", text)
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello ", text)
    }

    @Test fun sentenceWithSingleSpacesDoesNotGainPeriods() {
        typeWithGaps("I'm so tired.", 80)
        assertEquals("I'm so tired.", text)
    }

    @Test fun textReplacementExpandsOnSpace() {
        helium314.keyboard.latin.inputlogic.TextReplacements.replaceAll(latinIME,
            listOf(helium314.keyboard.latin.inputlogic.TextReplacement("omw", "On my way!")))
        try {
            typeWithGaps("omw ", 80)
            assertEquals("On my way! ", text)
            setText("")
            typeWithGaps("see you omw ", 80)
            assertEquals("see you On my way! ", text)
        } finally {
            helium314.keyboard.latin.inputlogic.TextReplacements.replaceAll(latinIME, emptyList())
        }
    }

    @Test fun fastSentenceStaysAsTyped() {
        typeWithGaps("I'm so tired.", 40)
        assertEquals("I'm so tired.", text)
        assertEquals("tired.", text.takeLast(6))
    }

    @Test fun twoSpacesWithin300msBecomePeriodAndBackspaceUndoesIt() {
        chainInput("hello")
        input(' ')
        advance(200)
        input(' ')
        assertEquals("hello. ", text)
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello ", text)
    }

    @Test fun aSecondSpaceAfter400msDoesNotCapitalizeTheNextWord() {
        chainInput("I'm")
        input(' ')
        advance(400)
        input(' ')
        chainInput("so")
        input(' ')
        advance(400)
        input(' ')
        chainInput("tired.")
        assertEquals("I'm  so  tired.", text)
    }

    @Test fun repeatedSpaceDoesNotInsertAPeriod() {
        chainInput("hello")
        input(' ')
        advance(80)
        latinIME.onEvent(Event.createSoftwareKeypressEvent(' '.code, 0, 0, 0, 0, true))
        handleMessages()
        assertEquals("hello  ", text)
    }

    @Test fun doubleSpaceAfterPunctuationStaysSpaces() {
        chainInput("end.")
        input(' ')
        advance(100)
        input(' ')
        assertEquals("end.  ", text)
    }

    @Test fun doubleSpaceIsDisabledInUrlEmailAndSearchFields() {
        setField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        chainInput("example")
        input(' ')
        advance(100)
        input(' ')
        assertEquals("example  ", text)

        reset()
        setField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        chainInput("name")
        input(' ')
        advance(100)
        input(' ')
        assertEquals("name  ", text)

        reset()
        setField(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT,
            EditorInfo.IME_ACTION_SEARCH,
        )
        chainInput("query")
        input(' ')
        advance(100)
        input(' ')
        assertEquals("query  ", text)
    }

    @Test fun webCommentStillAllowsAQuickDoubleSpacePeriod() {
        setField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT)
        chainInput("hello")
        input(' ')
        advance(150)
        input(' ')
        assertEquals("hello. ", text)
    }

    @Test fun `no weird space inside multi-"`() {
        chainInput("\"\"\"")
        assertEquals("\"\"\"", text)

        reset()
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        chainInput("\"\"\"")
        assertEquals("\"\"\"", text)
    }

    @Test fun `autospace still happens after "`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        chainInput("\"hello\"you")
        assertEquals("\"hello\" you", text)
    }

    @Test fun `autospace still happens after " if next word is in quotes`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        chainInput("\"hello\"\"you\"")
        assertEquals("\"hello\" \"you\"", text)
    }

    @Test fun `autospace propagates over "`() {
        input('"')
        pickSuggestion("hello")
        assertEquals(spaceState, SpaceState.PHANTOM) // picking a suggestion sets phantom space state
        chainInput("\"you")
        assertEquals("\"hello\" you", text)
    }

    @Test fun `autospace still happens after " if nex word is in " and after comma`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        chainInput("\"hello\",\"you\"")
        assertEquals("\"hello\", \"you\"", text)
    }

    @Test fun `autospace in json editor`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, true) }
        chainInput("{\"label\":\"")
        assertEquals("{\"label\": \"", text)
        input('c')
        assertEquals("{\"label\": \"c", text)
    }

    @Test fun `text input and delete`() {
        input("hello")
        assertEquals("hello", text)
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hell", text)

        reset()
        input("hello ")
        assertEquals("hello ", text)
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello", text)
    }

    @Test fun `emoji text input and delete`() {
        input("🕵🏼")
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("", text)

        reset()
        input("\uD83D\uDD75\uD83C\uDFFC")
        input(' ')
        assertEquals("🕵🏼 ", text)
        functionalKeyPress(KeyCode.DELETE)
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("", text)
    }

    // emoRegex update to unicode 16.0 was required, https://github.com/HeliBorg/HeliBoard/issues/1760
    @Test fun `emojis deleted one by one`() {
        chainInput("\uD83E\uDEC6\uD83E\uDEC6\uD83E\uDEC6")
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("\uD83E\uDEC6\uD83E\uDEC6", text)
    }

    @Test fun `revert autocorrect on delete`() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        chainInput("hullo")
        getAutocorrectedWithSpaceAfter("hello", "hullo")
        assertEquals("hello ", text)
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hullo", text)

        reset()
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        latinIME.prefs().edit().putBoolean(Settings.PREF_BACKSPACE_REVERTS_AUTOCORRECT, false).commit()
        chainInput("hullo")
        getAutocorrectedWithSpaceAfter("hello", "hullo")
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hello", text)
        latinIME.prefs().edit().putBoolean(Settings.PREF_BACKSPACE_REVERTS_AUTOCORRECT, true).commit()
    }

    @Test fun aCorrectionTakenBackIsNotMadeAgainUntilLearnedDataIsWiped() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        chainInput("hullo")
        getAutocorrectedWithSpaceAfter("hello", "hullo")
        assertEquals("hello ", text)
        lastAddedWord = ""
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hullo", text)
        // Nothing is learned until the restored spelling is kept: typing on past it keeps it,
        // and the kept spelling goes to user history.
        assertEquals("", lastAddedWord)
        chainInput(" ")
        assertEquals("hullo ", text)
        assertEquals("hullo", lastAddedWord)
        // Later, in a fresh field, the same correction is offered and not made.
        setText("")
        chainInput("hullo")
        getAutocorrectedWithSpaceAfter("hello", "hullo")
        assertEquals("hullo ", text)
        // Clearing learned data forgets the undo.
        LearnedDataFiles.deleteUserHistoryFiles(latinIME.filesDir)
        setText("")
        chainInput("hullo")
        getAutocorrectedWithSpaceAfter("hello", "hullo")
        assertEquals("hello ", text)
    }

    @Test fun withUndoKeepOffAnUndoIsOnlyRememberedForTheNextSpace() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        chainInput("hullo")
        getAutocorrectedWithSpaceAfter("hello", "hullo")
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("hullo", text)
        // Turning every add-on off leaves stock behaviour: the undo is not consulted later.
        helium314.keyboard.latin.TypingAddons.autocorrectOff()
        try {
            setText("")
            chainInput("hullo")
            getAutocorrectedWithSpaceAfter("hello", "hullo")
            assertEquals("hello ", text)
        } finally {
            helium314.keyboard.latin.TypingAddons.setDefaults()
        }
    }

    @Test fun noAutocorrectInAddressesHandlesTagsPathsOrIdentifiers() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        val cases = listOf(
            Triple("https://", "gihtub", "github"),
            Triple("mail me at zen@", "archom", "archon"),
            Triple("thanks @", "zenv", "zen"),
            Triple("so good #", "tbt", "but"),
            Triple("/sdcard/", "Downlods", "Downloads"),
            Triple("call ", "getVeiw", "getView"),
            Triple("www.", "gogle", "google"),
        )
        for ((prefix, typed, correction) in cases) {
            setText(prefix)
            chainInput(typed)
            getAutocorrectedWithSpaceAfter(correction, typed)
            assertEquals("$prefix$typed ", text, typed)
        }
        // Prose is still corrected.
        setText("I said ")
        chainInput("hullo")
        getAutocorrectedWithSpaceAfter("hello", "hullo")
        assertEquals("I said hello ", text)
    }

    @Test fun `remove glide typing word on delete`() {
        glideTypingInput("hello")
        assertEquals("hello", text)
        functionalKeyPress(KeyCode.DELETE)
        assertEquals("", text)

        // todo: now we want some way to disable delete-all on backspace, either per setting or something else
        //  need to avoid getting into the mWordComposer.isBatchMode() part of handleBackspaceEvent
    }

    @Test fun timestamp() {
        chainInput("hello")
        functionalKeyPress(KeyCode.TIMESTAMP)
        assertEquals(Calendar.getInstance().time.time.toDouble(),
            getTimestampFormatter(latinIME).parse(text.substring(5))!!.time.toDouble(), 1000.0)
    }

    @Test fun inlineEmojiSearchStart() {
        assertEquals(true, InputLogic.isStartOfInlineEmojiSearch('t'.code, ':'.code, ' '.code, settingsValues))
        assertEquals(false, InputLogic.isStartOfInlineEmojiSearch(' '.code, ':'.code, ' '.code, settingsValues))
        assertEquals(true, InputLogic.isStartOfInlineEmojiSearch('t'.code, ':'.code, '.'.code, settingsValues))
        assertEquals(true, InputLogic.isStartOfInlineEmojiSearch('t'.code, ':'.code, "🌍".codePoints().asSequence().last(), settingsValues))
        assertEquals(false, InputLogic.isStartOfInlineEmojiSearch('t'.code, ':'.code, 't'.code, settingsValues))
        assertEquals(false, InputLogic.isStartOfInlineEmojiSearch('t'.code, ':'.code, '3'.code, settingsValues))
    }

    @Test fun inlineEmojiSearchString() {
        assertEquals("test", InputLogic.getInlineEmojiSearchString(":test"))
        assertEquals(null, InputLogic.getInlineEmojiSearchString("test"))
        assertEquals("test", InputLogic.getInlineEmojiSearchString(" :test"))
        assertEquals(null, InputLogic.getInlineEmojiSearchString("t:test"))
        assertEquals(null, InputLogic.getInlineEmojiSearchString("6:test"))
        assertEquals("test", InputLogic.getInlineEmojiSearchString("🌍:test"))
        assertEquals("test", InputLogic.getInlineEmojiSearchString(",:test"))
        assertEquals(null, InputLogic.getInlineEmojiSearchString(":test\nt"))
        assertEquals("/48", InputLogic.getInlineEmojiSearchString("2606:127.0.0.1::/48")) // do we want this?
    }

    @Test fun moveCursorHorizontally() {
        chainInput("hello")
        assertEquals(5, cursor)
        latinIME.mKeyboardActionListener.onHorizontalSpaceSwipe(-2)
        assertEquals(3, cursor)
        latinIME.mKeyboardActionListener.onHorizontalSpaceSwipe(-5)
        assertEquals(0, cursor)
        latinIME.mKeyboardActionListener.onHorizontalSpaceSwipe(-1)
        assertEquals(0, cursor)
        latinIME.mKeyboardActionListener.onHorizontalSpaceSwipe(3)
        assertEquals(3, cursor)
        latinIME.mKeyboardActionListener.onHorizontalSpaceSwipe(3)
        assertEquals(5, cursor)
        latinIME.mKeyboardActionListener.onHorizontalSpaceSwipe(1)
        assertEquals(5, cursor)
    }

    /**
     * v1.0.6: space autocorrects, backspace should restore the typed word, and the next
     * space should commit that word unchanged. Logged after every key.
     */
    @Test fun backspaceThenSpaceKeepsWebull() {
        val cases = listOf(
            RevertCase("lowercase", "", "hullo", "hello"),
            RevertCase("sentence start", "", "Hullo", "Hello"),
            RevertCase("mid-sentence", "say ", "Hullo", "hello"),
            RevertCase("run-on", "", "iamgoing", "I am going"),
            RevertCase("apostrophe", "", "dont", "don't"),
            RevertCase("capital i", "", "i", "I"),
        )
        reset()
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        chainInput("webull")
        press(' '.code)
        assertEquals("webull ", text, "brand")
        for (item in cases) {
            reset()
            setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            if (item.prefix.isNotEmpty()) setText(item.prefix)
            chainInput(item.typed)
            logStep(item.name, "typed", item.typed)
            getAutocorrectedWithSpaceAfter(item.correction, item.typed)
            logStep(item.name, "space", item.prefix + item.correction + " ")
            assertEquals(item.prefix + item.correction + " ", text, item.name)
            assertEquals(text.length, cursor, item.name)
            functionalKeyPress(KeyCode.DELETE)
            logStep(item.name, "backspace", item.prefix + item.typed)
            assertEquals(item.prefix + item.typed, text, item.name)
            assertEquals(text.length, cursor, item.name)
            press(' '.code)
            logStep(item.name, "space again", item.prefix + item.typed + " ")
            assertEquals(item.prefix + item.typed + " ", text, item.name)
            assertEquals(text.length, cursor, item.name)
            // The dictionary may offer the same correction again. It must not be applied.
            reset()
            setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            if (item.prefix.isNotEmpty()) setText(item.prefix)
            chainInput(item.typed)
            getAutocorrectedWithSpaceAfter(item.correction, item.typed)
            assertEquals(item.prefix + item.correction + " ", text, item.name)
            functionalKeyPress(KeyCode.DELETE)
            assertEquals(item.prefix + item.typed, text, item.name)
            assertEquals(text.length, cursor, item.name)
            getReadyToAutocorrect(item.correction, item.typed)
            press(' '.code)
            logStep(item.name, "space with the correction offered again", item.prefix + item.typed + " ")
            assertEquals(item.prefix + item.typed + " ", text, item.name)
            assertEquals(text.length, cursor, item.name)
            assertEquals("", textAfterCursor, item.name)
        }
    }

    @Test fun spaceAfterRevertIsNotADoubleSpacePeriod() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        chainInput("webull")
        getAutocorrectedWithSpaceAfter("well", "webull")
        functionalKeyPress(KeyCode.DELETE)
        advance(50)
        press(' '.code)
        assertEquals("webull ", text)
        // A real second space, still inside the 300 ms window, is the period shortcut.
        advance(50)
        press(' '.code)
        assertEquals("webull. ", text)
    }

    private data class RevertCase(val name: String, val prefix: String, val typed: String, val correction: String)

    private fun logStep(name: String, step: String, expected: String) {
        println("REVERT $name after $step: text='$text' cursor=$cursor composing='$composingText' expected='$expected'")
    }

    private fun press(codePoint: Int) {
        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(codePoint))
        handleMessages()
        checkConnectionConsistency()
    }

    private fun getReadyToAutocorrect(suggestion: String, typedWord: String) {
        val info = SuggestedWordInfo(suggestion, "", 0, 0, dict, 0, 0)
        val typedInfo = SuggestedWordInfo(typedWord, "", 0, 0, dict, 0, 0)
        val sw = SuggestedWords(ArrayList(listOf(typedInfo, info)), null, typedInfo, false, true, false, InputStyle.NONE, 0)
        latinIME.mInputLogic.setSuggestedWords(sw)
    }

    @Test fun dictationInsertsTheFullSentenceAfterAComposingWord() {
        chainInput("hello")
        val sentence = "please remember every word of this long spoken sentence including the final clause about the garden gate"
        latinIME.onDictatedText(sentence)
        handleMessages()
        assertEquals("hello $sentence", text)
        assertTrue(text.endsWith("garden gate"))
    }

    /** Zen, Nov 30: drag the cursor back onto a slip, the fix shows, a tap replaces the word, and it is learned. */
    @Test fun movingBackOntoATypoOffersTheFixAndTheSlipIsLearned() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        ShadowFacilitator2.guesses["ocet"] = "over"
        try {
            chainInput("ocet the lazy dog")
            assertEquals("ocet the lazy dog", text)
            setCursorPosition(2) // a space-bar drag or a tap into "ocet"
            val strip = stripAfterResume()
            assertTrue("over" in strip, "strip after moving back: $strip resumed=${composer.isResumed} typed=${composer.typedWord} " +
                "facilitator=${InputLogic::class.java.getDeclaredField("mDictionaryFacilitator").apply { isAccessible = true }.get(inputLogic)?.javaClass}")
            pickSuggestion("over")
            handleMessages()
            assertEquals("over the lazy dog", text)
            // The guess is gone: only the learned fix can turn the next "ocet" into "over".
            ShadowFacilitator2.guesses.clear()
            setCursorPosition(text.length)
            // The input() helper expects text to change only with a strip autocorrection; a learned fix is not one.
            typeWithGaps(" ocet ", 0)
            assertEquals("over the lazy dog over ", text)
            // Wiping learned data forgets it.
            LearnedDataFiles.deleteUserHistoryFiles(latinIME.filesDir)
            assertEquals(null, helium314.keyboard.latin.autocorrect.CorrectionChoices.fixChoice("ocet"))
            typeWithGaps("ocet ", 0)
            assertEquals("over the lazy dog over ocet ", text)
        } finally {
            ShadowFacilitator2.guesses.clear()
        }
    }

    /** Moving back onto an autocorrected word offers what was typed; picking it keeps it from then on. */
    @Test fun movingBackOntoAnAutocorrectedWordOffersWhatWasTyped() {
        setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        chainInput("teh")
        getAutocorrectedWithSpaceAfter("the", "teh")
        assertEquals("the ", text)
        setCursorPosition(2)
        val strip = stripAfterResume()
        assertTrue("teh" in strip, "strip after moving back: $strip")
        pickSuggestion("teh")
        handleMessages()
        assertEquals("teh ", text)
        assertTrue(helium314.keyboard.latin.autocorrect.AcceptedTypedWords.remembers("teh"))
    }

    // ------- helper functions ---------

    /** Resumed suggestions are looked up on the suggestion thread; wait for them to reach the strip. */
    private fun stripAfterResume(): List<String> {
        var words = emptyList<String>()
        for (i in 0 until 100) {
            handleMessages()
            val sw = inputLogic.mSuggestedWords
            words = (0 until sw.size).map { sw.getWord(it) }
            if (sw.inputStyle == InputStyle.RECORRECTION && words.size > 1) break
            Thread.sleep(20)
        }
        return words
    }

    // should be called before every test, so the same state is guaranteed
    @BeforeTest
    fun reset() {
        // reset input connection & facilitator
        currentScript = ScriptUtils.SCRIPT_LATIN
        ShadowInputMethodService.reset()
        lastAddedWord = ""

        // reset settings and words a previous undo asked us to leave alone
        latinIME.prefs().edit(commit = true) { clear() } // commit: apply() goes through QueuedWork, whose Handler an earlier test class built without ShadowHandler
        val files = latinIME.filesDir
        java.io.File(files, helium314.keyboard.latin.autocorrect.AcceptedTypedWords.FILE_NAME).delete()
        java.io.File(files, helium314.keyboard.latin.autocorrect.CorrectionChoices.FILE_NAME).delete()
        helium314.keyboard.latin.autocorrect.AcceptedTypedWords.reload(files)
        helium314.keyboard.latin.autocorrect.CorrectionChoices.reload(files)

        setText("") // (re)sets selection and composing word
    }

    private fun chainInput(text: String) = text.forEach { input(it.code) }

    private fun typeWithGaps(value: String, gapMs: Long) {
        for (ch in value) {
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(ch.code))
            handleMessages()
            advance(gapMs)
        }
    }

    private fun advance(ms: Long) {
        ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms))
    }

    private fun setField(inputType: Int, imeOptions: Int = EditorInfo.IME_ACTION_NONE) {
        ShadowInputMethodService.currentImeOptions = imeOptions
        setInputType(inputType)
    }

    private fun input(char: Char) = input(char.code)

    private fun input(codePoint: Int) {
        require(codePoint > 0) { "not a codePoint: $codePoint" }
        val oldBefore = textBeforeCursor
        val oldAfter = textAfterCursor
        val insert = StringUtils.newSingleCodePointString(codePoint)
        val phantomSpaceToInsert = if (spaceState == SpaceState.PHANTOM) " " else ""
        val oldIsAtEnd = !composer.isCursorFrontOrMiddleOfComposingWord

        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(codePoint))
        handleMessages()

        if (!latinIME.prefs().getString(Settings.PREF_SELECTED_SUBTYPE, "")!!.contains("CombiningRules") // check fails if combiner merges symbols
            && !(codePoint == Constants.CODE_SPACE && oldBefore.lastOrNull() == ' ') // check fails when 2 spaces are converted into a period
            && !latinIME.mInputLogic.mSuggestedWords.willAutoCorrect // autocorrect obviously creates inconsistencies
            ) {
            if (phantomSpaceToInsert.isEmpty())
                assertEquals(oldBefore + insert, textBeforeCursor)
            else // in some cases autospace might be suppressed
                assert(oldBefore + phantomSpaceToInsert + insert == textBeforeCursor || oldBefore + insert == textBeforeCursor)
        }
        assertEquals(oldAfter, textAfterCursor)
        assertEquals(textBeforeCursor + textAfterCursor, getTextFromConnection())
        if (composer.isComposingWord) // if we're not composing any more cursor is always at the end
            assertEquals(oldIsAtEnd, !composer.isCursorFrontOrMiddleOfComposingWord)
        checkConnectionConsistency()
    }

    private fun functionalKeyPress(keyCode: Int) {
        require(keyCode < 0) { "not a functional key code: $keyCode" }
        latinIME.onEvent(Event.createSoftwareKeypressEvent(Event.NOT_A_CODE_POINT, keyCode, 0, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        handleMessages()
        checkConnectionConsistency()
    }

    // almost the same as codePoint input, but calls different latinIME function
    private fun input(insert: String) {
        val oldBefore = textBeforeCursor
        val oldAfter = textAfterCursor
        val phantomSpaceToInsert = if (spaceState == SpaceState.PHANTOM) " " else ""

        latinIME.onTextInput(insert)
        handleMessages()

        if (phantomSpaceToInsert.isEmpty())
            assertEquals(oldBefore + insert, textBeforeCursor)
        else // in some cases autospace might be suppressed
            assert(oldBefore + phantomSpaceToInsert + insert == textBeforeCursor || oldBefore + insert == textBeforeCursor)
        assert(oldBefore + insert == textBeforeCursor || "$oldBefore $insert" == textBeforeCursor)
        assertEquals(oldAfter, textAfterCursor)
        assertEquals(textBeforeCursor + textAfterCursor, getTextFromConnection())
        checkConnectionConsistency()
    }

    private fun getWordAtCursor() = connection.textAtCursor?.getWordAtCursor(settingsValues.mSpacingAndPunctuations)?.word

    private fun setCursorPosition(start: Int, end: Int = start, weirdTextField: Boolean = false) {
        val ei = EditorInfo()
        ei.inputType = currentInputType
        ei.initialSelStart = start
        ei.initialSelEnd = end
        // imeOptions should not matter

        // adjust text in inputConnection first, otherwise fixLyingCursorPosition will move cursor
        // to the end of the text
        val fullText = textBeforeCursor + selectedText + textAfterCursor
        assertEquals(fullText, getTextFromConnection())

        // need to update ic before, otherwise when reloading text cache from ic, ric will load wrong text before cursor
        val oldStart = selectionStart
        val oldEnd = selectionEnd
        selectionStart = start
        selectionEnd = end
        assertEquals(fullText, textBeforeCursor + selectedText + textAfterCursor)

        latinIME.onUpdateSelection(oldStart, oldEnd, start, end, composingStart, composingEnd)
        handleMessages()

        if (weirdTextField) {
            latinIME.mHandler.onStartInput(ei, true) // essentially does nothing
            latinIME.mHandler.onStartInputView(ei, true) // does the thing
            handleMessages()
        }

        assertEquals(fullText, getTextFromConnection())
        assertEquals(start, selectionStart)
        assertEquals(end, selectionEnd)
        checkConnectionConsistency()
    }

    // assumes we have nothing selected
    private fun getCursorPosition(): Int {
        assertEquals(cursor, connection.expectedSelectionStart)
        assertEquals(cursor, connection.expectedSelectionEnd)
        return cursor
    }

    // just sets the text and starts input so connection it set up correctly
    private fun setText(newText: String) {
        ShadowInputMethodService.text = newText
        selectionStart = newText.length
        selectionEnd = selectionStart
        composingStart = -1
        composingStart = -1

        // we need to start input to notify that something changed
        // restarting is false, so this is seen as a new text field
        val ei = EditorInfo()
        ei.inputType = currentInputType
        ei.imeOptions = ShadowInputMethodService.currentImeOptions
        latinIME.mHandler.onStartInput(ei, false)
        latinIME.mHandler.onStartInputView(ei, false)
        handleMessages() // this is important so the composing span is set correctly
        checkConnectionConsistency()
    }

    private val dict = Dictionary.PhonyDictionary("null")
    // like selecting a suggestion from strip
    private fun pickSuggestion(suggestion: String) {
        val info = SuggestedWordInfo(suggestion, "", 0, 0, dict, 0, 0)
        latinIME.pickSuggestionManually(info)
        checkConnectionConsistency()
    }

    // only works when autocorrect is on, separator after word is required
    private fun getAutocorrectedWithSpaceAfter(suggestion: String, typedWord: String) {
        val info = SuggestedWordInfo(suggestion, "", 0, 0, dict, 0, 0)
        val typedInfo = SuggestedWordInfo(typedWord, "", 0, 0, dict, 0, 0)
        val sw = SuggestedWords(ArrayList(listOf(typedInfo, info)), null, typedInfo, false, true, false, InputStyle.NONE, 0)
        latinIME.mInputLogic.setSuggestedWords(sw) // this prepares for autocorrect
        input(' ')
        checkConnectionConsistency()
    }

    private fun glideTypingInput(word: String) {
        val info = SuggestedWordInfo(word, "", 0, 0, dict, 0, 0)
        val sw = SuggestedWords(ArrayList(listOf(info)), null, info, true, false, false, InputStyle.NONE, 0)
        latinIME.mInputLogic.onUpdateTailBatchInputCompleted(settingsValues, sw, KeyboardSwitcher.getInstance())
    }

    private fun checkConnectionConsistency() {
        // RichInputConnection only has composing text up to cursor, but InputConnection has full composing text
        val expectedConnectionComposingText = if (composingStart == -1 || composingEnd == -1) ""
        else text.substring(composingStart, min(composingEnd, selectionEnd))
        assert(composingText.startsWith(expectedConnectionComposingText))
        // RichInputConnection only returns text up to cursor
        val textBeforeComposingText = if (composingStart == -1) textBeforeCursor else text.substring(0, composingStart)

        println("consistency: $selectionStart, ${connection.expectedSelectionStart}, $selectionEnd, ${connection.expectedSelectionEnd}, $textBeforeComposingText, " +
                "$connectionTextBeforeComposingText, $composingText, $connectionComposingText, $textBeforeCursor, ${connection.getTextBeforeCursor(textBeforeCursor.length, 0)}" +
                ", $textAfterCursor, ${connection.getTextAfterCursor(textAfterCursor.length, 0)}")
        assertEquals(selectionStart, connection.expectedSelectionStart)
        assertEquals(selectionEnd, connection.expectedSelectionEnd)
        assertEquals(textBeforeComposingText, connectionTextBeforeComposingText)
        assertEquals(expectedConnectionComposingText, connectionComposingText)
        assertEquals(textBeforeCursor, connection.getTextBeforeCursor(textBeforeCursor.length, 0).toString())
        assertEquals(textAfterCursor, connection.getTextAfterCursor(textAfterCursor.length, 0).toString())
    }

    private fun getTextFromConnection() =
        connection.getTextBeforeCursor(100, 0).toString() + (connection.getSelectedText(0) ?: "") + connection.getTextAfterCursor(100, 0)

    private fun setInputType(inputType: Int) {
        // set text to actually apply input type
        currentInputType = inputType
        setText(text)
    }

    // always need to handle messages for proper simulation
    private fun handleMessages() {
        while (messages.isNotEmpty()) {
            latinIME.mHandler.handleMessage(messages.first())
            messages.removeAt(0)
        }
        while (delayedMessages.isNotEmpty()) {
            val msg = delayedMessages.first()
            if (msg.what != 2) // MSG_UPDATE_SUGGESTION_STRIP, we want to ignore it because it's irrelevant and has a 500 ms timeout
                latinIME.mHandler.handleMessage(delayedMessages.first())
            delayedMessages.removeAt(0)
            // delayed messages may post further messages, handle before next delayed message
            while (messages.isNotEmpty()) {
                latinIME.mHandler.handleMessage(messages.first())
                messages.removeAt(0)
            }
        }
        assertEquals(0, messages.size)
        assertEquals(0, delayedMessages.size)
    }

    // Space-bar trackpad. The editor reports each caret move back, as a real field does.
    private val trackpadListener get() = latinIME.mKeyboardActionListener
    private fun trackpadOn() {
        trackpadListener.onCustomRequest(helium314.keyboard.keyboard.KeyboardActionListener.CustomAction.TOUCHPAD_ON)
        handleMessages()
    }
    private fun trackpadOff() {
        trackpadListener.onCustomRequest(helium314.keyboard.keyboard.KeyboardActionListener.CustomAction.TOUCHPAD_OFF)
        handleMessages()
    }
    private val trackpadArrows get() = trackpadListener.javaClass.getDeclaredField("trackpadArrows")
        .apply { isAccessible = true }.get(trackpadListener) as Boolean
    private fun trackpadStep(graphemes: Int) {
        val apply = trackpadListener.javaClass.getDeclaredMethod("applyTrackpadSteps",
            helium314.keyboard.keyboard.TrackpadSteps::class.java).apply { isAccessible = true }
        val oldStart = selectionStart
        val oldEnd = selectionEnd
        apply.invoke(trackpadListener, helium314.keyboard.keyboard.TrackpadSteps(graphemes, 0, 0f))
        if (oldStart != selectionStart || oldEnd != selectionEnd)
            latinIME.onUpdateSelection(oldStart, oldEnd, selectionStart, selectionEnd, composingStart, composingEnd)
        handleMessages()
    }

    /**
     * A steady drag on a busy app: each setSelection lands two frames late, and its
     * onUpdateSelection arrives then. The caret must move one way only and end where the finger stops.
     */
    private fun steadyDragOnABusyApp(direction: Int, from: Int = if (direction > 0) 4 else 40): List<Int> {
        setText("the quick brown fox jumps over the lazy dog")
        setCursorPosition(from)
        trackpadOn()
        ShadowInputMethodService.selectionLags = true
        val seen = mutableListOf<Int>()
        fun deliverOne() {
            val moved = ShadowInputMethodService.applyOneSelection() ?: return
            latinIME.onUpdateSelection(moved[0], moved[1], moved[2], moved[3], composingStart, composingEnd)
            handleMessages()
        }
        val apply = trackpadListener.javaClass.getDeclaredMethod("applyTrackpadSteps",
            helium314.keyboard.keyboard.TrackpadSteps::class.java).apply { isAccessible = true }
        repeat(12) { frame ->
            apply.invoke(trackpadListener, helium314.keyboard.keyboard.TrackpadSteps(direction * 2, 0, 0f))
            if (frame % 2 == 1) deliverOne() // the app keeps up with every other frame only
            seen += connection.expectedSelectionStart
        }
        while (ShadowInputMethodService.pendingSelections.isNotEmpty()) { deliverOne(); seen += connection.expectedSelectionStart }
        ShadowInputMethodService.selectionLags = false
        trackpadOff()
        seen += selectionStart
        return seen
    }

    @Test fun aSteadyRightDragMovesOnlyRightAndLandsWhereTheFingerStops() {
        val seen = steadyDragOnABusyApp(+1)
        assertEquals(seen.sorted(), seen, "snapped back: $seen")
        assertEquals(4 + 24, seen.last(), "landed at: $seen")
        assertEquals(4 + 24, connection.expectedSelectionStart)
    }

    @Test fun aSteadyLeftDragMovesOnlyLeftAndLandsWhereTheFingerStops() {
        val seen = steadyDragOnABusyApp(-1)
        assertEquals(seen.sortedDescending(), seen, "snapped back: $seen")
        assertEquals(40 - 24, seen.last(), "landed at: $seen")
        assertEquals(40 - 24, connection.expectedSelectionStart)
    }

    @Test fun aRightDragPastTheEndStopsAtTheEndOnABusyApp() {
        val seen = steadyDragOnABusyApp(+1, from = 30)
        assertEquals(seen.sorted(), seen, "snapped back: $seen")
        assertTrue(seen.all { it <= 43 }, "went past the end: $seen")
        assertEquals(43, seen.last())
    }

    @Test fun aLeftDragPastTheStartStopsAtTheStartOnABusyApp() {
        val seen = steadyDragOnABusyApp(-1, from = 13)
        assertEquals(seen.sortedDescending(), seen, "snapped back: $seen")
        assertTrue(seen.all { it >= 0 }, "went past the start: $seen")
        assertEquals(0, seen.last())
    }

    /**
     * The app reports an old caret after each step (a late, out-of-order update). The drag sets the
     * caret from where it started plus the total travel, the same way in both directions.
     */
    private fun dragWithStaleReports(direction: Int, from: Int): List<Int> {
        setText("the quick brown fox jumps over the lazy dog")
        setCursorPosition(from)
        trackpadOn()
        val seen = mutableListOf<Int>()
        val apply = trackpadListener.javaClass.getDeclaredMethod("applyTrackpadSteps",
            helium314.keyboard.keyboard.TrackpadSteps::class.java).apply { isAccessible = true }
        var previous = from
        repeat(8) {
            apply.invoke(trackpadListener, helium314.keyboard.keyboard.TrackpadSteps(direction * 3, 0, 0f))
            // the editor answers with the caret from the step before
            latinIME.onUpdateSelection(selectionStart, selectionEnd, previous, previous, composingStart, composingEnd)
            handleMessages()
            previous = selectionStart
            seen += selectionStart
        }
        trackpadOff()
        seen += selectionStart
        return seen
    }

    @Test fun staleCaretReportsDoNotPullARightDragBack() {
        val seen = dragWithStaleReports(+1, 4)
        assertEquals((1..8).map { 4 + 3 * it } + (4 + 24), seen)
    }

    @Test fun staleCaretReportsDoNotPullALeftDragBack() {
        val seen = dragWithStaleReports(-1, 40)
        assertEquals((1..8).map { 40 - 3 * it } + (40 - 24), seen)
    }

    @Test fun aDragThatHitsTheEndComesBackAtOnce() {
        setText("one two three")
        setCursorPosition(10)
        trackpadOn()
        trackpadStep(20)
        assertEquals(13, selectionStart)
        trackpadStep(-2)
        assertEquals(11, selectionStart, "travel past the end is not stored up")
        trackpadOff()
    }

    @Test fun trackpadMovesLeftThenRight() {
        setText("hello world")
        trackpadOn()
        assertEquals(false, trackpadArrows, "a normal field uses setSelection, not arrow keys")
        trackpadStep(-3)
        assertEquals(8, selectionStart)
        trackpadStep(-2)
        assertEquals(6, selectionStart)
        trackpadStep(2)
        assertEquals(8, selectionStart)
        trackpadStep(1)
        trackpadStep(1)
        assertEquals(10, selectionStart)
        assertEquals(10, connection.expectedSelectionStart)
        trackpadOff()
        assertEquals(10, selectionStart)
        assertEquals("hello world", text)
    }

    @Test fun trackpadMovesRightFromTheMiddle() {
        setText("one two three")
        setCursorPosition(2)
        trackpadOn()
        trackpadStep(4)
        assertEquals(6, selectionStart)
        trackpadStep(8)
        assertEquals(13, selectionStart, "stops at the end of the text")
        trackpadStep(-1)
        assertEquals(12, selectionStart)
        trackpadOff()
    }

    @Test fun trackpadDragDoesNotReopenTheWordUnderTheCaret() {
        setText("hello world")
        trackpadOn()
        trackpadStep(-4)
        trackpadStep(2)
        trackpadStep(-1)
        trackpadStep(1)
        assertEquals(-1, composingStart, "no composing region while the finger is down")
        assertEquals(9, selectionStart)
        trackpadOff()
    }

    @Test fun trackpadArrowFallbackMovesBothWays() {
        currentInputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
        setText("hello world")
        trackpadOn()
        assertEquals(true, trackpadArrows)
        trackpadStep(-3)
        assertEquals(8, selectionStart)
        trackpadStep(2)
        assertEquals(10, selectionStart)
        assertEquals(10, connection.expectedSelectionStart)
        trackpadStep(-1)
        assertEquals(9, selectionStart)
        assertEquals(-1, composingStart)
        trackpadOff()
        currentInputType = InputType.TYPE_CLASS_TEXT
    }

    @Test fun trackpadKeepsGraphemesWhole() {
        setText("a\uD83D\uDE00b")
        trackpadOn()
        trackpadStep(-1)
        assertEquals(3, selectionStart)
        trackpadStep(-1)
        assertEquals(1, selectionStart, "the emoji is one step")
        trackpadStep(1)
        assertEquals(3, selectionStart)
        trackpadOff()
    }

}

private var currentScript = ScriptUtils.SCRIPT_LATIN
internal var shadowKeyboard: helium314.keyboard.keyboard.Keyboard? = null
private val shadowKeyboardView: MainKeyboardView = Mockito.mock(MainKeyboardView::class.java)
private val messages = mutableListOf<Message>() // for latinIME / ShadowInputMethodService
private val delayedMessages = mutableListOf<Message>() // for latinIME / ShadowInputMethodService

// Shadows are handled by Robolectric. @Implementation overrides built-in functionality.
// This is used for avoiding crashes (LocaleManagerCompat, InputMethodManager, KeyboardSwitcher)
// and for simulating system stuff (InputMethodService for controlling the InputConnection, which
// more or less is the contents of the text field), and for setting the current script in
// KeyboardSwitcher without having to care about InputMethodSubtypes

@Implements(Handler::class)
class ShadowHandler {
    @Implementation
    fun sendMessage(message: Message) {
        messages.add(message)
    }
    @Implementation
    fun sendMessageDelayed(message: Message, delay: Long) {
        delayedMessages.add(message)
    }
}

@Implements(KeyboardSwitcher::class)
class ShadowKeyboardSwitcher {
    @Implementation
    // One view for the whole test, so a keyboard installed on it stays installed.
    fun getMainKeyboardView(): MainKeyboardView {
        val view = shadowKeyboardView
        val keyboard = shadowKeyboard
        if (keyboard != null) Mockito.`when`(view.keyboard).thenReturn(keyboard)
        return view
    }
    @Implementation
    // only affects view
    fun setKeyboard(keyboardId: Int, toggleState: KeyboardSwitcher.KeyboardSwitchState) = Unit
    @Implementation
    // only affects view
    fun setOneHandedModeEnabled(enabled: Boolean, force: Boolean) = Unit
    @Implementation
    fun getCurrentKeyboardScript() = currentScript
}

@Implements(DictionaryFacilitatorImpl::class)
class ShadowFacilitator2 {
    @Implementation
    fun addToUserHistory(suggestion: String, wasAutoCapitalized: Boolean,
                         ngramContext: NgramContext, timeStampInSeconds: Long,
                         blockPotentiallyOffensive: Boolean) {
        lastAddedWord = suggestion
    }
    @Implementation
    fun recorrectionGuess(word: String): String? = guesses[word]
    companion object {
        var lastAddedWord = ""
        val guesses = HashMap<String, String>()
    }
}
