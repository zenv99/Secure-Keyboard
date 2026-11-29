// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * Text that is not prose is left exactly as typed: anything after "://", web addresses,
 * email addresses, file paths, @handles, #tags and code identifiers (camelCase, snake_case).
 * Looks only at the token around the word being committed. Nothing is stored or logged.
 */
object ContextGuard {
    /**
     * @param before text before the cursor; it may end with [typed] (the composing word)
     * @param typed the word about to be committed
     * @param separator the key that ends the word, or null
     * @return true when autocorrect must commit [typed] unchanged
     */
    @JvmStatic
    fun keepsAsTyped(before: CharSequence?, typed: String?, separator: String?): Boolean {
        if (typed.isNullOrEmpty()) return false
        var prior = before?.toString() ?: ""
        if (prior.endsWith(typed)) prior = prior.substring(0, prior.length - typed.length)
        var start = prior.length
        while (start > 0 && !prior[start - 1].isWhitespace()) start--
        val lead = prior.substring(start)
        val token = lead + typed
        // A scheme ("https://", "file://") makes the rest of the token an address,
        // and "https" itself is not cut to "http" when ":" ends it.
        if (token.contains("://")) return true
        if (separator == ":" && typed.lowercase() in SCHEMES) return true
        // Emails and @handles; #tags.
        if (token.contains('@') || token.contains('#')) return true
        if (separator == "@") return true
        // File paths: "/sdcard/Downlods", "C:\Users", "~/notes".
        if (token.contains('/') || token.contains('\\') || token.startsWith("~")) return true
        if (separator == "/" || separator == "\\") return true
        // Web addresses without a scheme: "www.", or a word right after "name." ("example.com").
        if (token.startsWith("www.", ignoreCase = true)) return true
        if (lead.length >= 2 && lead.last() == '.' && lead[lead.length - 2].isLetterOrDigit()) return true
        // Code identifiers: snake_case, and letters glued to digits ("h264", "3bruh").
        if (token.contains('_')) return true
        if (lead.isNotEmpty() && lead.last().isDigit()) return true
        return isCamelCase(typed)
    }

    private val SCHEMES = setOf(
        "http", "https", "ftp", "ftps", "sftp", "ssh", "file", "mailto", "tel", "sms",
        "git", "ws", "wss", "content", "intent", "market", "geo",
    )

    /** A lowercase letter directly followed by a capital: "getView", "myVar", "iPhone". */
    @JvmStatic
    fun isCamelCase(word: String): Boolean {
        for (i in 1 until word.length) {
            if (word[i].isUpperCase() && word[i - 1].isLowerCase()) return true
        }
        return false
    }
}
