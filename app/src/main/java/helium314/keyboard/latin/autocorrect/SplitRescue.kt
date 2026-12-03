// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * A missed space between two words: "isnew" -> "is new", "dayis" -> "day is".
 *
 * AOSP LatinIME (Apache-2.0, kept in this tree under native/jni) already has the idea: its
 * typing traversal treats a missing space as a cheap edit (space omission in suggest.cpp,
 * SPACE_OMISSION_COST in scoring_params.cpp). Our own commit rules kept every glued token under
 * six letters as typed, so that "wayan" never became "way an". This stage replaces that length
 * cut with explicit gates, so short run-ons around a function word are fixed and names are not:
 *
 *  - the token is not a dictionary word, has only letters, and no capital except at a sentence start;
 *  - exactly two parts, both plain dictionary words with a vowel, neither slang nor an abbreviation;
 *  - one part is an anchor (a function word) on its own side and the other is a common word
 *    (probability [P_CONTENT] or more, three letters or more, not an anchor itself);
 *  - "an", "a", "on", "of", "to", "in", "as", "do", "her", "my" and "i" are never anchors:
 *    that is how names ("wayan", surnames ending in -on) turn into two words;
 *  - a pronoun on the left needs a recorded bigram ("we bull" has none);
 *  - a common word one adjacent swap or one repeated letter away wins ("isuse", "thesee");
 *  - a single-word competitor wins when it is clearly more common than the split;
 *  - the whole search stops after [BUDGET_NS] and then changes nothing.
 * A split taken back with backspace is remembered by the caller and not made again.
 */
object SplitRescue {
    const val MIN_LEN = 5
    const val MAX_LEN = 24
    const val MAX_PART = 12
    const val P_CONTENT = 150
    const val SINGLE_MARGIN = 40
    const val BUDGET_NS = 8_000_000L
    /** A one-slip word this common is taken over a split (left to the one-word stages). */
    const val P_SLIP = 120

    private val RIGHT = setOf("is", "are", "was", "were", "the", "and", "or")
    private val LEFT = setOf("the", "this", "that", "is", "he", "she", "we", "they", "you", "it", "not")
    private val PRONOUN_LEFT = setOf("he", "she", "we", "they", "you", "it")
    private val ANCHORS = RIGHT + LEFT
    private val NEVER_SPLIT = setOf(
        "webull", "robinhood", "coinbase", "venmo", "shopee", "revolut", "whatsapp",
    )

    class Split(val text: String, val left: String, val right: String, val score: Int, val averageProbability: Int)

    /** Why the last call returned what it did. Debug and harness only. */
    @JvmStatic var lastDebug: String = ""

    // Timing, read by the local harness. Off on phones.
    @JvmField var measure = false
    private var timings = IntArray(0)
    @JvmStatic var calls = 0L
        private set
    @JvmStatic var deadlineHits = 0L
        private set

    /**
     * The split for [typed], or null. [competitor] is the best one-word answer the other
     * stages found (native guess or the one-edit repair), or null.
     */
    @JvmStatic
    fun rescue(
        typed: String,
        words: ProximityAutocorrect.WordSource,
        sentenceStart: Boolean,
        competitor: String? = null,
    ): Split? {
        val start = System.nanoTime()
        val result = try {
            find(typed, words, sentenceStart, competitor, start + BUDGET_NS)
        } finally {
            record(System.nanoTime() - start)
        }
        return result
    }

    private fun find(typed: String, words: ProximityAutocorrect.WordSource, sentenceStart: Boolean,
                     competitor: String?, deadline: Long): Split? {
        lastDebug = ""
        val n = typed.length
        if (n !in MIN_LEN..MAX_LEN) return null
        // Letters only: no digits, apostrophes, @, #, / or dots (those are handles, codes and addresses).
        if (typed.any { it !in 'a'..'z' && it !in 'A'..'Z' }) return null
        val capitals = typed.count { it.isUpperCase() }
        if (capitals > 1 || (capitals == 1 && (!typed[0].isUpperCase() || !sentenceStart))) {
            lastDebug = "caps"; return null
        }
        val t = typed.lowercase()
        if (t in NEVER_SPLIT || SlangWords.isSlang(t) || EnglishVariants.isVariant(t)) { lastDebug = "kept"; return null }
        if (words.exact(t) != null) { lastDebug = "word"; return null }
        // A swapped pair ("isuse" -> "issue") or a key bounce ("thesee" -> "these") is the likelier typo.
        val near = slipWord(t, words)
        if (near != null) { lastDebug = "slip $near"; return null }
        var best: Split? = null
        for (cut in 2..n - 2) {
            if (System.nanoTime() > deadline) { deadlineHits++; lastDebug = "deadline"; return null }
            val left = t.substring(0, cut)
            val right = t.substring(cut)
            if (left.length > MAX_PART || right.length > MAX_PART) continue
            val leftAnchor = left in LEFT && right !in ANCHORS
            val rightAnchor = right in RIGHT && left !in ANCHORS
            if (!leftAnchor && !rightAnchor) continue
            val pl = plainProbability(left, words) ?: continue
            val pr = plainProbability(right, words) ?: continue
            val content = if (leftAnchor) right else left
            val contentP = if (leftAnchor) pr else pl
            if (content.length < 3 || contentP < P_CONTENT) continue
            if (!hasVowel(content) || SlangWords.isSlang(content) || Abbreviations.isAbbreviation(content)) continue
            val pair = words.pairScore(left, right)
            if (leftAnchor && left in PRONOUN_LEFT && pair <= 0) continue
            val score = pl + pr + pair
            if (best == null || score > best.score) best = Split("$left $right", left, right, score, (pl + pr) / 2)
        }
        if (best == null) { if (lastDebug.isEmpty()) lastDebug = "none"; return null }
        if (competitor != null && competitor.none { it == ' ' }) {
            val single = AutocorrectPolicy.lettersOf(competitor).lowercase()
            val ps = words.exact(single)?.second ?: 0
            if (ps >= best.averageProbability + SINGLE_MARGIN) {
                lastDebug = "single $competitor/$ps beats ${best.text}/${best.averageProbability}"
                return null
            }
        }
        lastDebug = "split ${best.text} score=${best.score} avg=${best.averageProbability}"
        return best
    }

    /** Probability of a plain lowercase dictionary word: no capital (a name), no apostrophe. */
    private fun plainProbability(part: String, words: ProximityAutocorrect.WordSource): Int? {
        val hit = words.exact(part) ?: return null
        if (hit.first != part) return null
        return hit.second
    }

    /** A common word one adjacent swap or one repeated letter away from [t], or null. */
    private fun slipWord(t: String, words: ProximityAutocorrect.WordSource): String? {
        val c = t.toCharArray()
        for (i in 0 until c.size - 1) {
            if (c[i] == c[i + 1]) continue
            val swapped = StringBuilder(t).also { it.setCharAt(i, t[i + 1]); it.setCharAt(i + 1, t[i]) }.toString()
            if (plainProbability(swapped, words)?.let { it >= P_SLIP } == true) return swapped
        }
        for (i in 1 until c.size) {
            if (c[i] != c[i - 1]) continue
            val dropped = t.removeRange(i, i + 1)
            if (plainProbability(dropped, words)?.let { it >= P_SLIP } == true) return dropped
        }
        return null
    }

    private fun hasVowel(part: String) = part.any { it in "aeiouy" }

    private fun record(ns: Long) {
        calls++
        if (!measure) return
        if (timings.isEmpty()) timings = IntArray(1 shl 16)
        timings[(calls % timings.size).toInt()] = (ns / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** p50, p95 and max of the measured calls, in microseconds. */
    @JvmStatic
    fun timingSummary(): String {
        val filled = minOf(calls, timings.size.toLong()).toInt()
        if (filled == 0) return "calls=0"
        val sorted = timings.copyOfRange(0, filled).also { it.sort() }
        val p = { q: Double -> sorted[((filled - 1) * q).toInt()] }
        return "calls=$calls deadline=$deadlineHits p50us=${p(0.5)} p95us=${p(0.95)} maxus=${sorted.last()}"
    }

    @JvmStatic
    fun resetTimings() { calls = 0; deadlineHits = 0; timings = IntArray(0) }
}
