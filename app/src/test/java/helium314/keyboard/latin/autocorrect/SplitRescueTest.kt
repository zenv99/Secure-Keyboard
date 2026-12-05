// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SplitRescueTest {
    private class Words(private val probs: Map<String, Int>, private val pairs: Set<String> = emptySet()) :
        ProximityAutocorrect.WordSource {
        override val size = 0
        override fun word(index: Int) = ""
        override fun probability(index: Int) = 0
        override fun indexesNear(first: Char, distance: (Char, Char) -> Float) = IntArray(0)
        override fun exact(letters: String): Pair<String, Int>? {
            val hit = probs.entries.firstOrNull { it.key.lowercase() == letters } ?: return null
            return hit.key to hit.value
        }
        override fun pairScore(left: String, right: String) = if ("$left $right" in pairs) 120 else 0
    }

    private val words = Words(
        mapOf(
            "is" to 250, "the" to 255, "we" to 240, "he" to 240, "way" to 200, "an" to 230, "day" to 210,
            "new" to 205, "old" to 195, "sold" to 170, "good" to 215, "case" to 180, "bull" to 140,
            "have" to 225, "rare" to 120, "on" to 240, "lands" to 160, "mother" to 190, "Wayan" to 90,
            "cannot" to 120, "head" to 185, "sumber" to 80, "mas" to 60,
            "use" to 200, "issue" to 170, "see" to 200, "these" to 210,
        ),
        pairs = setOf("he have"),
    )

    private fun split(typed: String, sentenceStart: Boolean = false, competitor: String? = null) =
        SplitRescue.rescue(typed, words, sentenceStart, competitor)?.text

    @Test fun functionWordOnTheLeft() {
        assertEquals("is new", split("isnew"))
        assertEquals("the case", split("thecase"))
    }

    @Test fun functionWordOnTheRight() {
        assertEquals("day is", split("dayis"))
        assertEquals("head is", split("headis"))
    }

    @Test fun commonSplitBeatsNearMissWord() {
        assertEquals("is old", split("isold", competitor = "sold"))
    }

    @Test fun clearlyMoreCommonSingleWordWins() {
        val w = Words(mapOf("is" to 150, "old" to 150, "sold" to 200))
        assertNull(SplitRescue.rescue("isold", w, false, "sold"))
    }

    @Test fun swapOrBounceTypoIsNotASplit() {
        assertNull(split("isuse")) // issue, not "is use"
        assertNull(split("thesee")) // these, not "the see"
    }

    @Test fun namesAreNotSplitOnWeakAnchors() {
        assertNull(split("wayan")) // way + an: "an" is not an anchor
        assertNull(split("landon")) // -on is not an anchor
    }

    @Test fun pronounOnTheLeftNeedsABigram() {
        assertNull(split("webull"))
        assertEquals("he have", split("hehave"))
    }

    @Test fun rareContentPartIsNotABoundary() {
        assertNull(split("israre"))
    }

    @Test fun dictionaryWordsCapitalsAndSymbolsStay() {
        assertNull(split("cannot"))
        assertNull(split("Wayan"))
        assertNull(split("isNew"))
        assertNull(split("Isnew", sentenceStart = false))
        assertEquals("is new", split("Isnew", sentenceStart = true))
        assertNull(split("isnew1"))
        assertNull(split("is.new"))
    }

    @Test fun shortAndLongTokensStay() {
        assertNull(split("isno"))
        assertNull(split("is".repeat(13)))
    }

    @Test fun indonesianWordsStay() {
        assertNull(split("sumbermas"))
    }
}
