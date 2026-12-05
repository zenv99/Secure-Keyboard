// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import android.content.Context

/**
 * About 7,700 common English word pairs ("are you", "after lunch", "went to"), with a score from
 * 0 to 255. The bundled dictionary holds almost no pairs, so a word that does not fit the word
 * before it could never be noticed. The list was written for this keyboard from grammar
 * patterns and every word in it is a dictionary word. It is read from the app's assets, and
 * the pairs are used only to compare candidates, never shown or stored anywhere else.
 */
object CommonPairs {
    const val ASSET = "common_pairs_en.txt"

    private val scores = HashMap<String, Int>(16384)
    @Volatile private var loaded = false

    @JvmStatic
    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        try {
            context.assets.open(ASSET).bufferedReader().useLines { lines -> lines.forEach { parse(it) } }
        } catch (_: Throwable) {
            // A missing list only means no pair scores.
        }
        loaded = true
    }

    /** Test hook: load from lines instead of the assets. */
    @JvmStatic
    @Synchronized
    fun loadForTest(lines: List<String>) {
        scores.clear()
        lines.forEach { parse(it) }
        loaded = true
    }

    private fun parse(line: String) {
        if (line.isEmpty() || line[0] == '#') return
        val p = line.split('\t')
        if (p.size < 3) return
        scores["${p[0]}\t${p[1]}"] = p[2].toIntOrNull() ?: return
    }

    @JvmStatic
    fun score(previous: String, word: String): Int {
        if (!loaded) return 0
        val left = surface(previous)
        val right = surface(word)
        if (left.isEmpty() || right.isEmpty()) return 0
        return scores["$left\t$right"] ?: 0
    }

    private fun surface(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch.isLetter()) sb.append(ch.lowercaseChar()) else if (ch == '\'' || ch == '’') sb.append('\'')
        }
        return sb.toString()
    }
}
