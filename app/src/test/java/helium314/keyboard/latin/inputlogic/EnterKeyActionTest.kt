// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.inputlogic

import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class EnterKeyActionTest {
    @Test fun multilineWithNoActionInsertsANewline() {
        val options = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals(EnterKeyAction.NEWLINE, EnterKeyAction.actionId(options, 0, false))
    }

    @Test fun unspecifiedMultilineInsertsANewline() {
        val options = EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals(EnterKeyAction.NEWLINE, EnterKeyAction.actionId(options, 0, false))
    }

    @Test fun declaredSendFiresSendEvenWithTheNoEnterFlag() {
        val options = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals(
            EditorInfo.IME_ACTION_SEND,
            EnterKeyAction.actionId(options, 0, false),
        )
    }

    @Test fun doneFiresDone() {
        assertEquals(
            EditorInfo.IME_ACTION_DONE,
            EnterKeyAction.actionId(EditorInfo.IME_ACTION_DONE, 0, false),
        )
    }

}
