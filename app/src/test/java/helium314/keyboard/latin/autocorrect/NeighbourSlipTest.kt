// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A thumb miss onto the next key is fixed; a rare word or a name is left alone. */
class NeighbourSlipTest {
    private val words = ProximityAutocorrect.ListWords(
        listOf(
            "park" to 190, "lark" to 120, "mark" to 200, "dark" to 200, "bark" to 150, "oar" to 90,
            "report" to 200, "reprint" to 90, "repair" to 150, "the" to 255, "store" to 220,
            "bought" to 210, "brought" to 220, "ketut" to 0,
        ).filter { it.second > 0 }.map { ProximityAutocorrect.VocabWord(it.first, it.second) },
    )

    @Test fun oneKeyOverBeatsFarKeyWords() {
        // "oark": p and l sit next to o; m, d and b do not. Park is the common one.
        assertEquals("park", ProximityAutocorrect.commonOneEdit("oark", words))
    }

    @Test fun twoNeighbourSlipsFindTheCommonWord() {
        // p next to l, o next to i.
        assertEquals("report", ProximityAutocorrect.commonOneEdit("relrit", words))
    }

    @Test fun aRealWordStays() {
        assertNull(ProximityAutocorrect.commonOneEdit("bought", words))
        assertNull(ProximityAutocorrect.commonOneEdit("park", words))
    }

    @Test fun aNameIsNotRewritten() {
        assertNull(ProximityAutocorrect.commonOneEdit("ketut", words))
    }
}
