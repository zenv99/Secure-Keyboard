// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.gate

import android.util.Log
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.Key
import helium314.keyboard.latin.common.Constants
import org.json.JSONObject
import java.util.Locale
import java.util.Random
/**
 * Types the Gate 2 corpus through the real key path: key-center coordinates on the
 * loaded layout, then the same points plus seeded Gaussian noise. The word list loads
 * in the background, the same way a phone does. The first items are typed while it loads.
 */
object Gate2Session {
    private const val TAG = "SecureKeyboard.Gate2"
    private const val SEED = 7421L
    private const val SIGMA_WIDTHS = 0.12

    interface Host {
        fun keyboard(): Keyboard?
        fun post(run: Runnable)
        fun postDelayed(run: Runnable, delayMs: Long)
        fun letter(code: Int, x: Int, y: Int): Long
        fun space(x: Int, y: Int): Long
        fun readField(): String
        fun clearField()
        fun vocabState(): String
        fun skipped(): Int
        fun resetSkipped()
        fun frequency(word: String): Int
        fun openCorpus(): java.io.InputStream
        fun dropVocab()
        fun writeResult(json: String)
        fun writeWords(tsv: String)
        fun readWords(): String
        fun setIncognito(on: Boolean)
        fun plantLearnedChoice(typed: String, chosen: String)
        fun clearLearnedChoice()
        fun refreshSuggestions()
        fun topSuggestions(): String
    }

    private class Row(val kind: String, val typed: String, val intended: String, val focus: String)

    private class Tally {
        var typo = 0
        var fixed = 0
        var wrong = 0
        var clean = 0
        var falsePositive = 0
        var whileLoading = 0
        val bands = HashMap<String, IntArray>()
        fun band(name: String): IntArray = bands.getOrPut(name) { IntArray(2) }
    }

    @JvmStatic
    @JvmOverloads
    fun start(host: Host, centerOnly: Boolean = false) {
        val rows = try {
            readRows(host)
        } catch (thrown: Throwable) {
            Log.i(TAG, "result " + JSONObject().put("error", thrown.javaClass.simpleName + ":" + thrown.message))
            return
        }
        Runner(host, rows, centerOnly).kick()
    }

    private class Runner(val host: Host, val rows: List<Row>, val centerOnly: Boolean) {
        val cold = ArrayList<Row>()
        val tallyCold = Tally()
        val tallyCenter = Tally()
        val tallyGauss = Tally()
        val tallyGuard = Tally()
        val tallyTop = Tally()
        val watch = JSONObject()
        val words = StringBuilder()
        val latencyUs = ArrayList<Int>(rows.size)
        var index = 0
        var phase = 0
        var coldSkipped = 0
        var centerSkipped = 0
        var nextAttempts = 0
        var nextHits = 0
        val phrasePredictions = JSONObject()

        fun kick() {
            if (centerOnly) {
                val prior = try {
                    host.readWords()
                } catch (_: Throwable) {
                    ""
                }
                val kept = prior.lineSequence().filter { it.isNotBlank() }.toList()
                if (kept.isNotEmpty()) {
                    words.append(kept.joinToString("\n")).append('\n')
                    phase = 3
                    index = kept.size.coerceAtMost(rows.size)
                    Log.i(TAG, "progress phase=resume n=$index")
                    if (index >= rows.size) finish() else host.post(Runnable { step() })
                    return
                }
            }
            var typos = 0
            var cleans = 0
            for (row in rows) {
                if (row.kind == "typo" && typos < 120) {
                    cold.add(row)
                    typos++
                } else if (row.kind == "clean" && cleans < 120) {
                    cold.add(row)
                    cleans++
                }
            }
            Log.i(TAG, "progress phase=start rows=${rows.size} centerOnly=$centerOnly")
            host.dropVocab()
            host.resetSkipped()
            phase = 1
            index = 0
            host.post(Runnable { step() })
        }

        fun step() {
            try {
                when (phase) {
                    1 -> typePhase(cold, tallyCold, 0.0) {
                        coldSkipped = host.skipped()
                        phase = 2
                        index = 0
                        waitVocab(0)
                    }
                    3 -> typePhase(rows, tallyCenter, 0.0) {
                        centerSkipped = host.skipped() - coldSkipped
                        host.resetSkipped()
                        if (centerOnly) {
                            finish()
                        } else {
                            phase = 4
                            index = 0
                            step()
                        }
                    }
                    4 -> typePhase(rows, tallyGauss, SIGMA_WIDTHS) {
                        finish()
                    }
                }
            } catch (thrown: Throwable) {
                Log.i(TAG, "result " + JSONObject().put("error", thrown.javaClass.simpleName + ":" + thrown.message))
            }
        }

        fun waitVocab(tries: Int) {
            val state = host.vocabState()
            if (state.startsWith("fresh") || state.startsWith("cached") || tries > 125) {
                phase = 3
                index = 0
                host.post(Runnable { step() })
                return
            }
            host.postDelayed(Runnable { waitVocab(tries + 1) }, 200)
        }

        fun typePhase(source: List<Row>, tally: Tally, sigma: Double, done: () -> Unit) {
            if (index >= source.size) {
                done()
                return
            }
            val row = source[index]
            val loading = !host.vocabState().startsWith("fresh")
            if (loading) tally.whileLoading++
            val got = typeRow(row, sigma, tally === tallyCenter)
            record(row, got, tally)
            if (tally === tallyCenter) {
                words.append(row.kind).append('\t')
                    .append(row.typed.replace('\t', ' ')).append('\t')
                    .append(row.intended.replace('\t', ' ')).append('\t')
                    .append(got.replace('\t', ' ')).append('\n')
            }
            if (row.kind == "watch" || row.kind == "zen") {
                watch.put(row.typed, got)
            }
            index++
            if (index % 20 == 0) {
                Log.i(TAG, "progress phase=$phase n=$index")
            }
            if (tally === tallyCenter && index % 200 == 0) {
                host.writeWords(words.toString())
            }
            host.post(Runnable { step() })
        }

        fun typeRow(row: Row, sigma: Double, timeIt: Boolean): String {
            host.clearField()
            val keyboard = host.keyboard() ?: return ""
            val rng = Random(SEED xor (index.toLong() * 1315423911L) xor phase.toLong())
            val text = row.typed
            val measureNext = timeIt && row.kind == "clean" && ' ' in row.typed
            val intendedWords = if (measureNext) row.intended.split(' ') else emptyList()
            var wordIndex = 0
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                if (cp == ' '.code) {
                    val space = keyboard.getKey(Constants.CODE_SPACE)
                    val point = point(space, sigma, rng)
                    val took = host.space(point[0], point[1])
                    if (timeIt) latencyUs.add((took / 1000L).toInt())
                    if (measureNext) noteNextWord(intendedWords, wordIndex)
                    wordIndex++
                } else {
                    val key = keyFor(keyboard, cp)
                    val point = point(key, sigma, rng)
                    val took = host.letter(cp, point[0], point[1])
                    if (timeIt) latencyUs.add((took / 1000L).toInt())
                }
                i += Character.charCount(cp)
            }
            val space = keyboard.getKey(Constants.CODE_SPACE)
            val point = point(space, sigma, rng)
            val took = host.space(point[0], point[1])
            if (timeIt) latencyUs.add((took / 1000L).toInt())
            return norm(host.readField())
        }

        fun typePhrase(phrase: String): String {
            host.clearField()
            val keyboard = host.keyboard() ?: return ""
            val rng = Random(SEED + 3)
            var i = 0
            val text = phrase + " "
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val key = if (cp == ' '.code) keyboard.getKey(Constants.CODE_SPACE) else keyFor(keyboard, cp)
                val at = point(key, 0.0, rng)
                if (cp == ' '.code) host.space(at[0], at[1]) else host.letter(cp, at[0], at[1])
                i += Character.charCount(cp)
            }
            return norm(host.readField())
        }

        fun predictionsAfter(phrase: String): String {
            host.clearField()
            val keyboard = host.keyboard() ?: return ""
            val rng = Random(SEED)
            var i = 0
            while (i < phrase.length) {
                val cp = phrase.codePointAt(i)
                val key = if (cp == ' '.code) keyboard.getKey(Constants.CODE_SPACE) else keyFor(keyboard, cp)
                val at = point(key, 0.0, rng)
                if (cp == ' '.code) host.space(at[0], at[1]) else host.letter(cp, at[0], at[1])
                i += Character.charCount(cp)
            }
            val space = keyboard.getKey(Constants.CODE_SPACE)
            val at = point(space, 0.0, rng)
            host.space(at[0], at[1])
            host.refreshSuggestions()
            return host.topSuggestions()
        }

        fun noteNextWord(intendedWords: List<String>, wordIndex: Int) {
            if (wordIndex + 1 >= intendedWords.size) return
            val next = norm(intendedWords[wordIndex + 1])
            if (next.isEmpty() || next.any { !it.isLetter() && it != '\'' }) return
            host.refreshSuggestions()
            val top = host.topSuggestions().split('\t').map { norm(it) }.filter { it.isNotEmpty() }.take(3)
            nextAttempts++
            if (next in top) nextHits++
        }

        fun record(row: Row, got: String, tally: Tally) {
            val typed = norm(row.typed)
            val intended = norm(row.intended)
            val clean = typed == intended
            if (clean) {
                tally.clean++
                if (got != typed) tally.falsePositive++
                if (tally === tallyCenter && (row.kind == "guard" || row.kind == "top1000")) {
                    record(row, got, if (row.kind == "guard") tallyGuard else tallyTop)
                }
            } else {
                tally.typo++
                val hit = got == intended
                if (hit) tally.fixed++
                else if (got != typed) tally.wrong++
                if (tally === tallyCenter) {
                    val band = band(host.frequency(row.focus))
                    val counts = tally.band(band)
                    counts[0]++
                    if (hit) counts[1]++
                }
            }
        }

        fun finish() {
            val root = JSONObject()
            root.put("corpus_rows", rows.size)
            root.put("cold", phaseJson(tallyCold, coldSkipped))
            root.put("warm_center", phaseJson(tallyCenter, centerSkipped))
            root.put("warm_gauss", phaseJson(tallyGauss, host.skipped()))
            root.put("latency_us_p50", percentile(latencyUs, 0.50))
            root.put("latency_us_p95", percentile(latencyUs, 0.95))
            root.put("latency_n", latencyUs.size)
            val bands = JSONObject()
            for ((name, counts) in tallyCenter.bands) {
                val item = JSONObject()
                item.put("n", counts[0])
                item.put("fixed", counts[1])
                item.put("fix_rate", rate(counts[1], counts[0]))
                bands.put(name, item)
            }
            root.put("bands", bands)
            root.put("guard", phaseJson(tallyGuard, 0))
            root.put("top1000", phaseJson(tallyTop, 0))
            host.plantLearnedChoice("teh", "zzsecret")
            host.setIncognito(true)
            val incognitoTyped = typePhrase("teh")
            host.setIncognito(false)
            host.clearLearnedChoice()
            root.put("incognito_teh", incognitoTyped)
            root.put("watch", watch)
            val next = JSONObject()
            next.put("attempts", nextAttempts)
            next.put("hits", nextHits)
            next.put("top3_hit_rate", rate(nextHits, nextAttempts))
            root.put("next_word", next)
            for (phrase in arrayOf("I am", "see you")) {
                phrasePredictions.put(phrase, predictionsAfter(phrase))
            }
            root.put("phrases", phrasePredictions)
            val text = root.toString()
            Log.i(TAG, "result $text")
            host.writeWords(words.toString())
            host.writeResult(text)
        }
    }

    private fun phaseJson(tally: Tally, skipped: Int): JSONObject {
        val obj = JSONObject()
        obj.put("typo", tally.typo)
        obj.put("fixed", tally.fixed)
        obj.put("fix_rate", rate(tally.fixed, tally.typo))
        obj.put("wrong", tally.wrong)
        obj.put("wrong_rate", rate(tally.wrong, tally.typo))
        obj.put("clean", tally.clean)
        obj.put("false_positive", tally.falsePositive)
        obj.put("false_positive_rate", rate(tally.falsePositive, tally.clean))
        obj.put("items_while_loading", tally.whileLoading)
        obj.put("skipped_while_loading", skipped)
        return obj
    }

    private fun rate(hit: Int, total: Int): Double {
        if (total <= 0) return 0.0
        return hit.toDouble() / total.toDouble()
    }

    private fun band(probability: Int): String = when {
        probability < 0 -> "unseen"
        probability < 40 -> "rare"
        probability < 100 -> "low"
        probability < 160 -> "mid"
        else -> "high"
    }

    private fun percentile(values: List<Int>, p: Double): Int {
        if (values.isEmpty()) return -1
        val sorted = values.sorted()
        val at = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.size - 1)
        return sorted[at]
    }

    private fun point(key: Key?, sigmaWidths: Double, rng: Random): IntArray {
        if (key == null) return intArrayOf(Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE)
        val x = key.x + key.width / 2
        val y = key.y + key.height / 2
        if (sigmaWidths <= 0.0) return intArrayOf(x, y)
        val dx = (rng.nextGaussian() * sigmaWidths * key.width).toInt()
        val dy = (rng.nextGaussian() * sigmaWidths * key.height).toInt()
        return intArrayOf(x + dx, y + dy)
    }

    private fun keyFor(keyboard: Keyboard, code: Int): Key? {
        keyboard.getKey(code)?.let { return it }
        if (Character.isLetter(code)) {
            val other = if (Character.isUpperCase(code)) Character.toLowerCase(code) else Character.toUpperCase(code)
            return keyboard.getKey(other)
        }
        return null
    }

    private fun norm(text: String): String {
        val sb = StringBuilder(text.length)
        var space = false
        for (ch in text.trim().lowercase(Locale.US)) {
            if (ch.isWhitespace()) {
                space = sb.isNotEmpty()
                continue
            }
            if (space) {
                sb.append(' ')
                space = false
            }
            sb.append(ch)
        }
        return sb.toString()
    }

    private fun readRows(host: Host): List<Row> {
        val out = ArrayList<Row>(9000)
        host.openCorpus().bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val parts = line.split('\t')
                if (parts.size < 4) continue
                out.add(Row(parts[0], parts[1], parts[2], parts[3]))
            }
        }
        return out
    }

}
