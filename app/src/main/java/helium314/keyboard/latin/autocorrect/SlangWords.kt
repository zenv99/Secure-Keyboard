// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * Common slang and texting spellings. This list is original to Secure Keyboard.
 * A typed slang word is a real word: it is suggested, and it is not autocorrected.
 */
object SlangWords {
    private val words = listOf(
        "lol", "lmao", "lmfao", "rofl", "omg", "omw", "brb", "btw", "imo", "imho",
        "idk", "idc", "smh", "tbh", "ngl", "istg", "irl", "rn", "af", "bc", "cuz",
        "tho", "gonna", "wanna", "gotta", "kinda", "sorta", "ya", "yall", "yeah",
        "yea", "yup", "nah", "ok", "okay", "bro", "fam", "fr", "sus", "lit", "vibe",
        "cap", "slay", "yeet", "lowkey", "highkey", "aint", "bruh",
    ).toSet()

    fun isSlang(word: String): Boolean {
        val key = word.trim().lowercase().replace("'", "").replace("’", "")
        return key in words
    }

    /** Every intentional slang spelling. Tests run each one through every correction path. */
    fun all(): Set<String> = words

    /** Slang that starts with [prefix], for the suggestion strip. Not an autocorrect. */
    fun completions(prefix: String): List<String> {
        val key = prefix.trim().lowercase()
        if (key.length < 2) return emptyList()
        return words.filter { it.startsWith(key) && it != key }.sorted().take(4)
    }
}
