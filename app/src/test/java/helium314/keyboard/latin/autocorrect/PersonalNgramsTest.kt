// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PersonalNgramsTest {
    private fun dir() = File.createTempFile("pnx", "").let { it.delete(); it.mkdirs(); it }

    @Test fun aPairTypedOnceAddsNothingButRepeatedUseDoes() {
        val d = dir()
        PersonalNgrams.reload(d)
        PersonalNgrams.noteWord(d, "on", "my")
        assertEquals(0, PersonalNgrams.bonus("on", "my"))
        PersonalNgrams.noteWord(d, "on", "my")
        assertTrue(PersonalNgrams.bonus("on", "my") >= 120)
        repeat(10) { PersonalNgrams.noteWord(d, "on", "my") }
        assertEquals(180, PersonalNgrams.bonus("on", "my"))
    }

    @Test fun nextWordsAreRankedByHowOftenTheyWereTyped() {
        val d = dir()
        PersonalNgrams.reload(d)
        repeat(2) { PersonalNgrams.noteWord(d, "see", "you") }
        repeat(5) { PersonalNgrams.noteWord(d, "see", "them") }
        assertEquals(listOf("them", "you"), PersonalNgrams.top("see"))
    }

    @Test fun aKeptCorrectionIsLearnedOnTheSecondTimeAndUndoResetsIt() {
        val d = dir()
        PersonalNgrams.reload(d)
        assertFalse(PersonalNgrams.noteKept(d, "teh", "the"))
        assertTrue(PersonalNgrams.noteKept(d, "teh", "the"))
        PersonalNgrams.forgetKept(d, "teh")
        assertFalse(PersonalNgrams.noteKept(d, "teh", "the"))
        // A different fix for the same typo starts again.
        assertFalse(PersonalNgrams.noteKept(d, "teh", "tech"))
    }

    @Test fun countsSurviveARestart() {
        val d = dir()
        PersonalNgrams.reload(d)
        repeat(3) { PersonalNgrams.noteWord(d, "good", "morning") }
        PersonalNgrams.noteKept(d, "recieve", "receive")
        PersonalNgrams.reload(d)
        assertTrue(PersonalNgrams.bonus("good", "morning") > 0)
        assertTrue(PersonalNgrams.noteKept(d, "recieve", "receive"))
    }

    @Test fun numbersAndSymbolsAreNotStored() {
        val d = dir()
        PersonalNgrams.reload(d)
        repeat(4) { PersonalNgrams.noteWord(d, "call", "555-1234") }
        assertEquals(0, PersonalNgrams.bonus("call", "555-1234"))
    }
}
