// SPDX-License-Identifier: GPL-3.0-only
package app.securekeyboard.asr

import java.io.File

/**
 * Personal word list built from the user's own dictation: names and other words the main
 * dictionary does not know. The top words go into whisper's initial prompt so they are heard
 * right next time. One small file in app-private storage (allowBackup is false). Never logged,
 * never sent anywhere. The keyboard writes it; the :asr process only reads it.
 */
object DictationVocabulary {
    const val FILE_NAME = "dictation_words.txt"
    /** Words kept on disk. The least used go first. */
    const val MAX_STORED = 400
    /** Words offered to whisper per hold. */
    const val PROMPT_WORDS = 30
    /** About 50 tokens, well inside whisper's 224-token prompt, leaving room for the carry words. */
    const val PROMPT_CHAR_BUDGET = 200

    private class Entry(var word: String, var count: Int, var last: Long)

    private val entries = LinkedHashMap<String, Entry>()
    private var loadedDir: File? = null
    private var clock = 0L

    /**
     * Words in [text] worth remembering: not known to the main dictionary, or capitalized in the
     * middle of a sentence (a name). [isKnown] checks the main dictionary.
     */
    fun candidates(text: String, isKnown: (String) -> Boolean): List<String> {
        val out = ArrayList<String>()
        var sentenceStart = true
        for (raw in text.split(Regex("\\s+"))) {
            if (raw.isEmpty()) continue
            val word = raw.trim { !it.isLetter() && it != '\'' && it != '-' }.trim('\'', '-')
            val endsSentence = raw.trimEnd('"', '\'', ')').let { it.endsWith('.') || it.endsWith('!') || it.endsWith('?') }
            val handleOrLink = raw.any { it == '@' || it == '#' || it == '/' || it == ':' || it == '_' || it.isDigit() }
            if (!handleOrLink && isWordShape(word)) {
                val capitalized = word[0].isUpperCase() && word.drop(1).any { it.isLowerCase() }
                val name = capitalized && !sentenceStart && word != "I" && !word.startsWith("I'")
                val unknown = !isKnown(word) && !isKnown(word.lowercase())
                if (unknown || name) out.add(word)
            }
            sentenceStart = endsSentence || raw.endsWith('\n')
        }
        return out
    }

    private fun isWordShape(word: String): Boolean {
        if (word.length !in 2..32) return false
        if (word.any { it.isDigit() || it == '@' || it == '/' || it == ':' || it == '#' || it == '_' }) return false
        return word.count { it.isLetter() } >= 2
    }

    @Synchronized
    fun ensureLoaded(dir: File) {
        if (loadedDir == dir) return
        entries.clear()
        clock = 0L
        val file = File(dir, FILE_NAME)
        if (file.isFile) {
            try {
                file.readLines().forEach { line ->
                    val parts = line.split('\t')
                    val word = parts.getOrNull(0)?.trim().orEmpty()
                    if (!isWordShape(word)) return@forEach
                    val count = parts.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val last = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                    entries[word.lowercase()] = Entry(word, count, last)
                    if (last > clock) clock = last
                }
            } catch (_: Exception) {
                entries.clear()
            }
        }
        loadedDir = dir
    }

    /** Count one kept use of each word. The latest spelling wins (Ketut, not ketut). */
    @Synchronized
    fun record(dir: File, words: List<String>) {
        if (words.isEmpty()) return
        ensureLoaded(dir)
        for (word in words) {
            if (!isWordShape(word)) continue
            clock++
            val key = word.lowercase()
            val entry = entries[key]
            if (entry == null) entries[key] = Entry(word, 1, clock)
            else {
                entry.count++
                entry.last = clock
                if (word[0].isUpperCase() || entry.word[0].isLowerCase()) entry.word = word
            }
        }
        trim()
        write(dir)
    }

    @Synchronized
    fun contains(dir: File, word: String): Boolean {
        ensureLoaded(dir)
        return entries.containsKey(word.lowercase())
    }

    @Synchronized
    fun size(dir: File): Int {
        ensureLoaded(dir)
        return entries.size
    }

    /** Most used first, most recent breaks a tie. */
    @Synchronized
    fun top(dir: File, n: Int = PROMPT_WORDS): List<String> {
        ensureLoaded(dir)
        return entries.values.sortedWith(compareByDescending<Entry> { it.count }.thenByDescending { it.last })
            .take(n).map { it.word }
    }

    /** Up to [PROMPT_WORDS] words that fit in [PROMPT_CHAR_BUDGET] characters. */
    fun promptWords(dir: File): List<String> {
        val out = ArrayList<String>()
        var used = 0
        for (word in top(dir, PROMPT_WORDS)) {
            val cost = word.length + 2
            if (used + cost > PROMPT_CHAR_BUDGET) break
            out.add(word)
            used += cost
        }
        return out
    }

    /** Whisper initial prompt: the user's words first, then the carry words of this hold. */
    fun biasPrompt(words: List<String>, carry: String): String {
        if (words.isEmpty()) return carry
        val glossary = words.joinToString(", ") + "."
        return if (carry.isBlank()) glossary else "$glossary $carry"
    }

    /** Delete the list from disk and memory. Part of "Wipe everything learned". */
    @Synchronized
    fun wipe(dir: File) {
        File(dir, FILE_NAME).delete()
        File(dir, "$FILE_NAME.tmp").delete()
        entries.clear()
        clock = 0L
        loadedDir = dir
    }

    /** The :asr process reads fresh each hold, since the keyboard process writes the file. */
    @Synchronized
    fun reload(dir: File) {
        loadedDir = null
        ensureLoaded(dir)
    }

    private fun trim() {
        val extra = entries.size - MAX_STORED
        if (extra <= 0) return
        entries.values.sortedWith(compareBy<Entry> { it.count }.thenBy { it.last }).take(extra)
            .forEach { entries.remove(it.word.lowercase()) }
    }

    private fun write(dir: File) {
        val file = File(dir, FILE_NAME)
        val tmp = File(dir, "$FILE_NAME.tmp")
        try {
            tmp.writeText(entries.values.joinToString("\n") { "${it.word}\t${it.count}\t${it.last}" })
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        } catch (_: Exception) {
            tmp.delete()
        }
    }
}
