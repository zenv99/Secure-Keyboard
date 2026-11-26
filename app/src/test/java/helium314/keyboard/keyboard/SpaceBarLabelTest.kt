// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class SpaceBarLabelTest {
    @Test fun defaultLabelIsTheWordSpace() {
        assertEquals("space", SpaceBarLabel.visibleText(null))
        assertEquals("space", SpaceBarLabel.visibleText(""))
    }

    @Test fun aCustomLabelIsKeptAndTheLanguageNameIsNotSubstituted() {
        assertEquals("EN", SpaceBarLabel.visibleText("EN"))
        assertEquals("space", SpaceBarLabel.WORD)
    }
}
