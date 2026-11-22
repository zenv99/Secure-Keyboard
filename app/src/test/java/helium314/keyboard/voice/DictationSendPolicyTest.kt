// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.text.InputType
import android.view.inputmethod.EditorInfo
import helium314.keyboard.latin.utils.InputTypeUtils
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DictationSendPolicyTest {
    @Test fun pressNeverSendsAndOnlyAnEmptyFieldStartsTheMic() {
        assertEquals(300L, DictationSendPolicy.HOLD_TO_DICTATE_MS)
        assertEquals(false, DictationSendPolicy.pressSends())
        assertEquals(true, DictationSendPolicy.startsMicOnPress(sendFace = false))
        assertEquals(false, DictationSendPolicy.startsMicOnPress(sendFace = true))
    }

    @Test fun releaseOnAnEmptyFieldTranscribesAndDoesNotSend() {
        assertEquals(DictationSendPolicy.Release.TRANSCRIBE, DictationSendPolicy.onRelease(false, 30, true, true))
        assertEquals(DictationSendPolicy.Release.TRANSCRIBE, DictationSendPolicy.onRelease(false, 900, true, true))
    }

    @Test fun shortTapOnTheSendFaceSendsOnce() {
        assertEquals(
            DictationSendPolicy.Release.SEND,
            DictationSendPolicy.onRelease(true, DictationSendPolicy.HOLD_TO_DICTATE_MS - 1, true, false),
        )
    }

    @Test fun aHoldOnTheSendFaceDictatesAndNeverSends() {
        assertEquals(
            DictationSendPolicy.Release.TRANSCRIBE,
            DictationSendPolicy.onRelease(true, DictationSendPolicy.HOLD_TO_DICTATE_MS, true, true),
        )
        assertEquals(
            DictationSendPolicy.Release.TRANSCRIBE,
            DictationSendPolicy.onRelease(true, DictationSendPolicy.HOLD_TO_DICTATE_MS, false, false),
        )
    }

    @Test fun aTapThatSlidesOffTheSendFaceDoesNothing() {
        assertEquals(DictationSendPolicy.Release.NONE, DictationSendPolicy.onRelease(true, 80, false, false))
    }

    @Test fun emptyFieldIsTheMic() {
        assertEquals(DictationSendPolicy.FACE_MIC, DictationSendPolicy.face(hasText = false))
        assertEquals("sym_keyboard_voice", DictationSendPolicy.drawableName(hasText = false))
    }

    @Test fun typedTextIsSend() {
        assertSendFace()
    }

    @Test fun textFromDictationIsSend() {
        // Dictation leaves the field non-empty, which is the same signal as typing.
        assertSendFace()
    }

    @Test fun deletingEverythingReturnsToTheMic() {
        assertEquals(DictationSendPolicy.FACE_MIC, DictationSendPolicy.face(hasText = false))
    }

    @Test fun sendIconIsNeverTheReturnArrow() {
        assertNotEquals(DictationSendPolicy.RETURN_DRAWABLE, DictationSendPolicy.drawableName(true))
        assertNotEquals(DictationSendPolicy.RETURN_DRAWABLE, DictationSendPolicy.drawableName(false))
        assertTrue(DictationSendPolicy.SEND_DRAWABLE.contains("send"))
    }

    @Test fun multilineChatWithActionNoneStillSends() {
        val options = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals(EditorInfo.IME_ACTION_SEND, DictationSendPolicy.actionId(options, 0, false))
        assertEquals(DictationSendPolicy.FACE_SEND, DictationSendPolicy.face(true))
    }

    @Test fun declaredSendSurvivesTheNoEnterFlag() {
        val options = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        val info = editor(options, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        assertEquals(EditorInfo.IME_ACTION_SEND, DictationSendPolicy.actionId(info.imeOptions, info.actionId, false))
        // The keyboard's own enter key follows the declared action too, so a chat field
        // does not draw a return arrow just because the app also set the no-enter flag.
        assertEquals(EditorInfo.IME_ACTION_SEND, InputTypeUtils.getImeOptionsActionIdFromEditorInfo(info))
    }

    @Test fun unspecifiedMultilineDoesNotBecomeANewlineFromThisButton() {
        val options = EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals(EditorInfo.IME_ACTION_SEND, DictationSendPolicy.actionId(options, 0, false))
    }

    @Test fun searchFieldKeepsTheAppsAction() {
        val options = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals(EditorInfo.IME_ACTION_SEARCH, DictationSendPolicy.actionId(options, 0, false))
    }

    @Test fun doneBecomesSendAndGoStaysGo() {
        // Android's text field hides the IME on Done. A URL bar keeps Go. Search stays search.
        assertEquals(EditorInfo.IME_ACTION_SEND, DictationSendPolicy.actionId(EditorInfo.IME_ACTION_DONE, 0, false))
        assertEquals(EditorInfo.IME_ACTION_GO, DictationSendPolicy.actionId(EditorInfo.IME_ACTION_GO, 0, false))
        assertEquals(EditorInfo.IME_ACTION_SEARCH, DictationSendPolicy.actionId(EditorInfo.IME_ACTION_SEARCH, 0, true))
    }

    @Test fun declaredSendTriesEnterWhenTheTextStaysAndDropsANewline() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val options = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals("declared-send", DictationSendPolicy.routeName(options, input, 0, false))
        val send = DictationSendPolicy.sendPlan(options, input, 0, false)
        assertEquals(EditorInfo.IME_ACTION_SEND, send.first().actionId)
        assertTrue(send.any { it.isEnter })
        assertTrue(send.none { it.isNewline })
        var text = "pay"
        val events = mutableListOf<String>()
        DictationSendPolicy.executeSendPlan(
            send,
            input,
            EditorInfo.IME_ACTION_SEND,
            snapshot = { "$text\u0001" },
            performAction = { id -> events.add("action:$id"); true },
            sendKey = { code, _ ->
                events.add("key:$code")
                if (code == android.view.KeyEvent.KEYCODE_ENTER) text += "\n"
                true
            },
            commitNewline = { text += "\n"; true },
            undoNewline = { if (text.endsWith("\n")) text = text.dropLast(1) },
        )
        assertEquals("pay", text)
        assertTrue(events.contains("key:${android.view.KeyEvent.KEYCODE_ENTER}"))
    }

    @Test fun xComposeAndReplyShareTheMultilineDefaultRoute() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val options = EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        assertEquals("no-action-multiline", DictationSendPolicy.routeName(options, input, 0, false))
        val plan = DictationSendPolicy.sendPlan(options, input, 0, false)
        assertTrue(plan.first().isEnter)
        assertTrue(plan.none { it.isEditorAction })
        assertTrue(plan.any { it.isEnter })
        assertTrue(plan.none { it.isNewline })
        var text = "hello"
        val events = mutableListOf<String>()
        DictationSendPolicy.executeSendPlan(
            plan,
            input,
            EditorInfo.IME_ACTION_UNSPECIFIED,
            snapshot = { text + "\u0001" },
            performAction = { id -> events.add("action:$id"); false },
            sendKey = { code, _ ->
                events.add("key:$code")
                if (code == android.view.KeyEvent.KEYCODE_ENTER) text += "\n"
                true
            },
            commitNewline = { events.add("newline"); text += "\n"; true },
            undoNewline = { if (text.endsWith("\n")) text = text.dropLast(1) },
        )
        assertEquals("hello", text)
        assertTrue(events.contains("key:${android.view.KeyEvent.KEYCODE_ENTER}"))
        assertTrue(events.none { it == "newline" })
    }

    @Test fun xComposeRestoresTheOriginalTextWhenEnterInsertsSeveralNewlines() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val options = EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        val plan = DictationSendPolicy.sendPlan(options, input, 0, false)
        var text = "hello"
        val keys = mutableListOf<Int>()
        DictationSendPolicy.executeSendPlan(
            plan,
            input,
            EditorInfo.IME_ACTION_UNSPECIFIED,
            snapshot = { "$text\u0001" },
            performAction = { false },
            sendKey = { code, _ ->
                keys.add(code)
                // X compose inserts more than one newline, and a one-character delete does not undo it.
                if (code == android.view.KeyEvent.KEYCODE_ENTER) text += "\n\n\n"
                true
            },
            commitNewline = { text += "\n"; true },
            undoNewline = { if (text.endsWith("\n")) text = text.dropLast(1) },
            restore = { snapshot -> text = snapshot.substringBefore('\u0001') },
        )
        assertEquals("hello", text)
        assertTrue(keys.isNotEmpty())
    }

    @Test fun xDirectMessageStillSends() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val options = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        val plan = DictationSendPolicy.sendPlan(options, input, 0, false)
        var text = "hey"
        DictationSendPolicy.executeSendPlan(
            plan,
            input,
            EditorInfo.IME_ACTION_SEND,
            snapshot = { "$text\u0001" },
            performAction = { id ->
                if (id == EditorInfo.IME_ACTION_SEND) text = ""
                true
            },
            sendKey = { _, _ -> true },
            commitNewline = { true },
        )
        assertEquals("", text)
    }

    @Test fun doneMultilineIsSendAndDoesNotPressEnter() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val options = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals("done-as-send", DictationSendPolicy.routeName(options, input, 0, false))
        val plan = DictationSendPolicy.sendPlan(options, input, 0, false)
        assertEquals(EditorInfo.IME_ACTION_SEND, plan.first().actionId)
        assertTrue(plan.none { it.actionId == EditorInfo.IME_ACTION_DONE })
        assertTrue(plan.none { it.isNewline })
    }

    @Test fun shopeeStyleFieldIsSendAndDoesNotCommitANewlineFirst() {
        for (action in listOf(EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_UNSPECIFIED)) {
            val options = action or EditorInfo.IME_FLAG_NO_ENTER_ACTION
            val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            assertEquals(DictationSendPolicy.FACE_SEND, DictationSendPolicy.face(true))
            assertEquals(DictationSendPolicy.SEND_DRAWABLE, DictationSendPolicy.drawableName(true))
            assertNotEquals(DictationSendPolicy.RETURN_DRAWABLE, DictationSendPolicy.drawableName(true))
            val plan = DictationSendPolicy.sendPlan(options, input, 0, false)
            assertTrue(plan.first().isEnter)
            assertTrue(plan.none { it.isEditorAction })
            assertFalse(plan.first().isNewline)
            val enter = plan.indexOfFirst { it.isEnter }
            val newline = plan.indexOfFirst { it.isNewline }
            assertTrue(enter >= 0, "enter key missing for $action")
            assertTrue(newline == -1 || newline > enter, "newline committed before enter for $action")
            val events = mutableListOf<String>()
            var text = "hi"
            DictationSendPolicy.executeSendPlan(
                plan,
                input,
                action,
                snapshot = { text },
                performAction = { id -> events.add("action:$id"); true },
                sendKey = { code, _ ->
                    events.add("key:$code")
                    if (code == android.view.KeyEvent.KEYCODE_ENTER) text += "\n"
                    true
                },
                commitNewline = { events.add("newline"); text += "\n"; true },
            )
            val sentEnter = events.indexOf("key:${android.view.KeyEvent.KEYCODE_ENTER}")
            val sentNewline = events.indexOf("newline")
            assertTrue(sentEnter >= 0)
            assertTrue(sentNewline == -1 || sentNewline > sentEnter)
        }
    }

    @Test fun unspecifiedSingleLineIsStillSend() {
        val plan = DictationSendPolicy.sendPlan(EditorInfo.IME_ACTION_UNSPECIFIED, InputType.TYPE_CLASS_TEXT, 0, false)
        assertEquals(DictationSendPolicy.FACE_SEND, DictationSendPolicy.face(true))
        assertTrue(plan.first().isEnter)
        assertTrue(plan.none { it.isEditorAction })
        assertFalse(plan.any { it.isNewline })
    }

    @Test fun reactNativeComposeWithNoClassStillSendsThenEnter() {
        val plan = DictationSendPolicy.sendPlan(
            EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI,
            0,
            0,
            false,
        )
        assertTrue(plan.first().isEnter)
        assertTrue(plan.any { it.isNumpadEnter })
        assertTrue(plan.none { it.isNewline })
    }

    @Test fun urlAndSearchKeepTheirOwnAction() {
        val url = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val go = DictationSendPolicy.sendPlan(EditorInfo.IME_ACTION_GO, url, 0, false)
        assertEquals(EditorInfo.IME_ACTION_GO, go.first().actionId)
        assertTrue(DictationSendPolicy.trustsTrueReturn(EditorInfo.IME_ACTION_GO, url))
        assertTrue(go.any { it.isEnter })
        val search = DictationSendPolicy.sendPlan(EditorInfo.IME_ACTION_SEARCH, InputType.TYPE_CLASS_TEXT, 0, false)
        assertEquals(EditorInfo.IME_ACTION_SEARCH, search.first().actionId)
        assertTrue(DictationSendPolicy.trustsTrueReturn(EditorInfo.IME_ACTION_SEARCH, InputType.TYPE_CLASS_TEXT))
    }

    @Test fun whatsAppStyleFieldSendsAndDoesNotReturnEnter() {
        val options = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        assertTrue(DictationSendPolicy.shouldPerformAction(input, options))
        val action = DictationSendPolicy.actionId(options, 0, false)
        assertEquals(EditorInfo.IME_ACTION_SEND, action)
        assertNotEquals(66, action) // KEYCODE_ENTER is not an editor action this button performs
    }

    @Test fun passwordAndBareUrlDoNotAutoSend() {
        val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        assertEquals(false, DictationSendPolicy.shouldPerformAction(password, EditorInfo.IME_ACTION_DONE))
        val url = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        assertEquals(false, DictationSendPolicy.shouldPerformAction(url, EditorInfo.IME_ACTION_GO))
    }

    @Test fun searchPerformsSearch() {
        val input = InputType.TYPE_CLASS_TEXT
        val options = EditorInfo.IME_ACTION_SEARCH
        assertTrue(DictationSendPolicy.shouldPerformAction(input, options))
        assertEquals(EditorInfo.IME_ACTION_SEARCH, DictationSendPolicy.actionId(options, 0, false))
    }

    @Test fun oneRouteTableCoversTheKnownApps() {
        val chat = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val noEnter = EditorInfo.IME_FLAG_NO_ENTER_ACTION
        val rows = listOf(
            // Declared Send. WhatsApp, Telegram, Signal and the AOSP Messages app all set this.
            // X Chat does too when the composer asks for ImeAction.Send.
            Row("WhatsApp", EditorInfo.IME_ACTION_SEND or noEnter or EditorInfo.IME_FLAG_NO_EXTRACT_UI, chat, "declared-send", EditorInfo.IME_ACTION_SEND),
            Row("Telegram", EditorInfo.IME_ACTION_SEND or noEnter or EditorInfo.IME_FLAG_NO_EXTRACT_UI, chat, "declared-send", EditorInfo.IME_ACTION_SEND),
            Row("Signal", EditorInfo.IME_ACTION_SEND or noEnter, chat, "declared-send", EditorInfo.IME_ACTION_SEND),
            Row("SMS", EditorInfo.IME_ACTION_SEND, chat, "declared-send", EditorInfo.IME_ACTION_SEND),
            Row("X DM", EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI, chat, "declared-send", EditorInfo.IME_ACTION_SEND),
            // No declared action. Shopee consumes Enter. X compose and reply, and a web textarea, turn Enter into a newline.
            Row("Shopee", EditorInfo.IME_ACTION_NONE or noEnter, chat, "no-action-multiline", -android.view.KeyEvent.KEYCODE_ENTER),
            Row("X compose", EditorInfo.IME_ACTION_UNSPECIFIED or noEnter or EditorInfo.IME_FLAG_NO_EXTRACT_UI, chat, "no-action-multiline", -android.view.KeyEvent.KEYCODE_ENTER),
            Row("X reply", EditorInfo.IME_ACTION_UNSPECIFIED or noEnter or EditorInfo.IME_FLAG_NO_EXTRACT_UI, chat, "no-action-multiline", -android.view.KeyEvent.KEYCODE_ENTER),
            Row("Grab", EditorInfo.IME_ACTION_NONE or noEnter, chat, "no-action-multiline", -android.view.KeyEvent.KEYCODE_ENTER),
            Row("web textarea", EditorInfo.IME_ACTION_NONE or noEnter, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, "no-action-multiline", -android.view.KeyEvent.KEYCODE_ENTER),
            Row("Gmail body", EditorInfo.IME_ACTION_NONE or noEnter, chat, "no-action-multiline", -android.view.KeyEvent.KEYCODE_ENTER),
            Row("K-9 body", EditorInfo.IME_ACTION_DONE or noEnter, chat, "done-as-send", EditorInfo.IME_ACTION_SEND),
            Row("Chrome address", EditorInfo.IME_ACTION_GO, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "go", EditorInfo.IME_ACTION_GO),
            Row("Firefox address", EditorInfo.IME_ACTION_GO, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "go", EditorInfo.IME_ACTION_GO),
            Row("Chrome search", EditorInfo.IME_ACTION_SEARCH or noEnter, InputType.TYPE_CLASS_TEXT, "search", EditorInfo.IME_ACTION_SEARCH),
            Row("email address", EditorInfo.IME_ACTION_NEXT, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, "email", EditorInfo.IME_ACTION_NEXT),
            Row("password", EditorInfo.IME_ACTION_GO, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, "password", EditorInfo.IME_ACTION_GO),
        )
        for (row in rows) {
            assertEquals(row.route, DictationSendPolicy.routeName(row.options, row.input, 0, false), row.name)
            val plan = DictationSendPolicy.sendPlan(row.options, row.input, 0, false)
            assertEquals(row.first, plan.first().actionId, row.name)
            assertTrue(plan.none { it.isNewline }, row.name)
            assertEquals(DictationSendPolicy.FACE_SEND, DictationSendPolicy.face(true))
        }
    }

    @Test fun grabStyleEnterThatOnlyAddsANewlineIsRestored() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val options = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        val plan = DictationSendPolicy.sendPlan(options, input, 0, false)
        assertTrue(plan.none { it.isEditorAction })
        assertTrue(plan.none { it.isNewline })
        var text = "Your driver is arriving"
        var actions = 0
        DictationSendPolicy.executeSendPlan(
            plan,
            input,
            EditorInfo.IME_ACTION_NONE,
            snapshot = { "$text\u0001" },
            performAction = {
                actions++
                text += "\n"
                true
            },
            sendKey = { code, _ ->
                if (code == android.view.KeyEvent.KEYCODE_ENTER) text += "\n"
                true
            },
            commitNewline = { text += "\n"; true },
            restore = { snapshot -> text = snapshot.substringBefore('\u0001') },
        )
        assertEquals(0, actions)
        assertEquals("Your driver is arriving", text)
        assertFalse(text.contains("\n"))
    }

    @Test fun anEditorActionThatOnlyInsertsANewlineIsRestored() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val options = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        val plan = DictationSendPolicy.sendPlan(options, input, 0, false)
        var text = "pay"
        DictationSendPolicy.executeSendPlan(
            plan,
            input,
            EditorInfo.IME_ACTION_SEND,
            snapshot = { "$text\u0001" },
            performAction = {
                text += "\n"
                true
            },
            sendKey = { code, _ ->
                if (code == android.view.KeyEvent.KEYCODE_ENTER) text += "\n"
                true
            },
            commitNewline = { text += "\n"; true },
            restore = { snapshot -> text = snapshot.substringBefore('\u0001') },
        )
        assertEquals("pay", text)
    }

    @Test fun enterThatTheAppConsumesClearsTheMessage() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val plan = DictationSendPolicy.sendPlan(EditorInfo.IME_ACTION_NONE, input, 0, false)
        var text = "ping"
        DictationSendPolicy.executeSendPlan(
            plan,
            input,
            EditorInfo.IME_ACTION_NONE,
            snapshot = { "$text\u0001" },
            performAction = { false },
            sendKey = { code, meta ->
                if (code == android.view.KeyEvent.KEYCODE_ENTER && meta == 0) text = ""
                true
            },
            commitNewline = { text += "\n"; true },
            restore = { snapshot -> text = snapshot.substringBefore('\u0001') },
        )
        assertEquals("", text)
    }

    @Test fun ctrlEnterSendsAfterPlainEnterWasOnlyANewline() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val plan = DictationSendPolicy.sendPlan(EditorInfo.IME_ACTION_NONE, input, 0, false)
        assertTrue(plan.any { it.isCtrlEnter })
        var text = "hi"
        var ctrl = false
        DictationSendPolicy.executeSendPlan(
            plan,
            input,
            EditorInfo.IME_ACTION_NONE,
            snapshot = { "$text\u0001" },
            performAction = { false },
            sendKey = { code, meta ->
                if (code == android.view.KeyEvent.KEYCODE_ENTER && meta == 0) text += "\n"
                if (code == android.view.KeyEvent.KEYCODE_ENTER && meta != 0) {
                    ctrl = true
                    text = ""
                }
                true
            },
            commitNewline = { text += "\n"; true },
            undoNewline = { if (text.endsWith("\n")) text = text.dropLast(1) },
        )
        assertTrue(ctrl)
        assertEquals("", text)
    }

    private data class Row(val name: String, val options: Int, val input: Int, val route: String, val first: Int)

    @Test fun aPlainNoteFieldStillUsesNewlineOnTheEnterKey() {
        val info = editor(EditorInfo.IME_ACTION_NONE, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        assertEquals(EditorInfo.IME_ACTION_NONE, InputTypeUtils.getImeOptionsActionIdFromEditorInfo(info))
    }

    private fun assertSendFace() {
        assertEquals(DictationSendPolicy.FACE_SEND, DictationSendPolicy.face(hasText = true))
        assertEquals(DictationSendPolicy.SEND_DRAWABLE, DictationSendPolicy.drawableName(hasText = true))
    }

    private fun editor(imeOptions: Int, inputType: Int) = EditorInfo().apply {
        this.imeOptions = imeOptions
        this.inputType = inputType
    }
}
