// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * Decisions that do not need the dictionary: what must never be rewritten,
 * and when a suggestion is too weak to apply on its own.
 */
object AutocorrectPolicy {
    /**
     * A word the user (or a text replacement) owns is not a typo.
     * Learned history and words restored with backspace are ignored in password,
     * incognito, and no-personalized-learning fields. The user dictionary and
     * text-replacement shortcuts are still left alone there, so a shortcut is
     * not rewritten into a different word.
     */
    fun keepTypedWord(
        inUserDictionary: Boolean,
        inLearnedHistory: Boolean,
        acceptedAfterRevert: Boolean,
        isTextReplacement: Boolean,
        blocksPersonalization: Boolean,
    ): Boolean {
        if (isTextReplacement || inUserDictionary) return true
        if (blocksPersonalization) return false
        return inLearnedHistory || acceptedAfterRevert
    }

    /** URLs, emails, numbers, and dotted tokens are typed on purpose. */
    fun isLiteralToken(word: String): Boolean {
        if (word.isEmpty()) return false
        for (ch in word) {
            if (ch.isDigit() || ch == '@' || ch == '#' || ch == '.' || ch == '/' || ch == ':' || ch == '%' || ch == '+' || ch == '?' || ch == '&' || ch == '=') {
                return true
            }
        }
        return false
    }

    /**
     * @param typedIsKnown the typed word is already in a dictionary
     * @param forced whitelist or shortcut the user (or a dictionary) asked to expand
     * @return true when this suggestion must not replace the typed word
     */
    fun suppressCorrection(typed: String, candidate: String, typedIsKnown: Boolean, forced: Boolean): Boolean {
        if (isLiteralToken(typed)) return true
        // A dictionary word, a learned word, or a shortcut is never replaced.
        // The only change on space is capitalization: "i" to "I", or the first letter
        // at the start of a sentence. "Thinking" must not become "Thing" or "drinking".
        if (typedIsKnown) return !allowedCapitalization(typed, candidate)
        // A suggestion that is only punctuation must not replace a word. Shortcuts the user
        // defined may still expand, because those are forced.
        if (!forced && candidate.none { it.isLetterOrDigit() } && typed.any { it.isLetterOrDigit() }) return true
        if (forced) return false
        if (!ProximityAutocorrect.isPlausibleCorrection(typed, candidate)) return true
        return false
    }

    /**
     * True when [candidate] is the same word with only the capitalization iOS applies:
     * the pronoun "i", or a single capital at the start of a sentence.
     */
    fun allowedCapitalization(typed: String, candidate: String): Boolean {
        if (!isCaseApostropheOrAccentOnly(typed, candidate)) return false
        // "i" → "I", a sentence capital, or an accent on the same letters ("ne" → "né").
        // Not an all-caps rewrite of a word the user typed in lowercase.
        val typedChars = typed.filter { it.isLetter() }
        val candidateChars = candidate.filter { it.isLetter() }
        if (typedChars.length > 1 && typedChars.any { it.isLowerCase() }
            && candidateChars.drop(1).count { it.isUpperCase() } > typedChars.drop(1).count { it.isUpperCase() }
        ) {
            return false
        }
        return true
    }

    /**
     * A non-word is committed only when the candidate is a small, adjacent edit and
     * its score leads the next candidate by a wide margin. Otherwise it stays typed
     * and the strip shows the suggestions.
     */
    fun clearlyBetter(typed: String, candidate: String, candidateScore: Int, runnerUpScore: Int): Boolean {
        if (isCaseApostropheOrAccentOnly(typed, candidate)) return true
        // The confidence bar is the autocorrect threshold, applied by the caller.
        // This only rejects a candidate the keys do not support, or one that lost to another suggestion.
        if (!ProximityAutocorrect.isPlausibleCorrection(typed, candidate)) return false
        return runnerUpScore <= 0 || candidateScore > runnerUpScore
    }

    fun runnerUpScore(words: Iterable<helium314.keyboard.latin.suggestions.SuggestedWordInfo>, candidate: String, typed: String): Int {
        var best = 0
        for (info in words) {
            if (info.word.equals(candidate, ignoreCase = true)) continue
            if (info.word.equals(typed, ignoreCase = true)) continue
            if (info.isKindOf(helium314.keyboard.latin.suggestions.SuggestedWordInfo.KIND_TYPED)) continue
            if (info.score > best) best = info.score
        }
        return best
    }

    fun isCaseApostropheOrAccentOnly(typed: String, candidate: String): Boolean {
        return fold(typed) == fold(candidate)
    }

    private fun fold(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word) {
            if (ch == '\'' || ch == '’') continue
            if (!ch.isLetter()) continue
            sb.append(KeyGeometry.baseLetter(ch))
        }
        return sb.toString()
    }

    /** Same-length edits must be neighbouring keys. A different length is judged by the aligner. */
    fun substitutionsAreAdjacent(typed: String, candidate: String): Boolean {
        val a = lettersOf(typed)
        val b = lettersOf(candidate)
        if (a.length != b.length) return true
        for (i in a.indices) {
            if (a[i] == b[i]) continue
            if (KeyGeometry.qwertyDistance(a[i], b[i]) > KeyGeometry.ADJACENT) return false
        }
        return true
    }

    fun lettersOf(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word) {
            if (ch.isLetter()) sb.append(KeyGeometry.baseLetter(ch))
        }
        return sb.toString()
    }
}
