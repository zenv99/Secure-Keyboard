// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Real-word slips that the previous word gives away (Zen's test sentences, Nov 27). */
class ContextRepairTest {
    private val bigrams = mapOf(
        "are you" to 190, "are yo" to 0,
        "the way" to 165, "the war" to 70, "the was" to 0,
        "food on" to 115, "food o" to 0,
        "see you" to 185, "see yo" to 0,
        "the cat" to 120, "the car" to 140,
        "just love" to 140, "just live" to 95,
        "my bat" to 20, "my bay" to 30,
        "my boy" to 150, "my boo" to 0,
    )
    private val ngram = ContextCorrection.NgramScore { left, right -> bigrams["$left $right"] ?: 0 }

    @Test fun aWordThatDoesNotFitBecomesTheCommonPairOneSlipAway() {
        assertEquals("you", ContextCorrection.repairRealWord("yo", "are", ngram))   // missed u
        assertEquals("you", ContextCorrection.repairRealWord("yo", "see", ngram))
        assertEquals("way", ContextCorrection.repairRealWord("was", "the", ngram))  // s and y are far apart, so this needs a very clear winner
        assertEquals("on", ContextCorrection.repairRealWord("o", "food", ngram))   // missed n
    }

    @Test fun aWordThatAlreadyFitsOrHasNoClearWinnerStays() {
        assertNull(ContextCorrection.repairRealWord("cat", "the", ngram))  // "the cat" is common: keep it
        assertNull(ContextCorrection.repairRealWord("live", "just", ngram)) // "just live" is plausible
        assertNull(ContextCorrection.repairRealWord("bat", "my", ngram))   // nothing strong nearby
        if (SlangWords.isSlang("boo")) assertNull(ContextCorrection.repairRealWord("boo", "my", ngram)) // slang is meant
        assertNull(ContextCorrection.repairRealWord("yo", null, ngram))    // no previous word
        assertNull(ContextCorrection.repairRealWord("yo", "", ngram))
        assertNull(ContextCorrection.repairRealWord("iPhone", "my", ngram))
        // A far-key slip needs a far stronger pair: "the war" (70) is not enough to leave "the wax".
        assertNull(ContextCorrection.repairRealWord("wax", "the", ContextCorrection.NgramScore { l, r ->
            if ("$l $r" == "the war") 120 else 0 }))
    }

    @Test fun twoSlipMissesPickTheSuggestionThatFitsTheSentence() {
        val pairs = mapOf("you want" to 170, "you what" to 20, "to meet" to 150, "to net" to 15, "to met" to 10)
        val score = ContextCorrection.NgramScore { l, r -> pairs["$l $r"] ?: 0 }
        assertEquals("want", ContextCorrection.rerankBySentence("what", "you", listOf("what", "want", "whats"), score))
        assertEquals("meet", ContextCorrection.rerankBySentence("net", "to", listOf("net", "nett", "meet", "met"), score))
        // Only the top five suggestions, and only a clear winner.
        assertNull(ContextCorrection.rerankBySentence("net", "to", listOf("net", "a", "b", "c", "d", "meet"), score))
        assertNull(ContextCorrection.rerankBySentence("what", "you", listOf("what", "whit"), score))
    }
}
