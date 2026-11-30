// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import android.util.Log
import java.io.File

/**
 * A typo the user has replaced with one word. The next time that typo is typed, the commit is
 * their choice. Zen (Nov 27): "it should remember what I correct" - one correction is enough
 * (it used to take two). A later different choice for the same typo replaces it.
 * Stored only in app-private storage.
 */
object CorrectionChoices {
    const val FILE_NAME = "correction_choices.txt"
    private const val MIN_COUNT = 1
    private const val FIX = "fix"

    private val counts = LinkedHashMap<String, Pair<String, Int>>()
    /** Typos the user fixed by moving the cursor back and picking a word. Used even with [choice] off. */
    private val fixes = HashSet<String>()
    private var loadedDir: File? = null

    @JvmStatic
    @Synchronized
    fun ensureLoaded(dir: File) {
        if (loadedDir == dir) return
        counts.clear()
        fixes.clear()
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
                if (parts.getOrNull(3) == FIX) fixes.add(typed)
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

    /** The word the user picked for [typed] after moving back onto it, or null. */
    @JvmStatic
    @Synchronized
    fun fixChoice(typed: String): String? {
        val key = normalize(typed) ?: return null
        if (key !in fixes) return null
        return counts[key]?.first
    }

    /** [typed] was fixed to [chosen] by moving back onto it: the next [typed] becomes [chosen]. */
    @JvmStatic
    @Synchronized
    fun noteFix(dir: File, typed: String, chosen: String) {
        ensureLoaded(dir)
        val key = normalize(typed) ?: return
        note(dir, typed, chosen)
        if (counts[key]?.first == chosen.trim()) {
            fixes.add(key)
            write(dir)
        }
    }

    @JvmStatic
    @Synchronized
    fun note(dir: File, typed: String, chosen: String) {
        ensureLoaded(dir)
        val key = normalize(typed) ?: return
        val word = chosen.trim()
        if (word.isEmpty() || key.equals(AutocorrectPolicy.lettersOf(word), ignoreCase = true)) return
        val previous = counts[key]
        if (previous != null && !previous.first.equals(word, ignoreCase = true)) fixes.remove(key)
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
        tmp.writeText(counts.entries.joinToString("\n") {
            "${it.key}\t${it.value.first}\t${it.value.second}" + if (it.key in fixes) "\t$FIX" else ""
        })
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
