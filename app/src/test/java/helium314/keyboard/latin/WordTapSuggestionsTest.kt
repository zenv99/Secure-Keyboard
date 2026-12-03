// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.text.InputType
import android.view.inputmethod.EditorInfo
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardId
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardMode
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.KeyboardBuilder
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.keyboard.internal.UniqueKeysCache
import helium314.keyboard.latin.utils.SubtypeUtilsAdditional
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestedWords
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Zen (1.0.27): after typing, tapping a word that is already in the field must show correction
 * candidates in the strip, and tapping one replaces the word. The caret move arrives as an
 * onUpdateSelection; the keyboard reopens the word it touches (restartSuggestionsOnWordTouchedByCursor).
 *
 * The dictionary-free tests run everywhere. The candidate test needs the native dictionary
 * library and skips when the unit-test JVM does not have it.
 */
@RunWith(StallGuardRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowKeyboardSwitcher::class,
    ShadowFacilitator2::class,
])
class WordTapSuggestionsTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val dictionary: DictionaryFacilitator
        get() {
            val f = LatinIME::class.java.getDeclaredField("mDictionaryFacilitator"); f.isAccessible = true
            return f.get(latinIME) as DictionaryFacilitator
        }

    /** The strip's lookups need a keyboard, as on a phone. */
    private fun buildKeyboard(): Keyboard {
        val editorInfo = EditorInfo(); editorInfo.inputType = InputType.TYPE_CLASS_TEXT
        val subtype = SubtypeUtilsAdditional.createEmojiCapableAdditionalSubtype(Locale.US, "qwerty", true)
        val p = KeyboardLayoutSet.Params()
        fun set(name: String, v: Any) { KeyboardLayoutSet.Params::class.java.getDeclaredField(name).apply { isAccessible = true }.set(p, v) }
        set("editorInfo", editorInfo)
        set("subtype", helium314.keyboard.latin.RichInputMethodSubtype.get(subtype))
        KeyboardLayoutSet.Params::class.java.getDeclaredField("keyboardWidth").apply { isAccessible = true }.setInt(p, 1080)
        KeyboardLayoutSet.Params::class.java.getDeclaredField("keyboardHeight").apply { isAccessible = true }.setInt(p, 600)
        p.mode = KeyboardMode.TEXT
        val b = KeyboardBuilder(latinIME, KeyboardParams(UniqueKeysCache.NO_CACHE)); b.load(KeyboardId(KeyboardElement.ALPHABET, p))
        return b.build()
    }

    private var addons: Map<java.lang.reflect.Field, Any?> = emptyMap()

    @BeforeTest fun reset() {
        ShadowInputMethodService.reset()
        // The typing add-ons are process-wide; give them back as found so other tests see the same defaults.
        addons = TypingAddons::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && !java.lang.reflect.Modifier.isFinal(it.modifiers) && it.type == java.lang.Boolean.TYPE }
            .onEach { it.isAccessible = true }
            .associateWith { it.get(null) }
    }

    @kotlin.test.AfterTest fun restoreAddons() {
        addons.forEach { (field, value) -> field.set(null, value) }
    }

    private fun start(inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, options: Int = EditorInfo.IME_ACTION_NONE) {
        ShadowInputMethodService.currentInputType = inputType
        ShadowInputMethodService.currentImeOptions = options
        val info = EditorInfo()
        info.inputType = inputType
        info.imeOptions = options
        latinIME.mHandler.onStartInput(info, false)
        latinIME.mHandler.onStartInputView(info, true)
        ShadowLooper.idleMainLooper()
        KeyboardSwitcher.getInstance().useKeyboardForTest(buildKeyboard())
    }

    private fun type(text: String) {
        for (ch in text) {
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(ch.code))
            ShadowLooper.idleMainLooper()
        }
    }

    /** The app moves the caret, as it does for a finger tap. */
    private fun tap(position: Int) {
        val oldStart = ShadowInputMethodService.selectionStart
        val oldEnd = ShadowInputMethodService.selectionEnd
        ShadowInputMethodService.selectionStart = position
        ShadowInputMethodService.selectionEnd = position
        latinIME.onUpdateSelection(oldStart, oldEnd, position, position, -1, -1)
        settle()
    }

    /** The suggestion lookup runs on the keyboard's own thread, whose looper Robolectric keeps paused. */
    private fun idleLookupThread() {
        val logic = latinIME.mInputLogic
        val handlerField = logic.javaClass.getDeclaredField("mInputLogicHandler").apply { isAccessible = true }
        val inputLogicHandler = handlerField.get(logic)
        val nonUi = inputLogicHandler.javaClass.getDeclaredField("mNonUIThreadHandler").apply { isAccessible = true }
            .get(inputLogicHandler) as android.os.Handler
        org.robolectric.Shadows.shadowOf(nonUi.looper).idle()
    }

    /** An app that does not report the caret (X sends -1) while the editor itself has it. */
    private fun tapWithoutReportedSelection(position: Int) {
        val oldStart = ShadowInputMethodService.selectionStart
        val oldEnd = ShadowInputMethodService.selectionEnd
        ShadowInputMethodService.selectionStart = position
        ShadowInputMethodService.selectionEnd = position
        latinIME.onUpdateSelection(oldStart, oldEnd, -1, -1, -1, -1)
        settle()
    }

    private fun settle(ms: Long = 1500) {
        ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
        repeat(6) {
            idleLookupThread()
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        }
    }

    private fun loadDictionary(): Boolean {
        return try {
            dictionary.resetDictionaries(latinIME, Locale.US, false, false, false, true, "", latinIME)
            dictionary.waitForLoadingMainDictionaries(30, TimeUnit.SECONDS)
            dictionary.hasAtLeastOneInitializedMainDictionary()
        } catch (_: Throwable) {
            false
        }
    }

    /** Misspellings this tree leaves as typed; the first one that survives typing is the word the tests tap. */
    private val slips = listOf("charistics", "beachead", "jewllery", "enameld", "correcters", "weaponary")

    private fun typeSentenceAndFindSlip(): String {
        TypingAddons.setDefaults()
        TypingAddons.misspellRescue = false
        type("see the " + slips.joinToString(" ") + " now ")
        val field = ShadowInputMethodService.text
        println("TAP field='$field'")
        val kept = slips.firstOrNull { field.contains(it) }
        assumeTrue("every slip was auto-corrected by this tree: $field", kept != null)
        return kept!!
    }

    private fun shown(): List<String> {
        val words: SuggestedWords = latinIME.mInputLogic.mSuggestedWords
        return (0 until words.size).map { words.getWord(it) }
    }

    @Test fun tappingAWordReopensItAndAPickedSuggestionReplacesIt() {
        start()
        val slip = typeSentenceAndFindSlip()
        val before = ShadowInputMethodService.text
        tap(before.indexOf(slip) + 3)
        // The word under the caret is the composing word again, with the typed word in the strip.
        assertEquals(slip, ShadowInputMethodService.composingText)
        assertTrue(shown().contains(slip), shown().toString())
        latinIME.pickSuggestionManually(SuggestedWordInfo(
            "fixed", "", SuggestedWordInfo.MAX_SCORE, SuggestedWordInfo.KIND_CORRECTION,
            Dictionary.DICTIONARY_HARDCODED, SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE, null))
        settle(200)
        val after = ShadowInputMethodService.text
        assertEquals(before.replace(slip, "fixed"), after.replace("  ", " "))
    }

    @Test fun tappingAMisspelledWordShowsCandidates() {
        start()
        assumeTrue("native dictionary not available in this JVM", loadDictionary())
        for (t in 0 until 150) { // the strip's word list is built in the background
            if (dictionary.mainVocabState().startsWith("fresh")) break
            Thread.sleep(200); ShadowLooper.idleMainLooper()
        }
        val slip = typeSentenceAndFindSlip()
        tap(ShadowInputMethodService.text.indexOf(slip) + 3)
        val candidates = shown()
        println("TAP slip=$slip candidates=$candidates composing='${ShadowInputMethodService.composingText}'")
        assertEquals(slip, ShadowInputMethodService.composingText)
        assertTrue(candidates.size > 1, "no candidates for a tapped misspelling: $candidates")
    }

    @Test fun tappingAWordInAnAppThatReportsNoSelectionStillShowsCandidates() {
        start()
        assumeTrue("native dictionary not available in this JVM", loadDictionary())
        for (t in 0 until 150) {
            if (dictionary.mainVocabState().startsWith("fresh")) break
            Thread.sleep(200); ShadowLooper.idleMainLooper()
        }
        val slip = typeSentenceAndFindSlip()
        tapWithoutReportedSelection(ShadowInputMethodService.text.indexOf(slip) + 3)
        assertEquals(slip, ShadowInputMethodService.composingText)
        assertTrue(shown().size > 1, shown().toString())
    }

    @Test fun aReportOfNoSelectionWhileTypingKeepsTheWord() {
        start()
        TypingAddons.setDefaults()
        type("hello wor")
        // X sends -1 after every letter; the word being typed must stay composing.
        latinIME.onUpdateSelection(9, 9, -1, -1, -1, -1)
        settle(100)
        assertEquals("wor", ShadowInputMethodService.composingText)
    }

    @Test fun tappingTheStartOfTheFirstWordReopensIt() {
        start()
        TypingAddons.setDefaults()
        type("seee the world now ")
        val typed = ShadowInputMethodService.text
        tap(0)
        // A caret at 0 with text after it is a tap, not the app clearing the box.
        assertEquals(typed.substringBefore(' '), ShadowInputMethodService.composingText)
    }

    @Test fun aPasswordFieldNeverReopensWords() {
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        type("secretword ")
        val at = ShadowInputMethodService.text.indexOf("secretword")
        assertEquals(false, helium314.keyboard.latin.settings.Settings.getValues().needsToLookupSuggestions())
        tap(at + 3)
        assertEquals("", ShadowInputMethodService.composingText)
    }

    @Test fun aNumberFieldNeverReopensWords() {
        start(InputType.TYPE_CLASS_NUMBER)
        type("123456 ")
        assertEquals(false, helium314.keyboard.latin.settings.Settings.getValues().needsToLookupSuggestions())
        tap(3)
        assertEquals("", ShadowInputMethodService.composingText)
    }
}
