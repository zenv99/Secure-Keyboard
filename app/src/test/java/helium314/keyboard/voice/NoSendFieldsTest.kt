// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.text.InputType
import android.view.inputmethod.EditorInfo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoSendFieldsTest {
    private val body = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    private val noAction = EditorInfo.IME_ACTION_NONE

    @Test fun aMailBodyKeepsTheMic() {
        for (pkg in listOf("com.zoho.mail", "com.google.android.gm", "com.microsoft.office.outlook"))
            assertTrue(NoSendFields.blocked(null, pkg, "no-action-multiline", noAction, body), pkg)
        // A web-view body that does not say it is multiline.
        assertTrue(NoSendFields.blocked(null, "com.zoho.mail", "no-action", noAction, InputType.TYPE_CLASS_TEXT))
        assertFalse(NoSendFields.blocked(null, "com.example.chat", "no-action", noAction, InputType.TYPE_CLASS_TEXT))
    }

    @Test fun chatsThatSendOnEnterKeepSend() {
        assertFalse(NoSendFields.blocked(null, "com.grabtaxi.passenger", "no-action-multiline", noAction, body))
        assertFalse(NoSendFields.blocked(null, "com.whatsapp", "declared-send", EditorInfo.IME_ACTION_SEND, body))
        assertFalse(NoSendFields.blocked(null, "com.zoho.mail", "declared-send", EditorInfo.IME_ACTION_SEND, body))
    }

    @Test fun xBoxesShowSendOnceTheyHoldText() {
        // Zen (test 1.0.26): the key stayed the mic in X. Compose, reply and DMs are all Send now.
        assertFalse(NoSendFields.blocked(null, "com.twitter.android", "no-action-multiline", EditorInfo.IME_ACTION_UNSPECIFIED, body))
        assertFalse(NoSendFields.blocked(null, "com.twitter.android", "no-action-multiline", noAction, body))
        assertFalse(NoSendFields.blocked(null, "com.twitter.android", "no-action", noAction, InputType.TYPE_CLASS_TEXT))
        assertFalse(NoSendFields.blocked(null, "com.twitter.android", "declared-send", EditorInfo.IME_ACTION_SEND, body))
        // The mail apps keep the mic.
        assertTrue(NoSendFields.blocked(null, "com.google.android.gm", "no-action-multiline", noAction, body))
    }
}
