// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MisspellRescueTest {
    private class Words(private val probs: Map<String, Int>) : ProximityAutocorrect.WordSource {
        private val list = probs.entries.toList()
        override val size get() = list.size
        override fun word(index: Int) = list[index].key
        override fun probability(index: Int) = list[index].value
        override fun indexesNear(first: Char, distance: (Char, Char) -> Float) = IntArray(0)
        override fun sameFirst(first: Char): IntArray =
            list.indices.filter { list[it].key[0].lowercaseChar() == first.lowercaseChar() }.toIntArray()
        override fun exact(letters: String): Pair<String, Int>? =
            probs[letters]?.let { letters to it }
    }

    private val words = Words(
        mapOf(
            "weaponry" to 120, "weapons" to 150, "privileges" to 130, "privilege" to 140, "government" to 180,
            "restaurant" to 150, "definitely" to 160, "separate" to 150, "separately" to 120,
            "receive" to 200, "received" to 175, "believe" to 175, "beautiful" to 165, "beautifully" to 100,
            "necessary" to 160, "address" to 170, "addressed" to 140, "accommodation" to 125, "accommodations" to 100,
            "sidharth" to 20,
        ),
    )

    private fun fix(typed: String, sentenceStart: Boolean = false) = MisspellRescue.rescue(typed, words, sentenceStart)

    @Test fun cognitiveMisspellingsAreFixed() {
        assertEquals("weaponry", fix("weaponary"))
        assertEquals("privileges", fix("privelleges"))
        assertEquals("government", fix("goverment"))
        assertEquals("restaurant", fix("restaraunt"))
        assertEquals("definitely", fix("definately"))
        assertEquals("necessary", fix("neccessary"))
        assertEquals("accommodation", fix("accomodation"))
    }

    @Test fun aSwappedPairIsCheap() {
        assertEquals("receive", fix("recieve"))
        assertEquals("beautiful", fix("beatuiful"))
    }

    @Test fun sixLettersAndUnderAreLeftToTheOtherStages() {
        assertNull(fix("wepons"))
        assertNull(fix("separt"))
    }

    @Test fun aRealWordIsNeverTouched() {
        assertNull(fix("government"))
        assertNull(fix("separate"))
    }

    @Test fun anUnknownNameStaysWhenNothingIsClose() {
        assertNull(fix("siddharthx"))
        assertNull(fix("nguyenpmx"))
    }

    @Test fun twoCloseAnswersAbstain() {
        // One edit from both words, equally common: say nothing.
        val w = Words(mapOf("reserved" to 150, "reserves" to 150))
        assertNull(MisspellRescue.rescue("reservee", w, false))
    }

    @Test fun capitalsKeepNames() {
        assertNull(fix("Weaponary"))
        assertEquals("weaponry", fix("Weaponary", sentenceStart = true))
        assertNull(fix("WEAPONARY"))
    }

    @Test fun nothingWithDigitsOrApostrophes() {
        assertNull(fix("weapon4ry"))
        assertNull(fix("weapon'ary"))
    }

    @Test fun farAwayWordsAreNotChosen() {
        assertNull(fix("qwertyuiop"))
        assertNull(fix("zzzzzzzzz"))
    }
}
