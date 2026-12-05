// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenPunctuationTest {
    private fun p(s: String) = SpokenPunctuation.apply(s)

    @Test fun marksAtTheEnd() {
        assertEquals("I'm coming home.", p("I'm coming home period"))
        assertEquals("I'm coming home.", p("I'm coming home. Period."))
        assertEquals("Are you coming?", p("Are you coming question mark"))
        assertEquals("Are you coming?", p("Are you coming, question mark?"))
        assertEquals("That is great!", p("That is great exclamation point"))
    }

    @Test fun marksBetweenSentences() {
        assertEquals("I'm home. See you soon.", p("I'm home period. See you soon period."))
        assertEquals("I'm home. See you soon", p("I'm home period. See you soon"))
        assertEquals("Hi, how are you?", p("Hi comma how are you question mark"))
        assertEquals("Hello\nHow are you", p("Hello new line. How are you"))
        assertEquals("Hello\n\nThanks", p("Hello. New paragraph. Thanks"))
    }

    @Test fun wordsInsideASentenceStayWords() {
        assertEquals("The period of time was long.", p("The period of time was long."))
        assertEquals("They have a new line of shoes.", p("They have a new line of shoes."))
        assertEquals("Hello there.", p("Hello there."))
    }

    @Test fun aHoldThatIsOnlyTheCommand() {
        assertEquals(".", p("Period."))
        assertEquals("?", p("question mark"))
    }
}
