// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import app.securekeyboard.asr.DictationVocabulary
import helium314.keyboard.latin.autocorrect.LearnedWords
import java.io.File

/**
 * Learns names and uncommon words from dictation the user kept. A dictated phrase waits until the
 * next dictation or until the keyboard closes; it is learned only if it is still in the field, so
 * text the user deleted or undid right away is never learned. Never logged.
 */
class DictationWordLearner(private val dir: File) {
    private var pendingText: String? = null
    private var pendingWords: List<String> = emptyList()

    /** [text] was just committed. [isKnown] checks the main dictionary. */
    fun onCommitted(text: String, isKnown: (String) -> Boolean) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val words = DictationVocabulary.candidates(trimmed, isKnown)
        if (words.isEmpty()) {
            pendingText = null
            pendingWords = emptyList()
            return
        }
        pendingText = trimmed
        pendingWords = words
    }

    /**
     * Learn the waiting words if the phrase is still in the field. [textBeforeCursor] is a live
     * read of the field; null means it could not be read, and then nothing is learned.
     * @return the words learned.
     */
    fun confirm(textBeforeCursor: CharSequence?): List<String> {
        val text = pendingText ?: return emptyList()
        val words = pendingWords
        pendingText = null
        pendingWords = emptyList()
        if (textBeforeCursor == null || !textBeforeCursor.toString().contains(text)) return emptyList()
        DictationVocabulary.record(dir, words)
        // Typing benefits too: a learned word is a known word to autocorrect.
        for (word in words) LearnedWords.note(dir, word, null)
        return words
    }

    /** Forget the waiting phrase without learning it (password field, incognito, field cleared). */
    fun drop() {
        pendingText = null
        pendingWords = emptyList()
    }

    val hasPending: Boolean get() = pendingText != null
}
