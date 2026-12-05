// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import java.io.File

/**
 * Words the user typed and kept. AOSP UserHistoryDictionary records a word on the
 * first commit (count 1) and raises it when it is typed again. This store does that
 * immediately, on device, so a word is kept after one use and is still there after
 * the process starts again. Password and other no-learning fields must not call [note].
 */
object LearnedWords {
    const val FILE_NAME = "learned_words.txt"
    const val BIGRAM_FILE = "learned_bigrams.txt"
    private const val MAX_WORDS = 4000

    private val counts = LinkedHashMap<String, Int>()
    private val next = LinkedHashMap<String, LinkedHashSet<String>>()
    private var loadedDir: File? = null

    @JvmStatic
    @Synchronized
    fun reload(dir: File) {
        loadedDir = null
        ensureLoaded(dir)
    }

    @JvmStatic
    @Synchronized
    fun ensureLoaded(dir: File) {
        if (loadedDir == dir) return
        counts.clear()
        next.clear()
        val file = File(dir, FILE_NAME)
        if (file.isFile) {
            PrivateFile.readLines(file).forEach { line ->
                val parts = line.split('\t')
                val word = normalize(parts.firstOrNull().orEmpty()) ?: return@forEach
                val count = parts.getOrNull(1)?.toIntOrNull() ?: 1
                counts[word] = count.coerceAtLeast(1)
            }
        }
        val bigrams = File(dir, BIGRAM_FILE)
        if (bigrams.isFile) {
            PrivateFile.readLines(bigrams).forEach { line ->
                val parts = line.split('\t')
                if (parts.size < 2) return@forEach
                val left = normalize(parts[0]) ?: return@forEach
                val right = normalize(parts[1]) ?: return@forEach
                next.getOrPut(left) { LinkedHashSet() }.add(right)
            }
        }
        loadedDir = dir
    }

    @JvmStatic
    @Synchronized
    fun remembers(word: String): Boolean {
        val key = normalize(word) ?: return false
        return (counts[key] ?: 0) >= 1
    }

    /** Record one use. The word is kept from this call, matching AOSP's first history update. */
    @JvmStatic
    @Synchronized
    fun note(dir: File, word: String, previous: String?) {
        ensureLoaded(dir)
        val key = normalize(word) ?: return
        counts[key] = (counts[key] ?: 0) + 1
        val prev = previous?.let { normalize(it) }
        if (prev != null && prev != key) {
            val set = next.getOrPut(prev) { LinkedHashSet() }
            set.remove(key)
            set.add(key)
            while (set.size > 8) set.remove(set.first())
        }
        trim()
        write(dir)
    }

    @JvmStatic
    @Synchronized
    fun count(word: String): Int {
        val key = normalize(word) ?: return 0
        return counts[key] ?: 0
    }

    /** Words the user types often that continue [prefix], highest count first. */
    @JvmStatic
    @Synchronized
    fun ranked(prefix: String): List<Pair<String, Int>> {
        val key = prefix.trim().lowercase()
        if (key.length < 2) return emptyList()
        return counts.entries
            .filter { it.key.startsWith(key) && it.key != key }
            .sortedByDescending { it.value }
            .take(4)
            .map { it.key to it.value }
    }

    @JvmStatic
    fun completions(prefix: String): List<String> {
        val key = prefix.trim().lowercase()
        if (key.length < 2) return emptyList()
        return counts.keys.filter { it.startsWith(key) && it != key }.take(4)
    }

    @JvmStatic
    fun nextWords(previous: String): List<String> {
        val key = normalize(previous) ?: return emptyList()
        val own = PersonalNgrams.top(previous)
        val rest = next[key]?.toList().orEmpty().filter { it !in own }
        return (own + rest).take(4)
    }

    @Synchronized
    fun forgetIfLoadedFrom(dir: File) {
        if (loadedDir == dir) {
            counts.clear()
            next.clear()
            loadedDir = dir
        }
    }

    private fun trim() {
        val extra = counts.size - MAX_WORDS
        if (extra <= 0) return
        val it = counts.keys.iterator()
        var left = extra
        while (left > 0 && it.hasNext()) {
            it.next()
            it.remove()
            left--
        }
    }

    private fun write(dir: File) {
        PrivateFile.write(File(dir, FILE_NAME), counts.entries.joinToString("\n") { "${it.key}\t${it.value}" })
        val lines = ArrayList<String>()
        for ((left, rights) in next) for (right in rights) lines.add("$left\t$right")
        PrivateFile.write(File(dir, BIGRAM_FILE), lines.joinToString("\n"))
    }

    private fun normalize(raw: String): String? {
        val word = raw.trim().lowercase()
        if (word.length !in 2..40) return null
        if (word.any { it.isWhitespace() || it.isDigit() || it == '@' || it == '/' || it == ':' }) return null
        if (word.none { it.isLetter() }) return null
        return word
    }
}
