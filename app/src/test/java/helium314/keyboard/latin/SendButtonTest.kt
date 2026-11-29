// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.text.InputType
import android.view.inputmethod.EditorInfo
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import helium314.keyboard.StallGuardRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * After typing, the big button sends. Dictation's send uses the same action.
 * Neither path asks the keyboard to hide.
 */
@RunWith(StallGuardRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowKeyboardSwitcher::class,
    ShadowFacilitator2::class,
])
class SendButtonTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)

    @BeforeTest fun reset() {
        LatinIME.hideRequestsForTest = 0
        LatinIME.hideWindowsForTest = 0
        ShadowInputMethodService.reset()
    }

    @Test fun typedChatTextSendsAndDoesNotHide() {
        startField(whatsAppOptions(), chatInput())
        type("hello")
        val hides = LatinIME.hideRequestsForTest
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
        assertEquals(hides, LatinIME.hideRequestsForTest)
    }

    @Test fun anEmojiAloneShowsSendAndSends() {
        // Zen (Nov 28): Send failed with only an emoji in the box (Keyline). An emoji is text.
        ShadowInputMethodService.currentPackageName = "app.keyline.chat"
        startField(whatsAppOptions(), chatInput())
        latinIME.onTextInput("\uD83D\uDE00")
        ShadowLooper.idleMainLooper()
        assertEquals("\uD83D\uDE00", ShadowInputMethodService.text)
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
    }

    @Test fun declaredSendThatLeavesTheTextTriesEnterAndDropsANewline() {
        // Flutter returns true and ignores Send. The enter key is still tried. If that
        // key only inserts a newline, the newline is removed and the keyboard stays up.
        ShadowInputMethodService.editorActionIgnoresText = true
        startField(whatsAppOptions(), chatInput())
        type("hello")
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
        assertTrue(ShadowInputMethodService.enterPresses >= 1)
        assertEquals("hello", ShadowInputMethodService.text)
        assertStillShown()
    }

    @Test fun xComposeEnterThatOnlyAddsANewlineIsRemoved() {
        // Compose Default multiline: unspecified action, no-enter flag. Enter inserts a newline.
        val x = EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        ShadowInputMethodService.editorActionHandled = false
        startField(x, chatInput())
        type("hello")
        latinIME.onSendKey()
        assertEquals("hello", ShadowInputMethodService.text)
        assertTrue(ShadowInputMethodService.enterPresses >= 1)
        assertStillShown()
    }

    @Test fun ignoredSendFallsBackToEnterOnlyWhenTheFieldDeclaredNoAction() {
        for (action in listOf(EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_UNSPECIFIED, EditorInfo.IME_ACTION_SEND)) {
            ShadowInputMethodService.reset()
            LatinIME.hideRequestsForTest = 0
            ShadowInputMethodService.editorActionHandled = false
            startField(action or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI, chatInput())
            type("hello")
            latinIME.onSendKey()
            if (action == EditorInfo.IME_ACTION_SEND) {
                assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
                assertTrue(ShadowInputMethodService.enterPresses >= 1)
                assertEquals("hello", ShadowInputMethodService.text)
            } else {
                // No declared action. Send is still offered. On this multiline field the
                // enter key only added a newline, so that newline is removed.
                assertEquals(EditorInfo.IME_ACTION_SEARCH, ShadowInputMethodService.lastEditorAction)
                assertTrue(ShadowInputMethodService.enterPresses >= 1)
                assertEquals("hello", ShadowInputMethodService.text)
            }
            assertStillShown()
        }
    }

    @Test fun urlBarGoesAndSearchSearches() {
        startField(EditorInfo.IME_ACTION_GO, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        type("example.com")
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_GO, ShadowInputMethodService.lastEditorAction)
        assertEquals(0, ShadowInputMethodService.enterPresses)
        assertStillShown()
        ShadowInputMethodService.reset()
        LatinIME.hideRequestsForTest = 0
        startField(EditorInfo.IME_ACTION_SEARCH, InputType.TYPE_CLASS_TEXT)
        type("kittens")
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_SEARCH, ShadowInputMethodService.lastEditorAction)
        assertEquals(0, ShadowInputMethodService.enterPresses)
        assertStillShown()
    }

    @Test fun unknownSelectionDoesNotDropTheWordBeingTyped() {
        val x = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        startField(x, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        type("teh")
        latinIME.onUpdateSelection(3, 3, -1, -1, -1, -1)
        ShadowLooper.idleMainLooper()
        latinIME.onEvent(helium314.keyboard.event.Event.createEventForCodePointFromUnknownSource(' '.code))
        ShadowLooper.idleMainLooper()
        val text = ShadowInputMethodService.text.lowercase()
        assertTrue(text.contains("teh") || text.contains("the"), text)
    }

    @Test fun lostSelectionStillDoesNotLeaveANewline() {
        // No declared action. Enter is the only signal, and on this field it only adds a newline.
        val x = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        ShadowInputMethodService.editorActionHandled = false
        startField(x, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        type("hello")
        latinIME.onUpdateSelection(5, 5, -1, -1, -1, -1)
        ShadowLooper.idleMainLooper()
        latinIME.onSendKey()
        assertEquals("hello", ShadowInputMethodService.text)
        assertTrue(ShadowInputMethodService.enterPresses >= 1)
        assertEquals(EditorInfo.IME_ACTION_SEARCH, ShadowInputMethodService.lastEditorAction)
        assertStillShown()
    }

    @Test fun searchFieldShowsSendAfterOneLetterAndMicWhenCleared() {
        startField(EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_ENTER_ACTION, InputType.TYPE_CLASS_TEXT)
        type("s")
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        latinIME.onEvent(Event.createSoftwareKeypressEvent(
            KeyCode.DELETE, 0, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false,
        ))
        ShadowLooper.idleMainLooper()
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
    }

    @Test fun silentFieldUsesExtractedTextWhenSelectionIsNeverReported() {
        val options = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        startField(options, InputType.TYPE_CLASS_TEXT)
        type("s")
        ShadowInputMethodService.cursorReadsReturnNull = true
        ShadowInputMethodService.extractedTextIncludesContents = true
        val info = EditorInfo()
        info.inputType = InputType.TYPE_CLASS_TEXT
        info.imeOptions = options
        info.initialSelStart = -1
        info.initialSelEnd = -1
        latinIME.mHandler.onStartInput(info, true)
        latinIME.mHandler.onStartInputView(info, true)
        ShadowLooper.idleMainLooper()
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        ShadowInputMethodService.text = ""
        latinIME.mHandler.onStartInput(info, true)
        latinIME.mHandler.onStartInputView(info, true)
        ShadowLooper.idleMainLooper()
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
    }

    @Test fun emptyFieldDoesNotSend() {
        startField(whatsAppOptions(), chatInput())
        latinIME.onSendKey()
        assertNull(ShadowInputMethodService.lastEditorAction)
        assertEquals(0, LatinIME.hideRequestsForTest)
    }

    @Test fun dictationInsertsTextAndDoesNotSendOrHide() {
        startField(whatsAppOptions(), chatInput())
        latinIME.onDictatedText("on my way")
        latinIME.onDictationSessionFinished(true)
        assertEquals("on my way", ShadowInputMethodService.text.trim())
        assertEquals(0, ShadowInputMethodService.editorActionCount)
        assertNull(ShadowInputMethodService.lastEditorAction)
        assertStillShown()
    }

    @Test fun lateDictatedWordsAfterTheAppSentAndClearedTheBoxAreDropped() {
        // Zen (Nov 28, Keyline): he sent with the app's own button while the hold was finishing;
        // the last words came back into the empty box.
        startField(whatsAppOptions(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("on my way")
        assertEquals("on my way", ShadowInputMethodService.text.trim())
        latinIME.releaseHoldForTest()
        // The app sent and cleared the box.
        ShadowInputMethodService.text = ""
        ShadowInputMethodService.selectionStart = 0
        ShadowInputMethodService.selectionEnd = 0
        ShadowInputMethodService.composingStart = -1
        ShadowInputMethodService.composingEnd = -1
        latinIME.onFieldClearedByApp()
        latinIME.onDictatedText("see you soon")
        latinIME.onDictationSessionFinished(true)
        assertEquals("", ShadowInputMethodService.text)
        // The next hold types normally again.
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("thanks")
        latinIME.onDictationSessionFinished(true)
        assertEquals("thanks", ShadowInputMethodService.text.trim())
    }

    @Test fun aTailThatRepeatsTheLastSentenceAfterReleaseIsTypedOnce() {
        // Zen (Nov 28): the last sentence of a dictation came out twice.
        startField(whatsAppOptions(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("Can you use the same process as Claude")
        latinIME.onDictatedText("because his process was better than yours? It was better than yours")
        latinIME.releaseHoldForTest()
        latinIME.onDictatedText("It was better than yours.")
        latinIME.onDictationSessionFinished(true)
        assertEquals(
            "Can you use the same process as Claude because his process was better than yours? It was better than yours",
            ShadowInputMethodService.text.trim(),
        )
    }

    @Test fun theSameWordsSpokenAgainWhileTheHoldIsDownAreKept() {
        startField(whatsAppOptions(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("see you at nine")
        latinIME.onDictatedText("see you at nine")
        latinIME.releaseHoldForTest()
        latinIME.onDictationSessionFinished(true)
        assertEquals("see you at nine see you at nine", ShadowInputMethodService.text.trim())
    }

    @Test fun lateWordsAfterOurOwnSendTapAreDroppedEvenIfTheAppNeverReportsTheClear() {
        // Zen (Nov 28): after sending a dictation, text appeared in the box again.
        startField(whatsAppOptions(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("on my way")
        latinIME.releaseHoldForTest()
        ShadowLooper.idleMainLooper()
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
        // The app cleared the box without a selection update reaching the keyboard.
        ShadowInputMethodService.text = ""
        ShadowInputMethodService.selectionStart = 0
        ShadowInputMethodService.selectionEnd = 0
        ShadowInputMethodService.composingStart = -1
        ShadowInputMethodService.composingEnd = -1
        latinIME.onDictatedText("see you soon")
        latinIME.onDictatedText("on my way, see you soon")
        latinIME.onDictationSessionFinished(true)
        assertEquals("", ShadowInputMethodService.text)
    }

    @Test fun aSendTapThatTheAppIgnoredDoesNotDropTheLateWords() {
        ShadowInputMethodService.editorActionIgnoresText = true
        startField(whatsAppOptions(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("on my way")
        latinIME.releaseHoldForTest()
        ShadowLooper.idleMainLooper()
        latinIME.onSendKey()
        latinIME.onDictatedText("see you soon")
        latinIME.onDictationSessionFinished(true)
        assertEquals("on my way see you soon", ShadowInputMethodService.text.trim())
    }

    private fun noActionMultiline() = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION

    private fun learnedBoxes(): Set<String> =
        latinIME.prefs().getStringSet(helium314.keyboard.voice.NoSendFields.PREF, null) ?: emptySet()

    @Test fun whatsAppDictateThenSendStillSendsAndNothingIsLearned() {
        // Baseline Zen confirmed on his phone (Nov 28): a standard EditText that declares Send.
        ShadowInputMethodService.currentPackageName = "com.whatsapp"
        startField(whatsAppOptions(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("on my way")
        latinIME.releaseHoldForTest()
        latinIME.onDictationSessionFinished(true)
        ShadowLooper.idleMainLooper()
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
        assertEquals("", ShadowInputMethodService.text.trim())
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        assertTrue(learnedBoxes().isEmpty(), "learned: " + learnedBoxes())
        // the next dictation types normally
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("thanks")
        latinIME.onDictationSessionFinished(true)
        assertEquals("thanks", ShadowInputMethodService.text.trim())
    }

    @Test fun aSendTapTheAppIgnoresIsLearnedAfterOneTry() {
        ShadowInputMethodService.currentPackageName = "org.example.chat"
        ShadowInputMethodService.editorActionIgnoresText = true
        startField(noActionMultiline(), chatInput())
        type("hello")
        latinIME.onSendKey()
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        assertEquals(1, learnedBoxes().size)
    }

    @Test fun aSendTapWhileADictationIsStillRunningIsNotLearnedAsIgnored() {
        // Zen (Nov 28): after dictating, Send did not send. A tap made while the last words are
        // still being decoded must not turn Send into the mic for that app.
        ShadowInputMethodService.currentPackageName = "org.example.chat"
        ShadowInputMethodService.editorActionIgnoresText = true
        startField(noActionMultiline(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.onDictatedText("on my way")
        latinIME.releaseHoldForTest()
        ShadowLooper.idleMainLooper()
        latinIME.onSendKey()
        latinIME.onDictatedText("see you soon")
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        latinIME.onDictationSessionFinished(true)
        assertTrue(learnedBoxes().isEmpty(), "learned: " + learnedBoxes())
    }

    @Test fun aClearSeenWhileTheHoldIsDownNeverDropsTheDictation() {
        // Zen (Nov 28): "missing dictation occasionally, completely".
        startField(whatsAppOptions(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.onFieldClearedByApp() // before any words, finger still down
        latinIME.onDictatedText("are you coming")
        latinIME.onFieldClearedByApp() // finger still down
        latinIME.onDictatedText("over tonight")
        latinIME.releaseHoldForTest()
        latinIME.onDictationSessionFinished(true)
        assertEquals("are you coming over tonight", ShadowInputMethodService.text.trim())
    }

    @Test fun aClearAfterReleaseWithNoWordsYetDoesNotDropThem() {
        startField(whatsAppOptions(), chatInput())
        latinIME.startDictationSessionForTest()
        latinIME.releaseHoldForTest()
        latinIME.onFieldClearedByApp()
        latinIME.onDictatedText("on my way")
        latinIME.onDictationSessionFinished(true)
        assertEquals("on my way", ShadowInputMethodService.text.trim())
    }

    @Test fun aSecondHoldAppendsAndStillDoesNotSend() {
        startField(whatsAppOptions(), chatInput())
        latinIME.onDictatedText("on my way")
        latinIME.onDictationSessionFinished(true)
        latinIME.onDictatedText("thanks")
        latinIME.onDictationSessionFinished(true)
        assertEquals("on my way thanks", ShadowInputMethodService.text.trim())
        assertEquals(0, ShadowInputMethodService.editorActionCount)
        assertStillShown()
    }

    @Test fun dictationMakesTheButtonSendUntilTheFieldIsEmpty() {
        startField(whatsAppOptions(), chatInput())
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
        latinIME.onDictatedText("hello")
        latinIME.onDictationSessionFinished(true)
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        latinIME.onDictatedText("again")
        latinIME.onDictationSessionFinished(true)
        assertEquals("hello again", ShadowInputMethodService.text.trim())
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        assertEquals(0, ShadowInputMethodService.editorActionCount)
        repeat(ShadowInputMethodService.text.length + 2) {
            if (ShadowInputMethodService.text.isEmpty()) return@repeat
            latinIME.onEvent(Event.createSoftwareKeypressEvent(
                KeyCode.DELETE, 0, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false,
            ))
            ShadowLooper.idleMainLooper()
        }
        assertEquals("", ShadowInputMethodService.text)
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
    }

    /**
     * The grace that keeps Send after a dictated insert must end on the user's own edit,
     * not on a timer. Robolectric's clock does not advance, so a timer alone would keep Send.
     */
    @Test fun deletingDictationRightAwayBringsTheMicBackWithoutWaiting() {
        startField(whatsAppOptions(), chatInput())
        latinIME.onDictatedText("hi")
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        repeat(4) {
            if (ShadowInputMethodService.text.isEmpty()) return@repeat
            latinIME.onEvent(Event.createSoftwareKeypressEvent(
                KeyCode.DELETE, 0, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false,
            ))
            // No looper idle and no clock advance between deletes.
        }
        ShadowLooper.idleMainLooper()
        assertEquals("", ShadowInputMethodService.text)
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
        assertEquals(0, ShadowInputMethodService.editorActionCount)
    }

    @Test fun oneShortTapAfterDictationSendsExactlyOnce() {
        startField(whatsAppOptions(), chatInput())
        latinIME.onDictatedText("hello")
        latinIME.onDictationSessionFinished(true)
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        latinIME.onSendKey()
        assertEquals(1, ShadowInputMethodService.editorActionCount)
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
        assertStillShown()
    }

    @Test fun doneFieldDictationDoesNotSendDone() {
        startField(EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chatInput())
        latinIME.onDictatedText("hello")
        latinIME.onDictationSessionFinished(true)
        assertEquals(0, ShadowInputMethodService.editorActionCount)
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
        assertEquals(1, ShadowInputMethodService.editorActionCount)
        assertStillShown()
    }

    @Test fun prefilledTextShowsSendAndATapDoesNotLeaveANewline() {
        val message = "Your driver is arriving"
        ShadowInputMethodService.text = message
        ShadowInputMethodService.selectionStart = message.length
        ShadowInputMethodService.selectionEnd = message.length
        ShadowInputMethodService.editorActionHandled = false
        val options = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        startField(options, chatInput(), message.length)
        assertEquals(true, LatinIME.voiceKeyIsSendForTest)
        latinIME.onSendKey()
        assertEquals(message, ShadowInputMethodService.text)
        assertTrue(ShadowInputMethodService.enterPresses >= 1)
        assertEquals(EditorInfo.IME_ACTION_SEARCH, ShadowInputMethodService.lastEditorAction)
        assertStillShown()
    }

    @Test fun anUnreadableOrZeroWidthFieldShowsTheMic() {
        ShadowInputMethodService.cursorReadsReturnNull = true
        val options = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        startField(options, chatInput(), -1)
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
        ShadowInputMethodService.cursorReadsReturnNull = false
        ShadowInputMethodService.text = "\u200B"
        ShadowInputMethodService.selectionStart = 1
        ShadowInputMethodService.selectionEnd = 1
        startField(options, chatInput(), 1)
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
        ShadowInputMethodService.text = "   "
        ShadowInputMethodService.selectionStart = 3
        ShadowInputMethodService.selectionEnd = 3
        startField(options, chatInput(), 3)
        assertEquals(false, LatinIME.voiceKeyIsSendForTest)
    }

    @Test fun doneFieldStillSendsSoDictationDoesNotCloseTheKeyboard() {
        startField(EditorInfo.IME_ACTION_DONE, chatInput())
        type("hello")
        val hides = LatinIME.hideRequestsForTest
        latinIME.onSendKey()
        assertEquals(EditorInfo.IME_ACTION_SEND, ShadowInputMethodService.lastEditorAction)
        assertEquals(hides, LatinIME.hideRequestsForTest)
    }

    /**
     * Zen (Nov 27): "ensure correctness across all apps". One row per kind of text box apps
     * report to a keyboard. Each row says what the big key must be after typing, and what a tap
     * on it must do. "send" reaches the app (an editor action or an Enter key). "mic" changes
     * nothing in the box. Every row is a real third-party package, so the per-app rules apply.
     */
    @Test fun everyKindOfAppTextBoxGetsTheRightBigKey() {
        val text = InputType.TYPE_CLASS_TEXT
        val multi = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val chat = chatInput()
        data class Row(val name: String, val pkg: String, val options: Int, val type: Int, val send: Boolean)
        val rows = listOf(
            Row("chat that declares Send", "org.example.chat", whatsAppOptions(), chat, true),
            Row("one-line box that declares Send", "org.example.sms", EditorInfo.IME_ACTION_SEND, text, true),
            Row("declares Done", "org.example.mail", EditorInfo.IME_ACTION_DONE, multi, true),
            Row("search box", "org.example.shop", EditorInfo.IME_ACTION_SEARCH, text, true),
            Row("address bar", "org.example.browser", EditorInfo.IME_ACTION_GO,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, true),
            Row("one-line box, no action", "org.example.form", EditorInfo.IME_ACTION_UNSPECIFIED, text, true),
            Row("chat, no action", "com.shopee.ph", EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chat, false),
            Row("compose, unspecified, no-enter flag", "com.twitter.android",
                EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chat, false),
            Row("multiline, unspecified", "com.anthropic.claude", EditorInfo.IME_ACTION_UNSPECIFIED, multi, false),
            Row("chat that sends on Enter, no action", "com.grabtaxi.passenger",
                EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chat, true),
            Row("mail body", "com.google.android.gm", EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
                multi or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, false),
        )
        val wrong = ArrayList<String>()
        for (row in rows) {
            ShadowInputMethodService.reset()
            ShadowInputMethodService.currentPackageName = row.pkg
            startField(row.options, row.type)
            type("hello")
            ShadowLooper.idleMainLooper()
            val face = LatinIME.voiceKeyIsSendForTest
            latinIME.onSendKey()
            ShadowLooper.idleMainLooper()
            val reached = ShadowInputMethodService.editorActionCount > 0 || ShadowInputMethodService.enterPresses > 0
            if (row.send) {
                if (!face) wrong.add("${row.name}: showed the mic, want Send")
                if (!reached) wrong.add("${row.name}: Send tap reached nothing")
            } else {
                if (face) wrong.add("${row.name}: showed Send, want the mic")
                if (reached) wrong.add("${row.name}: tap sent an action or Enter")
                if (ShadowInputMethodService.text != "hello") wrong.add("${row.name}: text became '${ShadowInputMethodService.text}'")
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    private fun startField(imeOptions: Int, inputType: Int, initialSel: Int = 0) {
        ShadowInputMethodService.currentInputType = inputType
        ShadowInputMethodService.currentImeOptions = imeOptions
        val info = EditorInfo()
        info.inputType = inputType
        info.imeOptions = imeOptions
        info.initialSelStart = initialSel
        info.initialSelEnd = initialSel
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

    private fun assertStillShown() {
        assertEquals(0, LatinIME.hideRequestsForTest)
        assertEquals(0, LatinIME.hideWindowsForTest)
        assertEquals(true, latinIME.isInputViewShown)
    }

    private fun whatsAppOptions() =
        EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI

    private fun chatInput() =
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
}
