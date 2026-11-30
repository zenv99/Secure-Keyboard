// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import helium314.keyboard.latin.common.Constants

/**
 * The edge between the space bar and the letters above it moves with the word being typed,
 * the way iOS does it.
 *
 * After a complete word, a tap on the lowest fifth of c, v, b, n or m (or another letter right
 * above the space bar) is a space when no dictionary word goes on with that letter and no
 * suggestion does: "brown|c fox" was a thumb landing just above the space bar. In the middle
 * of a word, a tap on the top edge of the space bar under a letter that the dictionary and the
 * suggestions both continue with is that letter. Taps away from the edge are never moved, and
 * nothing moves until the suggestions and the word list have caught up with the word typed.
 */
object SpaceBoundary {
    /** Lower part of a bottom-row letter, as a fraction of its height, that may become a space. */
    const val LETTER_BAND = 0.20f

    /** Upper part of the space bar, as a fraction of its height, that may become the letter above. */
    const val SPACE_BAND = 0.22f

    @Volatile private var typedLength = 0
    @Volatile private var typedIsWord = false
    @Volatile private var suggestedFor = ""
    @Volatile private var composing = ""
    @Volatile private var continuations: Set<Char> = emptySet()
    @Volatile private var dictionaryNext: Pair<String, Set<Char>>? = null

    /** A dictionary word at least this common keeps its next letter a letter. */
    const val CONTINUATION_MIN_PROBABILITY = 40

    /** Letters that continue [typed] in the dictionary; null when the word list is not ready. */
    @JvmStatic
    fun dictionaryContinuations(typed: String, next: Set<Char>?) {
        dictionaryNext = if (next == null) null else typed to next
    }

    @JvmStatic
    fun update(typed: String?, typedIsWord: Boolean, words: List<String>?) {
        val prefix = (typed ?: "").lowercase()
        val next = HashSet<Char>()
        if (prefix.isNotEmpty() && words != null) {
            for (raw in words) {
                val word = raw.lowercase()
                if (word.length > prefix.length && word.startsWith(prefix)) next.add(word[prefix.length])
            }
        }
        continuations = next
        suggestedFor = typed ?: ""
        typedLength = suggestedFor.length
        this.typedIsWord = typedLength > 0 && typedIsWord
    }

    /**
     * The word being composed after each key. The rule only acts when the suggestions
     * were made for exactly this word, so a fast typist never gets a decision made for
     * the previous word.
     */
    @JvmStatic
    fun typing(typed: String?) {
        composing = typed ?: ""
    }

    /** Pure rule, for tests: should a tap on [letter] at [fractionDown] of its height be a space? */
    @JvmStatic
    fun letterBecomesSpace(letter: Char, fractionDown: Float, typedLength: Int, typedIsWord: Boolean, likely: Set<Char>): Boolean =
        typedLength > 0 && typedIsWord && fractionDown >= 1f - LETTER_BAND && letter !in likely

    /** Pure rule, for tests: should a tap at [fractionDown] of the space bar's height be [letter]? */
    @JvmStatic
    fun spaceBecomesLetter(letter: Char, fractionDown: Float, typedLength: Int, typedIsWord: Boolean, likely: Set<Char>): Boolean =
        typedLength > 0 && !typedIsWord && fractionDown <= SPACE_BAND && letter in likely

    /** Called with the key the hit test chose. Returns that key, the space bar, or the letter above it. */
    @JvmStatic
    fun adjust(keyboard: Keyboard, chosen: Key, touchX: Int, touchY: Int): Key {
        if (!helium314.keyboard.latin.TypingAddons.on(helium314.keyboard.latin.TypingAddons.spaceEdge)) return chosen
        val space = keyboard.getKey(Constants.CODE_SPACE) ?: return chosen
        if (touchX < space.x || touchX >= space.x + space.width) return chosen
        val length = typedLength
        if (length == 0 || composing != suggestedFor) return chosen
        val isWord = typedIsWord
        if (chosen === space) {
            if (isWord) return chosen
            val above = letterAbove(keyboard, space, touchX) ?: return chosen
            val fraction = (touchY - space.y).toFloat() / space.height.coerceAtLeast(1)
            val letter = letterOf(above) ?: return chosen
            // Only a letter that the dictionary says can go on from here.
            val fromDictionary = dictionaryNext ?: return chosen
            if (fromDictionary.first != composing || letter !in fromDictionary.second) return chosen
            return if (spaceBecomesLetter(letter, fraction, length, isWord, NextKeyBias.likelyLetters())) above else chosen
        }
        val letter = letterOf(chosen) ?: return chosen
        if (!isWord) return chosen
        if (letterAbove(keyboard, space, touchX) !== chosen) return chosen
        // Only when the dictionary says no word goes on with this letter ("brown" + c).
        val fromDictionary = dictionaryNext ?: return chosen
        if (fromDictionary.first != composing || letter in fromDictionary.second) return chosen
        val fraction = (touchY - chosen.y).toFloat() / chosen.height.coerceAtLeast(1)
        return if (letterBecomesSpace(letter, fraction, length, isWord, NextKeyBias.likelyLetters() + continuations)) space else chosen
    }

    /** The letter key in the row right above the space bar whose column holds [x]. */
    private fun letterAbove(keyboard: Keyboard, space: Key, x: Int): Key? {
        var best: Key? = null
        for (key in keyboard.sortedKeys) {
            if (key.isSpacer || letterOf(key) == null) continue
            if (key.y + key.height > space.y) continue
            if (x < key.x || x >= key.x + key.width + key.horizontalGap) continue
            if (best == null || key.y > best.y) best = key
        }
        // Only the row that touches the space bar's row.
        if (best != null && space.y - (best.y + best.height) > best.height / 2) return null
        return best
    }

    private fun letterOf(key: Key): Char? {
        val code = key.code
        if (code < 'A'.code || code > 'z'.code) return null
        val ch = Character.toLowerCase(code.toChar())
        return if (ch in 'a'..'z') ch else null
    }
}
