// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A rare real word that does not fit the word before it is replaced; a common one never is. */
class PairContextTest {
    init {
        CommonPairs.loadForTest(listOf("are\tyou\t160", "after\tlunch\t170", "went\tto\t150", "that\tplace\t130", "come\tsoon\t150", "will\tsee\t170"))
    }

    private val ngram = ContextCorrection.NgramScore { left, right -> CommonPairs.score(left, right) }
    private val frequency = mapOf("yo" to 59, "you" to 171, "lynch" to 41, "lunch" to 135, "places" to 120, "place" to 130, "cone" to 84, "come" to 160, "seen" to 150, "see" to 190)
    private val freq: (String) -> Int = { frequency[it] ?: -1 }

    @Test fun aRareWordIsRepairedFromTheWordBefore() {
        assertEquals("you", ContextCorrection.repairRealWord("yo", "are", ngram, freq))
        assertEquals("lunch", ContextCorrection.repairRealWord("lynch", "after", ngram, freq))
    }

    @Test fun theWordAfterFixesARareWord() {
        // "will it cone soon": "cone" is rare, "come soon" is a common pair.
        assertEquals("come", ContextCorrection.lookBack("it", "cone", "soon", emptyList(), ngram, freq))
    }

    @Test fun aCommonWordIsNeverReplaced() {
        assertNull(ContextCorrection.repairRealWord("places", "that", ngram, freq))
    }

    @Test fun aCommonWordWithNoPairIsFixedWhenTheSlipMakesAVeryCommonPair() {
        // "I will seen you": "will see" is a very common pair, "will seen" has none.
        assertEquals("see", ContextCorrection.repairRealWord("seen", "will", ngram, freq))
    }

    @Test fun aWordThatFitsStays() {
        assertNull(ContextCorrection.repairRealWord("you", "are", ngram, freq))
    }

    @Test fun anUnknownPairScoresZero() {
        assertEquals(0, CommonPairs.score("banana", "phone"))
    }
}
