// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.content.ComponentName
import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import helium314.keyboard.event.Event
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.autocorrect.ProximityAutocorrect
import helium314.keyboard.latin.common.Constants
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Arrays

/** On-device latency and a typed sentence. The corrector itself is checked here; the shot shows the field. */
class AutocorrectSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val words = ProximityAutocorrect.ListWords(LEXICON.map {
        ProximityAutocorrect.VocabWord(it, if (it.length <= 4) 200 else 140)
    })

    @After fun close() {
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    @Test fun sentenceAndLatencyOnDevice() {
        assertEquals("don't", fix("dont"))
        assertEquals("receive", fix("recieve"))
        assertEquals("the", fix("teh"))
        assertEquals("I", fix("i"))
        assertEquals(
            "there",
            helium314.keyboard.latin.autocorrect.ContextCorrection.prefer("their", "over") { left, right ->
                words.pairScore(left, right)
            },
        )
        assertNull(ProximityAutocorrect.correct("jordan", words))
        assertNull(ProximityAutocorrect.correct("iPhone", words))

        val typed = Array(400) { i ->
            val word = LEXICON[i % LEXICON.size]
            if (word.length > 4) word[0] + "x" + word.substring(2) else word
        }
        repeat(200) { ProximityAutocorrect.correct(typed[it % typed.size], words) }
        val samples = LongArray(typed.size)
        for (i in typed.indices) {
            val started = System.nanoTime()
            ProximityAutocorrect.correct(typed[i], words)
            samples[i] = System.nanoTime() - started
        }
        Arrays.sort(samples)
        val batchStarted = System.nanoTime()
        repeat(typed.size) { ProximityAutocorrect.correct(typed[it], words) }
        val mean = (System.nanoTime() - batchStarted) / typed.size.toDouble() / 1_000_000.0
        val p50 = samples[samples.size / 2] / 1_000_000.0
        val p95 = samples[(samples.size * 95) / 100] / 1_000_000.0
        println("AUTOCORRECT_DEVICE mean_ms=$mean p50_ms=$p50 p95_ms=$p95")
        // The batch mean is the steady cost. A loaded emulator can put the median just over 1 ms.
        assertTrue("mean $mean p50 $p50 p95 $p95", mean < 1.0 && p50 < 4.0)

        open(KeyboardTestActivity.FIELD_PLAIN)
        val ime = ime()
        for (word in listOf("i", "dont", "recieve", "teh", "message")) {
            type(ime, word)
            space(ime)
            Thread.sleep(80)
        }
        Thread.sleep(200)
        val text = java.util.concurrent.atomic.AtomicReference<String>()
        instrumentation.runOnMainSync {
            text.set(KeyboardTestActivity.instance?.field?.text?.toString().orEmpty())
        }
        println("AUTOCORRECT_FIELD ${text.get()}")
        shot("autocorrect-sentence")
        assertTrue(text.get()!!.isNotBlank())
    }

    /** Zen's own sentences, typed through the real keyboard and dictionary. Logs what each becomes. */
    @Test fun zenSentencesOnDevice() {
        val cases = listOf(
            "i went to the stroe yesterday and bought some grocreies. " to "I went to the store yesterday and bought some groceries.",
            "we should go to the oark after lunch. " to "We should go to the park after lunch.",
            "we should go to the park after lynch. " to "We should go to the park after lunch.",
            "please send me the reoirt today. " to "Please send me the report today.",
            "please send me the reprot today. " to "Please send me the report today.",
            "i went to the store this morning. " to "I went to the store this morning.",
            "i went yi the store this morning. " to "I went to the store this morning.",
            "i bought some milk. " to "I bought some milk.",
            "do you want to meet. " to "Do you want to meet.",
            "are yo coming. " to "Are you coming.",
            "i need a massage today. " to "I need a massage today.",
            "will it cone soon. " to "Will it come soon.",
            "i need a massage after work. " to "I need a massage after work.",
            "i need a masage today. " to "I need a massage today.",
            "i need a massge today. " to "I need a massage today.",
            "i need a massagr today. " to "I need a massage today.",
            "the weaponary is old. " to "The weaponry is old.",
            "that is a priveleges issue. " to "That is a privileges issue.",
        )
        open(KeyboardTestActivity.FIELD_PLAIN)
        val ime = ime()
        var good = 0
        for ((typed, want) in cases) {
            instrumentation.runOnMainSync { KeyboardTestActivity.instance?.field?.setText("") }
            Thread.sleep(150)
            for (token in typed.split(" ").filter { it.isNotEmpty() }) {
                type(ime, token.removeSuffix("."))
                if (token.endsWith(".")) {
                    instrumentation.runOnMainSync {
                        ime.onEvent(Event.createEventForCodePointFromUnknownSource('.'.code))
                    }
                    Thread.sleep(30)
                }
                space(ime)
                Thread.sleep(120)
            }
            Thread.sleep(200)
            val text = java.util.concurrent.atomic.AtomicReference<String>()
            instrumentation.runOnMainSync {
                text.set(KeyboardTestActivity.instance?.field?.text?.toString().orEmpty())
            }
            val got = text.get()!!.trim()
            val ok = got.equals(want, ignoreCase = true)
            if (ok) good++
            println("ZEN_SENTENCE ok=$ok typed='${typed.trim()}' got='$got' want='$want'")
            android.util.Log.i("ZenSentence", "ZEN_SENTENCE ok=$ok typed='${typed.trim()}' got='$got'")
        }
        println("ZEN_SENTENCES passed=$good of ${cases.size}")
        android.util.Log.i("ZenSentence", "ZEN_SENTENCES passed=$good of ${cases.size}")
    }

    /** Real dictionary numbers for the pairs the sentence cases depend on. */
    @Test fun pairScoresOnDevice() {
        open(KeyboardTestActivity.FIELD_PLAIN)
        val ime = ime()
        val pairs = listOf(
            "are" to "you", "are" to "yo", "went" to "to", "went" to "yi", "after" to "lunch", "after" to "lynch",
            "the" to "report", "the" to "relrit", "a" to "massage", "a" to "massacre", "need" to "a",
            "to" to "the", "park" to "after", "go" to "to",
        )
        for ((a, b) in pairs) {
            android.util.Log.i("ZenSentence", "PAIR $a $b score=${ime.pairScoreForTest(a, b)}")
        }
        for (w in listOf("yo", "yi", "lynch", "lunch", "massage", "massacre", "masage", "relrit", "report", "you")) {
            android.util.Log.i("ZenSentence", "WORD $w valid=${ime.validWordForTest(w)}")
        }
    }

    @Test fun bottomRowAndHugEmoji() {
        open(KeyboardTestActivity.FIELD_PLAIN)
        shot("bottom-letters")
        open(KeyboardTestActivity.FIELD_MULTI)
        shot("bottom-multiline")
        open(KeyboardTestActivity.FIELD_WEB)
        shot("bottom-web")
        open(KeyboardTestActivity.FIELD_PLAIN)
        val ime = ime()
        type(ime, "hug")
        val shown = java.util.concurrent.atomic.AtomicReference("")
        val field = java.util.concurrent.atomic.AtomicReference("")
        val end = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < end) {
            instrumentation.runOnMainSync {
                shown.set(ime.joinedSuggestionsForTest())
                field.set(KeyboardTestActivity.instance?.field?.text?.toString().orEmpty())
            }
            if (shown.get()!!.contains("🤗")) break
            Thread.sleep(200)
        }
        println("EMOJI_HUG suggestions=${shown.get()} field=${field.get()}")
        shot("emoji-hug")
        assertTrue(shown.get(), shown.get()!!.contains("🤗"))
        assertTrue(field.get(), field.get()!!.contains("hug", ignoreCase = true))
        assertFalse(field.get()!!.contains("🤗"))
    }

    /** Zen, Nov 30: tap or space-drag back onto a slip, the fix shows, a tap on it replaces the whole word. */
    @Test fun movingBackOntoASlipOffersTheFix() {
        open(KeyboardTestActivity.FIELD_PLAIN)
        val ime = ime()
        // A tap into the word.
        setField("ocet the lazy dog", 2)
        val strip = waitForStrip(ime, "over")
        println("RESUME_TAP strip=${strip.replace('\n', '|')}")
        shot("resume-tap")
        assertTrue("strip after a tap into ocet: $strip", strip.split('\n').contains("over"))
        pick(ime, "over")
        assertEquals("over the lazy dog", fieldText())
        // A space-bar drag that ends on the word.
        setField("I left it ocet", 14)
        drag(ime, -12f)
        val dragged = waitForStrip(ime, "over")
        println("RESUME_DRAG strip=${dragged.replace('\n', '|')} field=${fieldText()}")
        assertTrue("strip after a drag onto ocet: $dragged", dragged.split('\n').contains("over"))
        pick(ime, "over")
        assertEquals("I left it over", fieldText())
        // Typed again, the slip becomes the picked word.
        setField("over the lazy dog ", 18)
        type(ime, "ocet")
        space(ime)
        Thread.sleep(300)
        assertEquals("over the lazy dog over ", fieldText())
    }

    private fun setField(value: String, cursor: Int) {
        instrumentation.runOnMainSync {
            val field = KeyboardTestActivity.instance!!.field!!
            field.setText(value)
            field.setSelection(cursor)
        }
        Thread.sleep(600)
    }

    private fun fieldText(): String {
        val text = java.util.concurrent.atomic.AtomicReference("")
        instrumentation.runOnMainSync { text.set(KeyboardTestActivity.instance?.field?.text?.toString().orEmpty()) }
        return text.get()!!
    }

    private fun waitForStrip(ime: LatinIME, word: String): String {
        val shown = java.util.concurrent.atomic.AtomicReference("")
        val end = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < end) {
            instrumentation.runOnMainSync { shown.set(ime.joinedSuggestionsForTest()) }
            if (shown.get()!!.split('\n').contains(word)) break
            Thread.sleep(150)
        }
        return shown.get()!!
    }

    private fun pick(ime: LatinIME, word: String) {
        var picked = false
        instrumentation.runOnMainSync { picked = ime.pickSuggestionForTest(word) }
        assertTrue("$word is not in the strip", picked)
        Thread.sleep(400)
    }

    private fun drag(ime: LatinIME, dx: Float) {
        instrumentation.runOnMainSync {
            ime.mKeyboardActionListener.onCustomRequest(helium314.keyboard.keyboard.KeyboardActionListener.CustomAction.TOUCHPAD_ON)
            ime.mKeyboardActionListener.onTouchpadDelta(dx, 0f, System.nanoTime())
        }
        Thread.sleep(200)
        instrumentation.runOnMainSync {
            ime.mKeyboardActionListener.onCustomRequest(helium314.keyboard.keyboard.KeyboardActionListener.CustomAction.TOUCHPAD_OFF)
        }
        Thread.sleep(300)
    }

    private fun fix(typed: String): String =
        ProximityAutocorrect.correct(typed, words) ?: typed

    private fun shot(name: String) {
        val remote = "/data/local/tmp/sk-$name.png"
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("screencap -p $remote"),
        ).use { it.readBytes() }
    }

    private fun type(ime: LatinIME, word: String) {
        for (ch in word) {
            instrumentation.runOnMainSync {
                ime.onEvent(Event.createEventForCodePointFromUnknownSource(ch.code))
            }
            Thread.sleep(30)
        }
    }

    private fun space(ime: LatinIME) {
        instrumentation.runOnMainSync {
            ime.onEvent(Event.createSoftwareKeypressEvent(
                Constants.CODE_SPACE, 0, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false,
            ))
        }
    }

    private fun ime(): LatinIME = LatinIME.instanceForTest ?: throw AssertionError("keyboard was not created")

    private fun open(field: String) {
        SmokeDevice.openKeyboard(device, field)
    }

    companion object {
        private val LEXICON = listOf(
            "the", "don't", "receive", "message", "their", "there", "over",
            "jordan", "hello", "because", "correct", "going", "thank", "you", "what", "time", "am", "i",
        )
    }
}
