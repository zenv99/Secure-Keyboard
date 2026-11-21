// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import helium314.keyboard.latin.utils.InputTypeUtils

/**
 * The big button is a dictation key on an empty field and a send key once the field has text,
 * whether that text was typed or dictated. It never shows the return glyph and it never inserts
 * a newline. Chat fields often set [EditorInfo.IME_FLAG_NO_ENTER_ACTION] and
 * [android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE] together with [EditorInfo.IME_ACTION_SEND];
 * those flags must not turn this button into a return key.
 */
object DictationSendPolicy {
    const val FACE_MIC = "mic"
    const val FACE_SEND = "send"

    /** Paper-plane icon. Not the hooked return arrow. */
    const val SEND_DRAWABLE = "sym_keyboard_send_lxx"
    const val RETURN_DRAWABLE = "sym_keyboard_return_lxx"

    fun face(hasText: Boolean): String = if (hasText) FACE_SEND else FACE_MIC

    fun drawableName(hasText: Boolean): String = if (hasText) SEND_DRAWABLE else "sym_keyboard_voice"

    /**
     * Editor action the big button and dictation perform.
     * Android's text field hides the keyboard on [EditorInfo.IME_ACTION_DONE], and moves focus
     * on next/previous. Chat fields, including ones that declare Done or Go, get Send so the
     * keyboard stays up. Search stays search. The result is never a newline.
     */
    fun actionId(imeOptions: Int, editorActionId: Int, hasActionLabel: Boolean): Int {
        val plan = sendPlan(imeOptions, InputType.TYPE_CLASS_TEXT, editorActionId, hasActionLabel)
        return plan.firstOrNull { it.actionId >= 0 }?.actionId ?: EditorInfo.IME_ACTION_SEND
    }

    /**
     * Which row of the routing table this field is. The row is the editor info, not the app.
     * X 12.45.1 builds its fields with Compose [KeyboardOptions]; the per-screen constant is
     * inlined, so compose and reply are the multiline Default shape and a DM is the Send shape.
     */
    fun routeName(imeOptions: Int, inputType: Int, editorActionId: Int, hasActionLabel: Boolean): String {
        val declared = imeOptions and EditorInfo.IME_MASK_ACTION
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val clazz = inputType and InputType.TYPE_MASK_CLASS
        val multiline = inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        if (InputTypeUtils.isAnyPasswordInputType(inputType)) return "password"
        if (hasActionLabel && editorActionId != 0) return "custom-label"
        if (clazz == InputType.TYPE_CLASS_TEXT || clazz == 0) {
            if (variation == InputType.TYPE_TEXT_VARIATION_URI || declared == EditorInfo.IME_ACTION_GO) return "go"
            if (declared == EditorInfo.IME_ACTION_SEARCH) return "search"
            if (clazz == InputType.TYPE_CLASS_TEXT && (
                    variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                        || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                    )
            ) return "email"
        }
        if (declared == EditorInfo.IME_ACTION_SEND) return "declared-send"
        if (declared == EditorInfo.IME_ACTION_DONE) return "done-as-send"
        if (!hasActionLabel && (
                declared == EditorInfo.IME_ACTION_NONE || declared == EditorInfo.IME_ACTION_UNSPECIFIED
            )
        ) return if (multiline) "no-action-multiline" else "no-action"
        return "other"
    }

    /**
     * What a short tap tries, in order.
     *
     * AOSP LatinIME [helium314.keyboard.latin.inputlogic.InputLogic] (Apache-2.0, kept by
     * HeliBoard) performs a declared action and does not also inject an enter character.
     * [EditorInfo.IME_FLAG_NO_ENTER_ACTION] on a multiline field means that enter character is
     * a newline (TextView, and React Native when submitBehavior is not submit). HeliBoard
     * issue 1989: the flag does not cancel an action the app declared.
     * FlorisBoard issue 3262: committing "\n" never delivers a key event, so a field with no
     * action (Shopee) gets the enter key instead, and a newline-only result is not a send.
     */
    fun sendPlan(imeOptions: Int, inputType: Int, editorActionId: Int, hasActionLabel: Boolean): List<SendStep> {
        val declared = imeOptions and EditorInfo.IME_MASK_ACTION
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val clazz = inputType and InputType.TYPE_MASK_CLASS
        val multiline = inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        if (InputTypeUtils.isAnyPasswordInputType(inputType)) {
            if (declared == EditorInfo.IME_ACTION_NONE || declared == EditorInfo.IME_ACTION_UNSPECIFIED)
                return emptyList()
            return listOf(SendStep.action(declared))
        }
        val steps = ArrayList<SendStep>(6)
        if (hasActionLabel && editorActionId != 0) steps.add(SendStep.action(editorActionId))
        // A class of 0 is what some React Native fields report. Treat them as chat, not as a URL bar.
        if (clazz == InputType.TYPE_CLASS_TEXT || clazz == 0) {
            if (variation == InputType.TYPE_TEXT_VARIATION_URI || declared == EditorInfo.IME_ACTION_GO) {
                val action = if (declared == EditorInfo.IME_ACTION_SEARCH) EditorInfo.IME_ACTION_SEARCH
                else EditorInfo.IME_ACTION_GO
                addAction(steps, action)
                addKeyFallbacks(steps, newline = false)
                return steps
            }
            if (declared == EditorInfo.IME_ACTION_SEARCH) {
                addAction(steps, EditorInfo.IME_ACTION_SEARCH)
                addKeyFallbacks(steps, newline = false)
                return steps
            }
            if (clazz == InputType.TYPE_CLASS_TEXT && (
                    variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                        || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                    )
            ) {
                val action = if (declared == EditorInfo.IME_ACTION_NONE || declared == EditorInfo.IME_ACTION_UNSPECIFIED)
                    EditorInfo.IME_ACTION_NEXT else declared
                addAction(steps, if (action == EditorInfo.IME_ACTION_DONE) EditorInfo.IME_ACTION_NEXT else action)
                addKeyFallbacks(steps, newline = false)
                return steps
            }
        }
        // The app asked for Send. AOSP performs that action and stops. Enter is not sent:
        // on a multiline field it is a newline (X compose, reply, and DM when the key is Send).
        if (declared == EditorInfo.IME_ACTION_SEND) {
            addAction(steps, EditorInfo.IME_ACTION_SEND)
            return steps
        }
        // Done hides the IME. The button is Send, so Done is not performed and enter is not
        // sent. A multiline Done field is the React Native default return key.
        if (declared == EditorInfo.IME_ACTION_DONE) {
            addAction(steps, EditorInfo.IME_ACTION_SEND)
            return steps
        }
        // No declared action. TextView sets IME_FLAG_NO_ENTER_ACTION on every multiline field.
        // Shopee is this shape and sends on the enter key. Compose Default (X compose and
        // reply) is the same shape and turns that key into a newline; a newline-only change
        // is rejected in [executeSendPlan]. A committed "\n" is never first (FlorisBoard 3262).
        if (!hasActionLabel && (
                declared == EditorInfo.IME_ACTION_NONE || declared == EditorInfo.IME_ACTION_UNSPECIFIED
            )
        ) {
            addAction(steps, EditorInfo.IME_ACTION_SEND)
            addAction(steps, EditorInfo.IME_ACTION_GO)
            addAction(steps, EditorInfo.IME_ACTION_SEARCH)
            addKeyFallbacks(steps, newline = false)
            return steps
        }
        addAction(steps, declared)
        if (!multiline) addKeyFallbacks(steps, newline = false)
        return steps
    }

    /**
     * A true return is enough for Next, for a single-line Go or Search (the query stays),
     * and for Send when the field itself declared Send (AOSP stops there). A Send this
     * keyboard invented for a field with no action is not trusted: Flutter returns true
     * and drops it, and Shopee is sent by the enter key instead.
     */
    fun trustsTrueReturn(actionId: Int, inputType: Int): Boolean {
        if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_PREVIOUS) return true
        if (actionId == EditorInfo.IME_ACTION_SEND) return true
        if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH) {
            return inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE == 0
        }
        return false
    }

    /** The enter key inserted a newline and nothing else. That is not a send. */
    fun onlyAddedNewline(before: String?, after: String?): Boolean {
        if (before == null || after == null) return false
        val left = before.split('\u0001', limit = 2)
        val right = after.split('\u0001', limit = 2)
        if (left.size != 2 || right.size != 2) return false
        return right[0] == left[0] + "\n" && right[1] == left[1]
    }

    /**
     * Runs [plan] until a step is accepted. [snapshot] is the field text, or null when the
     * connection will not say. A null snapshot never counts as a change, so the chain continues.
     */
    fun executeSendPlan(
        plan: List<SendStep>,
        inputType: Int,
        declaredAction: Int,
        snapshot: () -> String?,
        performAction: (Int) -> Boolean,
        sendKey: (Int) -> Boolean,
        commitNewline: () -> Boolean,
        undoNewline: () -> Unit = {},
    ) {
        val declared = declaredAction and EditorInfo.IME_MASK_ACTION
        for (step in plan) {
            val before = snapshot()
            when {
                step.isEditorAction -> {
                    if (!performAction(step.actionId)) continue
                    // Go and Search count only when the field declared them. A fallback Go
                    // that returns true and leaves the text must not skip the enter key.
                    if (trustsTrueReturn(step.actionId, inputType) &&
                        (step.actionId == EditorInfo.IME_ACTION_NEXT
                            || step.actionId == EditorInfo.IME_ACTION_PREVIOUS
                            || step.actionId == declared)
                    ) return
                    if (changed(before, snapshot())) return
                }
                step.isEnter -> {
                    sendKey(KeyEvent.KEYCODE_ENTER)
                    val after = snapshot()
                    // Multiline Default (X compose and reply) turns the enter key into a
                    // newline. Put the text back. Shopee consumes the same key as send, so
                    // the text is cleared or posted and this is not a newline-only change.
                    if (onlyAddedNewline(before, after)) {
                        undoNewline()
                        return
                    }
                    if (changed(before, after)) return
                }
                step.isDpadCenter -> {
                    sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
                    if (changed(before, snapshot())) return
                }
                step.isNumpadEnter -> {
                    sendKey(KeyEvent.KEYCODE_NUMPAD_ENTER)
                    if (changed(before, snapshot())) return
                }
                step.isNewline -> {
                    if (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) {
                        commitNewline()
                        if (changed(before, snapshot())) return
                    }
                }
            }
        }
    }

    private fun changed(before: String?, after: String?): Boolean = before != null && after != null && before != after

    private fun addAction(steps: MutableList<SendStep>, actionId: Int) {
        if (steps.any { it.isEditorAction && it.actionId == actionId }) return
        steps.add(SendStep.action(actionId))
    }

    private fun addKeyFallbacks(steps: MutableList<SendStep>, newline: Boolean) {
        steps.add(SendStep.enter())
        steps.add(SendStep.dpadCenter())
        steps.add(SendStep.numpadEnter())
        if (newline) steps.add(SendStep.newline())
    }

    class SendStep private constructor(val actionId: Int) {
        val isEditorAction: Boolean get() = actionId >= 0
        val isEnter: Boolean get() = actionId == -KeyEvent.KEYCODE_ENTER
        val isDpadCenter: Boolean get() = actionId == -KeyEvent.KEYCODE_DPAD_CENTER
        val isNumpadEnter: Boolean get() = actionId == -KeyEvent.KEYCODE_NUMPAD_ENTER
        val isNewline: Boolean get() = actionId == NEWLINE
        companion object {
            private const val NEWLINE = -2
            fun action(id: Int) = SendStep(id)
            fun enter() = SendStep(-KeyEvent.KEYCODE_ENTER)
            fun dpadCenter() = SendStep(-KeyEvent.KEYCODE_DPAD_CENTER)
            fun numpadEnter() = SendStep(-KeyEvent.KEYCODE_NUMPAD_ENTER)
            fun newline() = SendStep(NEWLINE)
        }
    }

    /**
     * A short tap on the send face performs this action. A hold never does: the finger
     * has to come up inside this window, without the mic having started.
     * Dictation itself does not perform an action. That is what was sending the WhatsApp
     * message and closing the keyboard the moment the button was used.
     */
    const val HOLD_TO_DICTATE_MS = 400L

    enum class Release { TRANSCRIBE, SEND, NONE }

    /** Press-down never sends. An empty field starts the mic immediately. A send face waits. */
    fun pressSends(): Boolean = false

    fun startsMicOnPress(sendFace: Boolean): Boolean = !sendFace

    /**
     * What a finger-up means. A hold, or a mic that is already live, transcribes and does not send.
     * Only a short tap on the send face, still on the key, sends.
     */
    fun onRelease(sendFace: Boolean, heldMs: Long, fingerOnKey: Boolean, micLive: Boolean): Release {
        if (micLive || !sendFace || heldMs >= HOLD_TO_DICTATE_MS) return Release.TRANSCRIBE
        if (fingerOnKey) return Release.SEND
        return Release.NONE
    }

    /**
     * A short tap may perform the editor action. Password fields and a bare URL field do not.
     * A search field performs search. The action is never a newline, and dictation never calls this.
     */
    fun shouldPerformAction(inputType: Int, imeOptions: Int): Boolean {
        if (InputTypeUtils.isAnyPasswordInputType(inputType)) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val action = imeOptions and EditorInfo.IME_MASK_ACTION
        val noSuggestions = inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        val autoCorrect = inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT != 0
        if (variation == InputType.TYPE_TEXT_VARIATION_URI
            && action != EditorInfo.IME_ACTION_SEARCH
            && !noSuggestions
            && !autoCorrect
        ) {
            return false
        }
        return true
    }
}
