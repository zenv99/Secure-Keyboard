// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ComposeFieldReturnTest {
    private val back = ComposeFieldReturn()

    @Test fun anAppHideThenTheSameFieldReturnsShowsTheKeyboard() {
        back.onWindowHidden(false, 1_000, "com.whatsapp")
        assertTrue(back.onInputStarted(false, false, 5_000, "com.whatsapp"))
    }

    @Test fun aHideTheKeyboardAskedForStaysHidden() {
        back.onImeRequestedHide()
        back.onWindowHidden(true, 1_000, "com.whatsapp")
        assertFalse(back.onInputStarted(false, false, 2_000, "com.whatsapp"))
    }

    @Test fun anotherAppDoesNotGetTheKeyboard() {
        back.onWindowHidden(false, 1_000, "com.whatsapp")
        assertFalse(back.onInputStarted(false, false, 2_000, "com.android.chrome"))
    }

    @Test fun aPasswordFieldIsNotForcedOpen() {
        back.onWindowHidden(false, 1_000, "com.whatsapp")
        assertFalse(back.onInputStarted(false, true, 2_000, "com.whatsapp"))
    }

    @Test fun anAlreadyVisibleKeyboardIsLeftAlone() {
        back.onWindowHidden(false, 1_000, "com.whatsapp")
        assertFalse(back.onInputStarted(true, false, 2_000, "com.whatsapp"))
        assertFalse(back.onInputStarted(false, false, 3_000, "com.whatsapp"))
    }

    @Test fun aLaterDayDoesNotPopTheKeyboard() {
        back.onWindowHidden(false, 1_000, "com.whatsapp")
        assertFalse(back.onInputStarted(false, false, 1_000 + ComposeFieldReturn.RETURN_WINDOW_MS + 1, "com.whatsapp"))
    }
}
