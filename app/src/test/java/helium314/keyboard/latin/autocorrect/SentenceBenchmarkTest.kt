// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Sentence-level thumb typos through [ProximityAutocorrect], the same corrector the
 * IME calls for a typed word. The binary main dictionary needs the native library,
 * which unit tests do not load, so this uses the on-device word list the corrector
 * already scores against. It is not a measurement of the .dict file itself.
 */
class SentenceBenchmarkTest {
    private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val intended = listOf(
        "the", "quick", "brown", "and", "you", "are", "going", "home", "please",
        "send", "that", "file", "today", "thanks", "hello", "there", "what", "time",
        "want", "this", "message", "correct", "because", "people", "really", "typing",
        "phone", "about", "meeting", "tomorrow", "sorry", "running", "late", "call",
        "back", "when", "free", "love", "this", "song", "dinner", "ready", "left",
        "keys", "inside", "door", "weather", "looks", "fine", "outside",
    ).distinct()
    private val slang = listOf("lol", "lmao", "gonna", "wanna", "gotta", "ya", "bro", "fr", "ngl", "tbh", "idk", "smh", "yall")
    private val brands = listOf("webull", "shopee", "whatsapp", "revolut")
    private val vocab = ProximityAutocorrect.ListWords(
        (intended.map { ProximityAutocorrect.VocabWord(it, 180) } + listOf(
            ProximityAutocorrect.VocabWord("lot", 40),
            ProximityAutocorrect.VocabWord("to", 200),
            ProximityAutocorrect.VocabWord("of", 200),
            ProximityAutocorrect.VocabWord("in", 200),
            ProximityAutocorrect.VocabWord("is", 200),
            ProximityAutocorrect.VocabWord("it", 200),
            ProximityAutocorrect.VocabWord("on", 180),
            ProximityAutocorrect.VocabWord("for", 160),
        ))
    )

    @Test fun threeHundredMessages() {
        val messages = buildMessages()
        assertTrue(messages.size >= 300, "messages=${messages.size}")
        val samples = ArrayList<Double>()
        var typos = 0
        var fixed = 0
        var falseFixes = 0
        var protected = 0
        for (message in messages) {
            var previous: String? = null
            for ((typed, expected, shouldChange) in message) {
                val start = System.nanoTime()
                val out = ProximityAutocorrect.correct(typed, vocab, previous = previous, kept = LearnedWords.remembers(typed))
                samples.add((System.nanoTime() - start) / 1_000_000.0)
                if (shouldChange) {
                    typos++
                    if (out == expected) fixed++
                } else {
                    protected++
                    if (out != null && !out.equals(typed, ignoreCase = true)) falseFixes++
                }
                previous = out ?: typed
            }
        }
        samples.sort()
        val p50 = samples[samples.size / 2]
        val p95 = samples[max(0, (samples.size * 95) / 100 - 1)]
        val corrected = if (typos == 0) 0.0 else fixed.toDouble() / typos
        println("sentences=${messages.size} typos=$typos fixed=$fixed rate=$corrected false=$falseFixes protected=$protected p50ms=$p50 p95ms=$p95")
        assertTrue(corrected >= 0.85, "correction rate $corrected ($fixed/$typos)")
        assertTrue(falseFixes == 0, "false corrections $falseFixes")
        assertTrue(p95 < 5.0, "p95 $p95 ms")
    }

    private fun buildMessages(): List<List<Triple<String, String, Boolean>>> {
        val out = ArrayList<List<Triple<String, String, Boolean>>>()
        var n = 0
        while (out.size < 320) {
            val words = ArrayList<Triple<String, String, Boolean>>()
            val base = listOf(
                intended[n % intended.size],
                intended[(n + 3) % intended.size],
                intended[(n + 7) % intended.size],
                intended[(n + 11) % intended.size],
            )
            base.forEachIndexed { index, word ->
                val typed = when (n % 4) {
                    0 -> adjacent(word, n + index)
                    1 -> if (word.length > 3) word.removeRange(1, 2) else adjacent(word, n)
                    2 -> word[0].toString() + word[0] + word.drop(1)
                    else -> if (word.length > 3) word[0].toString() + word[2] + word[1] + word.drop(3) else adjacent(word, n)
                }
                words.add(Triple(typed, word, typed != word))
            }
            val slangWord = slang[n % slang.size]
            words.add(Triple(slangWord, slangWord, false))
            if (n % 5 == 0) {
                val brand = brands[n % brands.size]
                words.add(Triple(brand, brand, false))
            }
            out.add(words)
            n++
        }
        return out
    }

    private fun adjacent(word: String, salt: Int): String {
        val i = salt % word.length
        val ch = word[i]
        val row = rows.firstOrNull { ch in it } ?: return word
        val at = row.indexOf(ch)
        val next = row[(at + 1) % row.length]
        if (next == ch) return word
        return word.substring(0, i) + next + word.substring(i + 1)
    }
}
