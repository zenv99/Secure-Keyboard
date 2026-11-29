// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import android.util.Log
import java.io.File
import kotlin.math.min

/**
 * A typo the user has replaced with one word. The next time that typo is typed, the commit is
 * their choice. Zen (Nov 27): "it should remember what I correct" - one correction is enough
 * (it used to take two). A later different choice for the same typo replaces it.
 * Stored only in app-private storage.
 */
object CorrectionChoices {
    const val FILE_NAME = "correction_choices.txt"
    private const val MIN_COUNT = 1

    private val counts = LinkedHashMap<String, Pair<String, Int>>()
    private var loadedDir: File? = null

    @JvmStatic
    @Synchronized
    fun ensureLoaded(dir: File) {
        if (loadedDir == dir) return
        counts.clear()
        val file = File(dir, FILE_NAME)
        if (file.isFile) {
            file.readLines().forEach { line ->
                val parts = line.split('\t')
                if (parts.size < 3) return@forEach
                val typed = normalize(parts[0]) ?: return@forEach
                val chosen = parts[1].trim()
                val count = parts[2].toIntOrNull() ?: return@forEach
                if (chosen.isEmpty() || count < 1) return@forEach
                counts[typed] = chosen to count
            }
        }
        loadedDir = dir
    }

    @JvmStatic
    @Synchronized
    fun reload(dir: File) {
        loadedDir = null
        ensureLoaded(dir)
    }

    /** The user's word for [typed], once they have chosen it. */
    @JvmStatic
    @Synchronized
    fun choice(typed: String): String? {
        val key = normalize(typed) ?: return null
        val (chosen, count) = counts[key] ?: return null
        return if (count >= MIN_COUNT) chosen else null
    }

    /**
     * A new typo close to one the user already fixed, or to the word they chose: "fuckij" after
     * "fuckn" was fixed to "fucking". Zen (Nov 29): "it should remember what I typed". Only for
     * typos that are not words (the caller checks), with the same first letter, and only when
     * one chosen word is clearly the nearest.
     */
    @JvmStatic
    @Synchronized
    fun nearChoice(typed: String): String? {
        val key = normalize(typed) ?: return null
        if (key.length < 3) return null
        val limit = if (key.length >= 5) 2 else 1
        var best: String? = null
        var bestDistance = Int.MAX_VALUE
        var tie = false
        for ((learnedTypo, value) in counts) {
            val chosen = value.first
            val chosenLetters = chosen.lowercase()
            if (chosenLetters.isEmpty() || chosenLetters[0] != key[0]) continue
            val d = min(distance(key, learnedTypo), distance(key, chosenLetters))
            if (d > limit) continue
            if (d < bestDistance) { best = chosen; bestDistance = d; tie = false }
            else if (d == bestDistance && !chosen.equals(best, ignoreCase = true)) tie = true
        }
        return if (tie) null else best
    }

    /** Edit distance with swapped neighbours counted as one slip. */
    @JvmStatic
    fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 3) return 99
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = min(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    @JvmStatic
    @Synchronized
    fun note(dir: File, typed: String, chosen: String) {
        ensureLoaded(dir)
        val key = normalize(typed) ?: return
        val word = chosen.trim()
        if (word.isEmpty() || key.equals(AutocorrectPolicy.lettersOf(word), ignoreCase = true)) return
        val previous = counts[key]
        val count = if (previous != null && previous.first.equals(word, ignoreCase = true)) previous.second + 1 else 1
        counts[key] = word to count
        write(dir)
        if (helium314.keyboard.latin.utils.TypedTextLog.allowed) {
            Log.i("SecureKeyboard.Learn", "choice typed=$key chosen=$word count=$count")
        }
    }

    private fun write(dir: File) {
        val file = File(dir, FILE_NAME)
        val tmp = File(dir, "$FILE_NAME.tmp")
        tmp.writeText(counts.entries.joinToString("\n") { "${it.key}\t${it.value.first}\t${it.value.second}" })
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    private fun normalize(raw: String): String? {
        val word = raw.trim().lowercase()
        if (word.length !in 2..40) return null
        if (word.any { it.isWhitespace() || it.isDigit() }) return null
        if (word.none { it.isLetter() }) return null
        return word
    }
}
