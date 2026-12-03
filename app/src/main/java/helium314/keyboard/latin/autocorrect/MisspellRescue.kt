// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * A cognitive misspelling the other stages left alone: "weaponary" -> "weaponry",
 * "privelleges" -> "privileges". It runs only at commit time, for a long non-word that every other
 * stage left unchanged, and it stays silent unless one word is clearly the answer:
 *
 *  - seven letters or more, letters only, lower case (or one capital at a sentence start);
 *  - not a dictionary, slang, British-variant or abbreviation token;
 *  - candidates are plain dictionary words that share the first letter, are at most two edits
 *    away (Damerau-Levenshtein), and are common enough ([pMin]);
 *  - each candidate is scored with a spelling channel: a vowel for a vowel, a neighbouring key,
 *    a swapped pair, a doubled or dropped double letter and a dropped vowel are cheap, anything
 *    else costs a full edit; the best weighted cost must be within [maxCost];
 *  - score = probability / [probPerCost] - cost; the best must beat the next word by a margin that grows with its cost.
 *  The constants were tuned on one half of the gate2 corpus (by a hash of the typed word) and checked on the other.
 * The search stops after [BUDGET_NS] and then changes nothing. No word list is built in:
 * the candidates are the words of the dictionary the keyboard already loaded.
 */
object MisspellRescue {
    const val MIN_LEN = 7
    const val MAX_LEN = 20
    const val BUDGET_NS = 8_000_000L

    /** Tunable by the harness only. Phones use these defaults. */
    @JvmField var pMin = 40
    @JvmField var maxCost = 1.8f
    /** The best word must beat the next by [margin] plus [marginPerCost] for each unit of its own cost. */
    @JvmField var margin = 0.5f
    @JvmField var marginPerCost = 0.5f
    @JvmField var probPerCost = 40f
    /** The best word must itself be this common. */
    @JvmField var pBest = 80

    /** Why the last call returned what it did. Debug and harness only. */
    @JvmStatic var lastDebug: String = ""

    /** Harness only: every candidate that passed the edit and cost filters, one line per call. */
    @JvmField var dump: StringBuilder? = null

    @JvmField var measure = false
    private var timings = IntArray(0)
    @JvmStatic var calls = 0L
        private set
    @JvmStatic var deadlineHits = 0L
        private set

    @JvmStatic
    fun rescue(typed: String, words: ProximityAutocorrect.WordSource, sentenceStart: Boolean): String? {
        val start = System.nanoTime()
        return try {
            find(typed, words, sentenceStart, start + BUDGET_NS)
        } finally {
            record(System.nanoTime() - start)
        }
    }

    private fun find(typed: String, words: ProximityAutocorrect.WordSource, sentenceStart: Boolean, deadline: Long): String? {
        lastDebug = ""
        val n = typed.length
        if (n !in MIN_LEN..MAX_LEN) return null
        if (typed.any { it !in 'a'..'z' && it !in 'A'..'Z' }) return null
        val capitals = typed.count { it.isUpperCase() }
        if (capitals > 1 || (capitals == 1 && (!typed[0].isUpperCase() || !sentenceStart))) {
            lastDebug = "caps"; return null
        }
        val t = typed.lowercase()
        if (SlangWords.isSlang(t) || EnglishVariants.isVariant(t) || Abbreviations.isAbbreviation(t)) {
            lastDebug = "kept"; return null
        }
        if (words.exact(t) != null) { lastDebug = "word"; return null }
        val chars = t.toCharArray()
        var best = -1
        var bestScore = -Float.MAX_VALUE
        var bestCost = 0f
        var second = -Float.MAX_VALUE
        val bucket = words.sameFirst(t[0])
        val work = FloatArray((n + 3) * (n + 3))
        var seen = 0
        val dumpLine = dump?.let { StringBuilder(typed).append('\t') }
        for (index in bucket) {
            val p = words.probability(index)
            if (p < pMin) continue
            val w = words.word(index)
            val m = w.length
            if (m < n - 2 || m > n + 2) continue
            if ((++seen and 255) == 0 && System.nanoTime() > deadline) {
                deadlineHits++; lastDebug = "deadline"; return null
            }
            if (!withinTwo(chars, w)) continue
            if (w.any { it !in 'a'..'z' }) continue
            val cost = weightedCost(chars, w, work)
            if (cost > maxCost) continue
            dumpLine?.append(w)?.append(':')?.append(p)?.append(':')?.append(cost)?.append(' ')
            val score = p / probPerCost - cost
            if (score > bestScore) {
                second = bestScore; bestScore = score; best = index; bestCost = cost
            } else if (score > second) {
                second = score
            }
        }
        dumpLine?.let { dump?.append(it)?.append('\n') }
        if (best < 0) { lastDebug = "none"; return null }
        val bestProb = words.probability(best)
        if (bestProb < pBest) { lastDebug = "rare ${words.word(best)}/$bestProb"; return null }
        if (bestScore - second < margin + marginPerCost * bestCost) { lastDebug = "unsure ${words.word(best)}"; return null }
        lastDebug = "rescue ${words.word(best)} cost=$bestCost p=$bestProb gap=${bestScore - second}"
        return words.word(best)
    }

    /** At most two insertions, deletions, substitutions or one adjacent swap, cheaply. */
    private fun withinTwo(a: CharArray, b: String): Boolean {
        val n = a.size
        val m = b.length
        if (kotlin.math.abs(n - m) > 2) return false
        // Common prefix and suffix first; most candidates already fail on the middle.
        var p = 0
        while (p < n && p < m && a[p] == b[p]) p++
        var sa = n
        var sb = m
        while (sa > p && sb > p && a[sa - 1] == b[sb - 1]) { sa--; sb-- }
        val la = sa - p
        val lb = sb - p
        if (la == 0 || lb == 0) return la + lb <= 2
        if (la > 6 || lb > 6) return false
        return osa(a, p, sa, b, p, sb) <= 2
    }

    private fun osa(a: CharArray, a0: Int, a1: Int, b: String, b0: Int, b1: Int): Int {
        val la = a1 - a0
        val lb = b1 - b0
        val d = Array(la + 1) { IntArray(lb + 1) }
        for (i in 0..la) d[i][0] = i
        for (j in 0..lb) d[0][j] = j
        for (i in 1..la) for (j in 1..lb) {
            val same = a[a0 + i - 1] == b[b0 + j - 1]
            var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (same) 0 else 1)
            if (i > 1 && j > 1 && a[a0 + i - 1] == b[b0 + j - 2] && a[a0 + i - 2] == b[b0 + j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
            d[i][j] = v
        }
        return d[la][lb]
    }

    private fun isVowel(c: Char) = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'

    /** Weighted Damerau-Levenshtein from what was typed ([a]) to the word ([b]). */
    private fun weightedCost(a: CharArray, b: String, buffer: FloatArray): Float {
        val n = a.size
        val m = b.length
        val w = m + 1
        fun at(i: Int, j: Int) = i * w + j
        buffer[0] = 0f
        for (i in 1..n) buffer[at(i, 0)] = buffer[at(i - 1, 0)] + deleteCost(a, i - 1)
        for (j in 1..m) buffer[at(0, j)] = buffer[at(0, j - 1)] + insertCost(b, j - 1)
        for (i in 1..n) for (j in 1..m) {
            val x = a[i - 1]
            val y = b[j - 1]
            var v = buffer[at(i - 1, j - 1)] + if (x == y) 0f else subCost(x, y)
            v = minOf(v, buffer[at(i - 1, j)] + deleteCost(a, i - 1), buffer[at(i, j - 1)] + insertCost(b, j - 1))
            if (i > 1 && j > 1 && x == b[j - 2] && a[i - 2] == y) v = minOf(v, buffer[at(i - 2, j - 2)] + 0.6f)
            buffer[at(i, j)] = v
        }
        return buffer[at(n, m)]
    }

    private fun subCost(x: Char, y: Char): Float = when {
        isVowel(x) && isVowel(y) -> 0.6f
        KeyGeometry.qwertyDistance(x, y) < 1.5f -> 0.5f
        else -> 1.0f
    }

    /** A letter typed that the word does not have. A doubled letter typed once too many is cheap. */
    private fun deleteCost(a: CharArray, i: Int): Float =
        if ((i > 0 && a[i] == a[i - 1]) || (i + 1 < a.size && a[i] == a[i + 1])) 0.5f else 1.0f

    /** A letter the word has that was not typed. A dropped double or a dropped vowel is cheap. */
    private fun insertCost(b: String, j: Int): Float = when {
        (j > 0 && b[j] == b[j - 1]) || (j + 1 < b.length && b[j] == b[j + 1]) -> 0.6f
        isVowel(b[j]) -> 0.8f
        else -> 1.0f
    }

    private fun record(ns: Long) {
        calls++
        if (!measure) return
        if (timings.isEmpty()) timings = IntArray(1 shl 16)
        timings[(calls % timings.size).toInt()] = (ns / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    @JvmStatic
    fun timingSummary(): String {
        val filled = minOf(calls, timings.size.toLong()).toInt()
        if (filled == 0) return "calls=0"
        val sorted = timings.copyOfRange(0, filled).also { it.sort() }
        val p = { q: Double -> sorted[((filled - 1) * q).toInt()] }
        return "calls=$calls deadline=$deadlineHits p50us=${p(0.5)} p95us=${p(0.95)} p99us=${p(0.99)} maxus=${sorted.last()}"
    }

    @JvmStatic
    fun resetTimings() { calls = 0; deadlineHits = 0; timings = IntArray(0) }
}
