// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import java.io.File

/**
 * What this user types most, kept only in app-private storage on the device.
 * 1. Word pairs with counts. A pair typed again and again ("see you", "on my way") gets a bonus
 *    that context repair and look-back add to the dictionary score, so the user's own phrases
 *    beat a generic guess.
 * 2. Corrections the user keeps. A typo fixed the same way twice, and left alone, becomes that
 *    user's own correction. One that was taken back with backspace never gets here.
 * Password, incognito and no-learning fields must not call [noteWord] or [noteKept].
 */
object PersonalNgrams {
    const val PAIR_FILE = "personal_pairs.txt"
    const val KEPT_FILE = "kept_corrections.txt"
    private const val MAX_PAIRS = 6000
    private const val MAX_KEPT = 1000
    private const val FLUSH_EVERY = 6
    const val PROMOTE_AFTER = 2

    private val pairs = LinkedHashMap<String, Int>()
    private val kept = LinkedHashMap<String, Pair<String, Int>>()
    private var loadedDir: File? = null
    private var pendingWrites = 0

    @JvmStatic
    @Synchronized
    fun ensureLoaded(dir: File) {
        if (loadedDir == dir) return
        pairs.clear()
        kept.clear()
        pendingWrites = 0
        val pairFile = File(dir, PAIR_FILE)
        if (pairFile.isFile) {
            pairFile.readLines().forEach { line ->
                val p = line.split('\t')
                if (p.size < 3) return@forEach
                val left = surface(p[0]) ?: return@forEach
                val right = surface(p[1]) ?: return@forEach
                pairs[key(left, right)] = (p[2].toIntOrNull() ?: 1).coerceAtLeast(1)
            }
        }
        val keptFile = File(dir, KEPT_FILE)
        if (keptFile.isFile) {
            keptFile.readLines().forEach { line ->
                val p = line.split('\t')
                if (p.size < 3) return@forEach
                val typed = surface(p[0]) ?: return@forEach
                val fixed = surface(p[1]) ?: return@forEach
                kept[typed] = fixed to (p[2].toIntOrNull() ?: 1).coerceAtLeast(1)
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

    /** One more use of [previous] followed by [word]. */
    @JvmStatic
    @Synchronized
    fun noteWord(dir: File, previous: String?, word: String) {
        ensureLoaded(dir)
        val left = previous?.let { surface(it) } ?: return
        val right = surface(word) ?: return
        if (left == right) return
        val k = key(left, right)
        pairs[k] = (pairs[k] ?: 0) + 1
        trimPairs()
        flushSoon(dir)
    }

    /** How much the user's own use of [previous] [word] should add to the dictionary score. */
    @JvmStatic
    @Synchronized
    fun bonus(previous: String, word: String): Int {
        val left = surface(previous) ?: return 0
        val right = surface(word) ?: return 0
        val count = pairs[key(left, right)] ?: 0
        return if (count >= 2) minOf(MAX_BONUS, 50 + 40 * count) else 0
    }

    /** Words that most often followed [previous], most typed first. */
    @JvmStatic
    @Synchronized
    fun top(previous: String, limit: Int = 4): List<String> {
        val left = surface(previous) ?: return emptyList()
        val prefix = "$left\t"
        return pairs.entries
            .filter { it.key.startsWith(prefix) && it.value >= 2 }
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key.substring(prefix.length) }
    }

    /**
     * The user left [typed] fixed as [fixed], and typed on. Returns true when this is the
     * [PROMOTE_AFTER]th time in a row, so the caller can make it a learned correction.
     */
    @JvmStatic
    @Synchronized
    fun noteKept(dir: File, typed: String, fixed: String): Boolean {
        ensureLoaded(dir)
        val from = surface(typed) ?: return false
        val to = surface(fixed) ?: return false
        if (from == to) return false
        val before = kept[from]
        val count = if (before != null && before.first == to) before.second + 1 else 1
        kept[from] = to to count
        while (kept.size > MAX_KEPT) kept.remove(kept.keys.first())
        flushSoon(dir, force = true)
        return count >= PROMOTE_AFTER
    }

    /** The user took the fix back. It starts again from zero. */
    @JvmStatic
    @Synchronized
    fun forgetKept(dir: File, typed: String) {
        ensureLoaded(dir)
        val from = surface(typed) ?: return
        if (kept.remove(from) != null) flushSoon(dir, force = true)
    }

    private const val MAX_BONUS = 180

    private fun trimPairs() {
        if (pairs.size <= MAX_PAIRS) return
        val it = pairs.entries.iterator()
        while (pairs.size > MAX_PAIRS && it.hasNext()) {
            if (it.next().value <= 1) it.remove()
        }
        while (pairs.size > MAX_PAIRS) pairs.remove(pairs.keys.first())
    }

    private fun flushSoon(dir: File, force: Boolean = false) {
        pendingWrites++
        if (!force && pendingWrites < FLUSH_EVERY) return
        pendingWrites = 0
        write(File(dir, PAIR_FILE), pairs.entries.joinToString("\n") { it.key + "\t" + it.value })
        write(File(dir, KEPT_FILE), kept.entries.joinToString("\n") { "${it.key}\t${it.value.first}\t${it.value.second}" })
    }

    private fun write(file: File, text: String) {
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        } catch (_: Throwable) {
            // Best effort: a failed write only loses a count.
        }
    }

    private fun key(left: String, right: String) = "$left\t$right"

    private fun surface(raw: String): String? {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch.isLetter()) sb.append(ch.lowercaseChar()) else if (ch == '\'' || ch == '’') sb.append('\'')
            else return null
        }
        return if (sb.length in 1..24 && sb.any { it.isLetter() }) sb.toString() else null
    }
}
