// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.text.InputType
import android.view.inputmethod.EditorInfo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoSendFieldsTest {
    private val chat = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    private val noAction = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION

    @Test fun shopeeXAndGmailBoxesWithNoActionStayTheMic() {
        for (pkg in listOf("com.shopee.ph", "com.shopee.id", "com.twitter.android", "com.google.android.gm")) {
            assertTrue(NoSendFields.blocked(null, pkg, "no-action-multiline", noAction, chat), pkg)
        }
    }

    @Test fun declaredSendIsNeverBlockedEvenInAKnownApp() {
        // X DMs declare Send and do post.
        assertFalse(NoSendFields.blocked(null, "com.twitter.android", "declared-send",
            EditorInfo.IME_ACTION_SEND, chat))
        assertFalse(NoSendFields.blocked(null, "com.whatsapp", "declared-send",
            EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chat))
    }

    @Test fun unknownAppsStillGetSendUntilATapIsIgnored() {
        assertFalse(NoSendFields.blocked(null, "com.grabtaxi.passenger", "no-action-multiline", noAction, chat))
        assertFalse(NoSendFields.blocked(null, null, "no-action-multiline", noAction, chat))
    }

    @Test fun lookalikePackagesAreNotKnown() {
        assertFalse(NoSendFields.isKnown("com.twitter.androidx"))
        assertFalse(NoSendFields.isKnown("com.google.android.gms"))
        assertTrue(NoSendFields.isKnown("com.google.android.gm"))
    }
}
