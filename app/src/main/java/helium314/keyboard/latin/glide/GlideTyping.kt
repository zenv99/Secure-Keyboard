// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.glide

import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.latin.autocorrect.ProximityAutocorrect
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import java.text.Normalizer
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Open-source swipe ("glide") typing, fully on device.
 *
 * The finger path is compared with the ideal path through the keys of every candidate word
 * (shape + position, in the spirit of SHARK2): candidates must start and end near the ends of the
 * swipe, and are ranked by how closely the sampled paths agree, with common words favoured.
 * The vocabulary comes from the keyboard's own dictionary. Nothing is stored, logged or sent anywhere.
 */
object GlideTyping {
    private const val SAMPLES = 40
    private const val MIN_PROBABILITY = 20
    private const val MAX_WORDS = 90_000
    private const val MAX_WORD_LENGTH = 20
    private const val MAX_RESULTS = 8

    private class Vocab(
        val words: Array<String>,
        val seqs: Array<IntArray>, // lower-case letters of the word without apostrophes
        val probs: IntArray,
        val byFirst: Map<Int, IntArray>,
        val bySecond: Map<Int, IntArray>,
        val bySwap: Map<Long, IntArray>,
        val byLetters: Map<String, Int>,
    ) {
        /** Candidate indexes for a typed prefix, so a key does not walk the letter buckets again. */
        val prefixCache = java.util.concurrent.ConcurrentHashMap<Long, IntArray>()
    }

    private val vocabs: MutableMap<Dictionary, Vocab> = Collections.synchronizedMap(WeakHashMap())
    private val loading: MutableSet<Dictionary> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<Dictionary, Boolean>()))
    /** The last finished word list. A new dictionary object for the same language can use it immediately. */
    @Volatile private var reusable: Vocab? = null
    private val generation = java.util.concurrent.atomic.AtomicInteger()

    /** Fallback corrections that returned immediately because the word list was still loading. */
    @JvmField var correctionsSkippedWhileLoading: Int = 0

    /** The dictionary the user is typing against. The walk always runs off the key thread. */
    private fun vocabOf(dict: Dictionary): Vocab? {
        vocabs[dict]?.let { return it }
        val ready = reusable
        prepare(dict)
        return vocabs[dict] ?: ready
    }

    /** Drop the word list so the next correction starts the background walk again. */
    @JvmStatic
    fun dropCachedVocabulary() {
        generation.incrementAndGet()
        vocabs.clear()
        reusable = null
        loading.clear()
    }

    /** Wait until the background walk for [dict] has finished. Not used on a key press. */
    @JvmStatic
    fun awaitVocabulary(dict: Dictionary, timeoutMs: Long): Boolean {
        prepare(dict)
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (vocabs[dict] != null) return true
            try {
                Thread.sleep(15)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return vocabs[dict] != null
            }
        }
        return vocabs[dict] != null
    }

    @JvmStatic
    fun vocabState(dict: Dictionary): String {
        if (vocabs[dict] != null) return "fresh:${vocabs[dict]!!.words.size}"
        val ready = reusable
        if (ready != null) return "cached:${ready.words.size}"
        return if (loading.contains(dict)) "loading" else "missing"
    }

    /** Starts loading the vocabulary of [dict] in the background (once). */
    @JvmStatic
    fun prepare(dict: Dictionary) {
        if (vocabs.containsKey(dict) || !loading.add(dict)) return
        val gen = generation.get()
        Thread({
            try {
                val built = buildVocab(dict)
                if (generation.get() == gen) {
                    vocabs[dict] = built
                    reusable = built
                }
            } catch (_: Throwable) {
                // no vocabulary: swipes simply produce no suggestions
            } finally {
                loading.remove(dict)
            }
        }, "glide-vocab").apply { isDaemon = true }.start()
    }

    private fun buildVocab(dict: Dictionary): Vocab {
        val best = HashMap<String, Int>()
        dict.forEachWord(object : Dictionary.WordVisitor {
            override fun visit(word: String, probability: Int) {
                if (probability < MIN_PROBABILITY) return
                val lower = word.lowercase(Locale.ROOT)
                var letters = 0
                var i = 0
                while (i < lower.length) {
                    val cp = lower.codePointAt(i)
                    if (Character.isLetter(cp)) letters++
                    else if (cp != '\''.code && cp != 0x2019) return // spaces, digits, emojis, ...
                    i += Character.charCount(cp)
                }
                if (letters < 2 || letters > MAX_WORD_LENGTH) return
                val old = best[lower]
                if (old == null || probability > old) best[lower] = probability
            }
        })
        var entries = best.entries.toList()
        if (entries.size > MAX_WORDS) entries = entries.sortedByDescending { it.value }.take(MAX_WORDS)
        val words = Array(entries.size) { entries[it].key }
        val probs = IntArray(entries.size) { entries[it].value }
        val seqs = Array(entries.size) { n ->
            val w = words[n]
            val list = ArrayList<Int>(w.length)
            var i = 0
            while (i < w.length) {
                val cp = w.codePointAt(i)
                if (Character.isLetter(cp)) list.add(cp)
                i += Character.charCount(cp)
            }
            list.toIntArray()
        }
        val groups = HashMap<Int, MutableList<Int>>()
        val seconds = HashMap<Int, MutableList<Int>>()
        val swaps = HashMap<Long, MutableList<Int>>()
        for (n in seqs.indices) {
            val seq = seqs[n]
            groups.getOrPut(seq[0]) { ArrayList() }.add(n)
            if (seq.size >= 2) {
                seconds.getOrPut(seq[1]) { ArrayList() }.add(n)
                val key = (seq[1].toLong() shl 21) or seq[0].toLong()
                swaps.getOrPut(key) { ArrayList() }.add(n)
            }
        }
        val byProb = compareByDescending<Int> { probs[it] }
        for (list in groups.values) list.sortWith(byProb)
        for (list in seconds.values) list.sortWith(byProb)
        for (list in swaps.values) list.sortWith(byProb)
        val byLetters = HashMap<String, Int>(words.size)
        for (n in words.indices) {
            val key = helium314.keyboard.latin.autocorrect.AutocorrectPolicy.lettersOf(words[n])
            if (key.isEmpty()) continue
            val old = byLetters[key]
            val exactSurface = words[n].equals(key, ignoreCase = true)
            val oldExact = old != null && words[old].equals(key, ignoreCase = true)
            // The plain word wins over an apostrophe form that uses the same letters.
            if (old == null || (exactSurface && !oldExact) || (old != null && !oldExact && probs[n] > probs[old])) {
                byLetters[key] = n
            }
        }
        return Vocab(
            words, seqs, probs,
            groups.mapValues { it.value.toIntArray() },
            seconds.mapValues { it.value.toIntArray() },
            swaps.mapValues { it.value.toIntArray() },
            byLetters,
        )
    }

    /** Suggestions for the swipe in [composedData] (best first); empty while the vocabulary is still loading. */
    @JvmStatic
    fun suggest(dict: Dictionary, composedData: ComposedData, keyboard: Keyboard): List<SuggestedWordInfo> {
        val vocab = vocabs[dict]
        if (vocab == null) {
            prepare(dict)
            return emptyList()
        }
        val pointers = composedData.mInputPointers
        val count = pointers.pointerSize
        if (count < 2) return emptyList()
        val keyW = max(1f, keyboard.mMostCommonKeyWidth.toFloat())

        val px = FloatArray(count) { pointers.xCoordinates[it].toFloat() }
        val py = FloatArray(count) { pointers.yCoordinates[it].toFloat() }
        val ux = FloatArray(SAMPLES)
        val uy = FloatArray(SAMPLES)
        val pathLength = resample(px, py, count, ux, uy)
        if (pathLength < keyW * 1.2f) return emptyList() // a tap or a tiny wiggle, not a swipe
        val startX = ux[0]; val startY = uy[0]
        val endX = ux[SAMPLES - 1]; val endY = uy[SAMPLES - 1]

        // key centres, looked up lazily; null = the layout has no key for that letter
        val centres = HashMap<Int, FloatArray?>()
        fun centre(cp: Int): FloatArray? = centres.getOrPut(cp) {
            var key = keyboard.getKey(cp) ?: keyboard.getKey(Character.toUpperCase(cp))
            if (key == null) {
                // accented letter without its own key: use the plain letter's key
                val plain = Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFD)
                    .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
                if (plain.isNotEmpty()) key = keyboard.getKey(plain.codePointAt(0))
            }
            key?.hitBox?.let { floatArrayOf((it.left + it.right) / 2f, (it.top + it.bottom) / 2f) }
        }

        val startRadius = keyW * 1.9f
        val endRadius = keyW * 2.1f
        val ix = FloatArray(MAX_WORD_LENGTH + 1)
        val iy = FloatArray(MAX_WORD_LENGTH + 1)
        val sx = FloatArray(SAMPLES)
        val sy = FloatArray(SAMPLES)

        val bestScore = FloatArray(MAX_RESULTS) { Float.MAX_VALUE }
        val bestIndex = IntArray(MAX_RESULTS) { -1 }

        for ((firstCp, candidates) in vocab.byFirst) {
            val c0 = centre(firstCp) ?: continue
            if (hypot(c0[0] - startX, c0[1] - startY) > startRadius) continue
            for (n in candidates) {
                val seq = vocab.seqs[n]
                // ideal path through the key centres (letters pressed twice in a row count once)
                var m = 0
                var ok = true
                var previous = -1
                for (cp in seq) {
                    if (cp == previous) continue
                    previous = cp
                    val c = centre(cp)
                    if (c == null) { ok = false; break }
                    ix[m] = c[0]; iy[m] = c[1]; m++
                }
                if (!ok || m < 2) continue
                if (hypot(ix[m - 1] - endX, iy[m - 1] - endY) > endRadius) continue
                var idealLength = 0f
                for (k in 1 until m) idealLength += hypot(ix[k] - ix[k - 1], iy[k] - iy[k - 1])
                if (idealLength <= 0f) continue
                val ratio = pathLength / idealLength
                if (ratio < 0.45f || ratio > 2.6f) continue
                resample(ix, iy, m, sx, sy)
                var sum = 0f
                val limit = SAMPLES * 1.4f * keyW
                for (k in 0 until SAMPLES) {
                    sum += hypot(sx[k] - ux[k], sy[k] - uy[k])
                    if (sum > limit) break
                }
                if (sum > limit) continue
                val shape = sum / (SAMPLES * keyW)
                // every letter of the word should lie close to the swiped path
                var coverage = 0f
                for (k in 0 until m) {
                    var nearest = Float.MAX_VALUE
                    for (q in 0 until SAMPLES) {
                        val d = hypot(ix[k] - ux[q], iy[k] - uy[q])
                        if (d < nearest) nearest = d
                    }
                    coverage += nearest
                }
                coverage /= m * keyW
                // common words win ties between similar shapes
                val score = shape + 0.8f * coverage + (1f - vocab.probs[n].coerceIn(0, 255) / 255f) * 0.4f
                insert(bestScore, bestIndex, score, n)
            }
        }

        val result = ArrayList<SuggestedWordInfo>()
        for (r in 0 until MAX_RESULTS) {
            val n = bestIndex[r]
            if (n < 0) break
            val points = (1_000_000 - bestScore[r] * 100_000f).toInt()
            result.add(
                SuggestedWordInfo(
                    vocab.words[n], "", points, SuggestedWordInfo.KIND_CORRECTION, dict,
                    SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE
                )
            )
        }
        return result
    }

    /**
     * A clearly-intended word for a mistyped one: same length, a few letters hit on a neighbouring key
     * (or two neighbouring letters swapped). Returns null unless exactly one common word fits well.
     */
    @JvmStatic
    fun neighbourKeyCorrection(dict: Dictionary, typed: String, keyboard: Keyboard): String? {
        val vocab = vocabOf(dict) ?: return null
        val lower = typed.lowercase(Locale.ROOT)
        val typedCps = IntArray(lower.codePointCount(0, lower.length))
        var i = 0
        var k = 0
        while (i < lower.length) {
            val cp = lower.codePointAt(i)
            if (!Character.isLetter(cp)) return null
            typedCps[k++] = cp
            i += Character.charCount(cp)
        }
        val len = typedCps.size
        if (len < 5 || len > MAX_WORD_LENGTH) return null
        val keyW = max(1f, keyboard.mMostCommonKeyWidth.toFloat())
        val maxSubs = (len + 1) / 2 - 1
        val centres = HashMap<Int, FloatArray?>()
        fun centre(cp: Int): FloatArray? = centres.getOrPut(cp) {
            (keyboard.getKey(cp) ?: keyboard.getKey(Character.toUpperCase(cp)))?.hitBox
                ?.let { floatArrayOf((it.left + it.right) / 2f, (it.top + it.bottom) / 2f) }
        }
        var bestScore = Float.MAX_VALUE
        var secondScore = Float.MAX_VALUE
        var bestWord: String? = null
        var bestProb = 0
        for (n in vocab.seqs.indices) {
            val seq = vocab.seqs[n]
            if (seq.size != len) continue
            val prob = vocab.probs[n]
            if (prob < 60) continue
            var cost = 0f
            var subs = 0
            var ok = true
            var p = 0
            while (p < len) {
                if (seq[p] == typedCps[p]) { p++; continue }
                // adjacent letters swapped ("teh" -> "the")
                if (p + 1 < len && seq[p] == typedCps[p + 1] && seq[p + 1] == typedCps[p]) {
                    subs++; cost += 0.8f; p += 2; continue
                }
                val a = centre(seq[p]); val b = centre(typedCps[p])
                if (a == null || b == null) { ok = false; break }
                val d = hypot(a[0] - b[0], a[1] - b[1]) / keyW
                if (d > 1.55f) { ok = false; break }
                subs++; cost += d; p++
                if (subs > maxSubs) { ok = false; break }
            }
            if (!ok || subs == 0) continue
            val score = cost + (1f - prob.coerceIn(0, 255) / 255f) * 0.8f
            if (score < bestScore) {
                secondScore = bestScore; bestScore = score; bestWord = vocab.words[n]; bestProb = prob
            } else if (score < secondScore) {
                secondScore = score
            }
        }
        if (bestWord == null || bestProb < 80) return null
        if (secondScore - bestScore < 0.5f) return null // not clearly one word
        return bestWord
    }

    /**
     * Proximity edit-distance correction for a mistyped word, including shifted fat-finger
     * input such as "xoredrt" → "correct" and contractions such as "dont" → "don't".
     * Uses this layout's key centres when the letter has a key, otherwise QWERTY.
     * Returns null while the vocabulary is still loading.
     */
    @JvmStatic
    @JvmOverloads
    fun proximityCorrection(
        dict: Dictionary,
        typed: String,
        keyboard: Keyboard,
        sentenceStart: Boolean,
        pointers: helium314.keyboard.latin.common.InputPointers? = null,
        previous: String? = null,
    ): String? {
        if (vocabOf(dict) == null) {
            correctionsSkippedWhileLoading++
            return null
        }
        val opened = openSource(dict, keyboard) ?: return null
        val keyW = max(1f, keyboard.mMostCommonKeyWidth.toFloat())
        val pitch = letterPitch(keyboard, keyW)
        val touches = touchPoints(typed, pointers, keyW)?.map { point ->
            point?.let { modelPoint(it[0] * keyW, it[1] * keyW, pitch) }
        }?.toTypedArray()
        val corrected = ProximityAutocorrect.correct(
            typed, opened.first, opened.second,
            kept = false, sentenceStart = sentenceStart,
            touches = touches, centreOf = centres(keyboard, keyW),
            previous = previous,
        )
        // "iamgoing" must not become "imaging" when i/am/going scores higher than that one word.
        // Leave the token unchanged instead of committing the weaker single word.
        if (corrected != null && !corrected.contains(' ')
            && ProximityAutocorrect.blockedByHigherSplit(typed, corrected, opened.first)
        ) {
            return null
        }
        return corrected
    }

    /**
     * Key centres looked up once per call. The aligner asks for a centre in every cell, and
     * each lookup used to sort the keyboard's keys again.
     */
    private fun centres(keyboard: Keyboard, keyW: Float): (Char) -> FloatArray? {
        val cache = HashMap<Char, FloatArray?>(40)
        return { ch -> if (cache.containsKey(ch)) cache[ch] else centreInKeyWidths(keyboard, ch, keyW).also { cache[ch] = it } }
    }

    /** "gobi" + "g" → "going". Null until the vocabulary has loaded, or when the tokens should stay apart. */
    @JvmStatic
    fun spaceSlip(dict: Dictionary, previous: String, fragment: String, keyboard: Keyboard?): String? {
        if (vocabOf(dict) == null) {
            correctionsSkippedWhileLoading++
            return null
        }
        val opened = openSource(dict, keyboard) ?: return null
        return ProximityAutocorrect.spaceSlip(previous, fragment, opened.first, opened.second)
    }

    /**
     * Letters that continue [typed] into a dictionary word of at least [minProbability].
     * Null while the word list is loading. "bar" gives n ("barn"), "brown" gives no c.
     */
    @JvmStatic
    fun nextLetters(dict: Dictionary, typed: String, minProbability: Int): Set<Char>? {
        val vocab = vocabOf(dict) ?: return null
        val prefix = typed.lowercase(Locale.ROOT)
        if (prefix.isEmpty() || prefix.any { !it.isLetter() }) return emptySet()
        val bucket = vocab.byFirst[prefix.codePointAt(0)] ?: return emptySet()
        val next = HashSet<Char>()
        for (n in bucket) {
            if (vocab.probs[n] < minProbability) break
            val seq = vocab.seqs[n]
            if (seq.size <= prefix.length) continue
            var same = true
            for (i in prefix.indices) {
                if (seq[i] != prefix[i].code) { same = false; break }
            }
            if (same) next.add(seq[prefix.length].toChar())
        }
        return next
    }

    /** "o" + "er" → "over". Null until the vocabulary has loaded, or when the tokens should stay apart. */
    @JvmStatic
    fun spaceForLetter(dict: Dictionary, previous: String, fragment: String, keyboard: Keyboard?): String? {
        if (vocabOf(dict) == null) {
            correctionsSkippedWhileLoading++
            return null
        }
        val opened = openSource(dict, keyboard) ?: return null
        return ProximityAutocorrect.spaceForLetter(previous, fragment, opened.first, opened.second)
    }

    /** "isnew" → "is new" with the SplitRescue gates. Null while the vocabulary loads. */
    @JvmStatic
    fun splitRescue(dict: Dictionary, typed: String, sentenceStart: Boolean, competitor: String?): String? {
        if (vocabOf(dict) == null) return null
        val opened = openSource(dict, null) ?: return null
        return helium314.keyboard.latin.autocorrect.SplitRescue.rescue(typed, opened.first, sentenceStart, competitor)?.text
    }

    /** "weaponary" → "weaponry" with the MisspellRescue gates. Null while the vocabulary loads. */
    @JvmStatic
    fun misspellRescue(dict: Dictionary, typed: String, sentenceStart: Boolean): String? {
        if (vocabOf(dict) == null) return null
        val opened = openSource(dict, null) ?: return null
        return helium314.keyboard.latin.autocorrect.MisspellRescue.rescue(typed, opened.first, sentenceStart)
    }

    /** "isgoing" → "is going". */
    @JvmStatic
    fun missingSpace(dict: Dictionary, typed: String, keyboard: Keyboard): String? {
        if (vocabOf(dict) == null) {
            correctionsSkippedWhileLoading++
            return null
        }
        val opened = openSource(dict, keyboard) ?: return null
        return ProximityAutocorrect.missingSpace(typed, opened.first, opened.second)
    }

    /**
     * Touch points in key-width units, one per letter.
     * The pointer list has one entry per typed code point, including an apostrophe.
     * The aligner walks letters only, so the apostrophe's point is skipped and the
     * letters after it stay on their own presses.
     */
    internal fun letterTouches(typed: String, xs: IntArray, ys: IntArray, keyW: Float): Array<FloatArray?>? {
        if (keyW <= 0f || xs.isEmpty()) return null
        val out = ArrayList<FloatArray?>(typed.length)
        var pointer = 0
        var i = 0
        var any = false
        while (i < typed.length && pointer < xs.size && pointer < ys.size) {
            val cp = typed.codePointAt(i)
            if (Character.isLetter(cp)) {
                val x = xs[pointer]
                val y = ys[pointer]
                if (x >= 0 && y >= 0) {
                    out.add(floatArrayOf(x / keyW, y / keyW))
                    any = true
                } else {
                    out.add(null)
                }
            }
            pointer++
            i += Character.charCount(cp)
        }
        return if (any) out.toTypedArray() else null
    }

    /** Touch points in key-width units, one per typed letter. Unknown presses stay null. */
    private fun touchPoints(typed: String, pointers: helium314.keyboard.latin.common.InputPointers?, keyW: Float): Array<FloatArray?>? {
        if (pointers == null || keyW <= 0f) return null
        val n = min(typed.length, pointers.pointerSize)
        if (n <= 0) return null
        val xs = pointers.xCoordinates.copyOf(n)
        val ys = pointers.yCoordinates.copyOf(n)
        return letterTouches(typed, xs, ys, keyW)
    }

    private data class LetterPitch(val x: Float, val y: Float)

    /** Median gap between letter centres, so padding does not change a one-key step. */
    private fun letterPitch(keyboard: Keyboard, keyW: Float): LetterPitch {
        data class Centre(val x: Float, val y: Float)
        val letters = ArrayList<Centre>()
        for (ch in 'a'..'z') {
            val key = keyboard.getKey(ch.code) ?: continue
            val box = key.hitBox
            letters.add(Centre((box.left + box.right) / 2f, (box.top + box.bottom) / 2f))
        }
        if (letters.size < 10) return LetterPitch(keyW, keyW)
        val byY = letters.sortedBy { it.y }
        val rows = ArrayList<ArrayList<Centre>>()
        for (centre in byY) {
            val row = rows.lastOrNull()
            if (row == null || kotlin.math.abs(centre.y - row[0].y) > keyW * 0.45f) {
                rows.add(arrayListOf(centre))
            } else {
                row.add(centre)
            }
        }
        val gapsX = ArrayList<Float>()
        for (row in rows) {
            val xs = row.map { it.x }.sorted()
            for (i in 0 until xs.size - 1) gapsX.add(xs[i + 1] - xs[i])
        }
        val rowY = rows.map { row -> row.map { it.y }.sorted()[row.size / 2] }.sorted()
        val gapsY = ArrayList<Float>()
        for (i in 0 until rowY.size - 1) gapsY.add(rowY[i + 1] - rowY[i])
        fun median(values: List<Float>, fallback: Float): Float {
            if (values.isEmpty()) return fallback
            val sorted = values.sorted()
            return sorted[sorted.size / 2].coerceAtLeast(1f)
        }
        return LetterPitch(median(gapsX, keyW), median(gapsY, keyW))
    }

    private fun modelPoint(xPx: Float, yPx: Float, pitch: LetterPitch): FloatArray {
        return floatArrayOf(
            helium314.keyboard.latin.autocorrect.KeyGeometry.inLockedUnits(
                xPx, pitch.x, helium314.keyboard.latin.autocorrect.KeyGeometry.LOCKED_COLUMN_PITCH,
            ),
            helium314.keyboard.latin.autocorrect.KeyGeometry.inLockedUnits(
                yPx, pitch.y, helium314.keyboard.latin.autocorrect.KeyGeometry.LOCKED_ROW_PITCH,
            ),
        )
    }

    private fun centreInKeyWidths(keyboard: Keyboard, ch: Char, keyW: Float): FloatArray? {
        val cp = ch.code
        val key = keyboard.getKey(cp) ?: keyboard.getKey(Character.toUpperCase(cp))
        val box = key?.hitBox
        if (box != null && keyW > 0f) {
            return modelPoint((box.left + box.right) / 2f, (box.top + box.bottom) / 2f, letterPitch(keyboard, keyW))
        }
        return helium314.keyboard.latin.autocorrect.KeyGeometry.centre(ch)
    }

    private fun openSource(
        dict: Dictionary,
        keyboard: Keyboard?,
    ): Pair<ProximityAutocorrect.WordSource, (Char, Char) -> Float>? {
        val vocab = vocabOf(dict) ?: return null
        val keyW = max(1f, keyboard?.mMostCommonKeyWidth?.toFloat() ?: 1f)
        val pitch = if (keyboard == null) LetterPitch(keyW, keyW) else letterPitch(keyboard, keyW)
        val centres = HashMap<Char, FloatArray?>()
        fun centre(ch: Char): FloatArray? = centres.getOrPut(ch) {
            if (keyboard == null) return@getOrPut null
            val cp = ch.code
            val key = keyboard.getKey(cp) ?: keyboard.getKey(Character.toUpperCase(cp))
            key?.hitBox?.let { floatArrayOf((it.left + it.right) / 2f, (it.top + it.bottom) / 2f) }
        }
        fun keyDistance(a: Char, b: Char): Float {
            if (a == b) return 0f
            val qwerty = helium314.keyboard.latin.autocorrect.KeyGeometry.qwertyDistance(a, b)
            val ca = centre(a)
            val cb = centre(b)
            if (ca == null || cb == null) return qwerty
            // Column and row steps stay at the locked pitch, so a taller drawn row
            // does not make b/g or k/i look like a far slip. "tyies" is still "types".
            val dx = helium314.keyboard.latin.autocorrect.KeyGeometry.inLockedUnits(
                ca[0] - cb[0], pitch.x, helium314.keyboard.latin.autocorrect.KeyGeometry.LOCKED_COLUMN_PITCH,
            )
            val dy = helium314.keyboard.latin.autocorrect.KeyGeometry.inLockedUnits(
                ca[1] - cb[1], pitch.y, helium314.keyboard.latin.autocorrect.KeyGeometry.LOCKED_ROW_PITCH,
            )
            return min(hypot(dx, dy), qwerty)
        }
        val source = object : ProximityAutocorrect.WordSource {
            override val size: Int get() = vocab.words.size
            override fun word(index: Int) = vocab.words[index]
            override fun probability(index: Int) = vocab.probs[index]
            override fun exact(letters: String): Pair<String, Int>? {
                val n = vocab.byLetters[letters] ?: return null
                return vocab.words[n] to vocab.probs[n]
            }
            private val pairCache = HashMap<String, Int>()
            override fun pairScore(left: String, right: String): Int {
                val key = left.lowercase(Locale.ROOT) + "\u0000" + right.lowercase(Locale.ROOT)
                return pairCache.getOrPut(key) {
                    val context = helium314.keyboard.latin.NgramContext(
                        helium314.keyboard.latin.NgramContext.WordInfo(left)
                    )
                    val value = try {
                        dict.getNgramProbability(context, right)
                    } catch (_: Throwable) {
                        Dictionary.NOT_A_PROBABILITY
                    }
                    if (value < 0) 0 else value
                }
            }
            override fun indexesNear(first: Char, distance: (Char, Char) -> Float): IntArray {
                return nearFirst(first, distance)
            }

            override fun sameFirst(first: Char): IntArray = vocab.byFirst[first.code] ?: IntArray(0)

            override fun candidates(typedLetters: String, distance: (Char, Char) -> Float): IntArray {
                if (typedLetters.isEmpty()) return IntArray(0)
                val firstCode = helium314.keyboard.latin.autocorrect.KeyGeometry.baseLetter(typedLetters[0]).code
                val secondCode = if (typedLetters.length >= 2) {
                    helium314.keyboard.latin.autocorrect.KeyGeometry.baseLetter(typedLetters[1]).code
                } else {
                    0
                }
                val cacheKey = (firstCode.toLong() shl 42) or (secondCode.toLong() shl 21) or
                    (keyW.toInt().toLong() and 0x1FFFFF)
                return vocab.prefixCache.getOrPut(cacheKey) { collectCandidates(typedLetters, distance) }
            }

            private fun collectCandidates(typedLetters: String, distance: (Char, Char) -> Float): IntArray {
                val out = ArrayList<Int>()
                val seen = HashSet<Int>()
                fun add(arr: IntArray?, cap: Int) {
                    if (arr == null) return
                    var left = cap
                    for (n in arr) {
                        if (!seen.add(n)) continue
                        out.add(n)
                        if (--left == 0) return
                    }
                }
                // The tapped letter's bucket is frequency-sorted, then each neighbouring letter.
                add(nearFirst(typedLetters[0], distance), 8000)
                val second = helium314.keyboard.latin.autocorrect.KeyGeometry.baseLetter(typedLetters[0]).code
                add(vocab.bySecond[second], 250)
                if (typedLetters.length >= 2) {
                    val first = helium314.keyboard.latin.autocorrect.KeyGeometry.baseLetter(typedLetters[0]).code
                    val secondLetter = helium314.keyboard.latin.autocorrect.KeyGeometry.baseLetter(typedLetters[1]).code
                    val key = (first.toLong() shl 21) or secondLetter.toLong()
                    add(vocab.bySwap[key], 40)
                }
                return out.toIntArray()
            }

            private fun nearFirst(first: Char, distance: (Char, Char) -> Float): IntArray {
                val out = ArrayList<Int>()
                val f = helium314.keyboard.latin.autocorrect.KeyGeometry.baseLetter(first)
                for ((cp, arr) in vocab.byFirst) {
                    if (cp > 0xFFFF) continue
                    val ch = helium314.keyboard.latin.autocorrect.KeyGeometry.baseLetter(cp.toChar())
                    if (distance(f, ch) <= 2.3f) {
                        val keep = minOf(arr.size, 800)
                        for (i in 0 until keep) out.add(arr[i])
                    }
                }
                return out.toIntArray()
            }
        }
        return source to ::keyDistance
    }

    private fun insert(scores: FloatArray, indexes: IntArray, score: Float, index: Int) {
        if (score >= scores[scores.size - 1]) return
        var pos = scores.size - 1
        while (pos > 0 && scores[pos - 1] > score) {
            scores[pos] = scores[pos - 1]
            indexes[pos] = indexes[pos - 1]
            pos--
        }
        scores[pos] = score
        indexes[pos] = index
    }

    /** Writes [SAMPLES] points spaced evenly along the polyline into [ox]/[oy]; returns the polyline length. */
    private fun resample(px: FloatArray, py: FloatArray, m: Int, ox: FloatArray, oy: FloatArray): Float {
        var total = 0f
        for (i in 1 until m) total += hypot(px[i] - px[i - 1], py[i] - py[i - 1])
        if (m < 2 || total <= 0f) {
            for (k in 0 until SAMPLES) { ox[k] = px[0]; oy[k] = py[0] }
            return 0f
        }
        val step = total / (SAMPLES - 1)
        var seg = 1
        var segStart = 0f
        var segLen = hypot(px[1] - px[0], py[1] - py[0])
        for (k in 0 until SAMPLES) {
            val target = k * step
            while (seg < m - 1 && target > segStart + segLen) {
                segStart += segLen
                seg++
                segLen = hypot(px[seg] - px[seg - 1], py[seg] - py[seg - 1])
            }
            val t = if (segLen > 0f) ((target - segStart) / segLen).coerceIn(0f, 1f) else 0f
            ox[k] = px[seg - 1] + (px[seg] - px[seg - 1]) * t
            oy[k] = py[seg - 1] + (py[seg] - py[seg - 1]) * t
        }
        return total
    }
}
