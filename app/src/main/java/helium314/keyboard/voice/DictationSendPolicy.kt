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
     * One row of the routing table. The row is the editor info, not the package name.
     * WhatsApp, Telegram, Signal and SMS declare Send. Shopee declares nothing and consumes
     * the enter key. X compose and reply are Compose's multiline Default (unspecified, and the
     * no-enter flag), so Enter is a newline. A DM that declares Send uses the Send row.
     * Chrome and Firefox address bars are Go or Search. A mail body (Gmail, K-9) declares no
     * send action; the Send control is outside the field.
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
     * FlorisBoard issue 3262: committing "\n" never delivers a key event. A field with no
     * action (Grab, Shopee, X compose) gets KEYCODE_ENTER via sendKeyEvent. If that key only
     * inserts newlines, [executeSendPlan] restores the original text. A consumed key that
     * clears the text is a send.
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
        // The app asked for Send. Perform it (AOSP). If the text does not change, Flutter
        // returned true and ignored it, so the enter key is still tried. A newline-only
        // result of that key is removed: that is the X multiline field.
        if (declared == EditorInfo.IME_ACTION_SEND || declared == EditorInfo.IME_ACTION_DONE) {
            addAction(steps, EditorInfo.IME_ACTION_SEND)
            addKeyFallbacks(steps, newline = false)
            return steps
        }
        // No declared action. Grab's driver chat and X compose are this shape: multiline,
        // IME_ACTION_NONE or UNSPECIFIED, and IME_FLAG_NO_ENTER_ACTION. The app's own Send
        // button is not an IME action. performEditorAction(SEND) on that field falls through
        // to Enter (BaseInputConnection sends KEYCODE_ENTER and returns true), which is how
        // a tap left a newline. Do not invent an action. Deliver KEYCODE_ENTER with
        // sendKeyEvent, never commitText("\n"). A newline-only result is restored in
        // [executeSendPlan]. An app that consumes the key and clears the text (Shopee) stops.
        if (!hasActionLabel && (
                declared == EditorInfo.IME_ACTION_NONE || declared == EditorInfo.IME_ACTION_UNSPECIFIED
            )
        ) {
            addKeyFallbacks(steps, newline = false)
            return steps
        }
        addAction(steps, declared)
        if (!multiline) addKeyFallbacks(steps, newline = false)
        return steps
    }

    /**
     * A true return is enough for Next, for a single-line Go or Search (the query stays),
     * A Send is not trusted on a true return alone. Flutter returns true and drops the
     * action, so the enter key still has to be tried. A text change is what stops the chain.
     */
    fun trustsTrueReturn(actionId: Int, inputType: Int): Boolean {
        if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_PREVIOUS) return true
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
     * Enter inserted one or more newlines and did not otherwise change the text.
     * X's compose field can insert several newlines for one key, which is still not a send.
     */
    fun addedOnlyNewlines(before: String?, after: String?): Boolean {
        if (onlyAddedNewline(before, after)) return true
        if (before == null || after == null || before == after) return false
        fun halves(value: String): List<String>? {
            if (!value.contains('\u0001')) return null
            val parts = value.split('\u0001', limit = 2)
            return if (parts.size == 2) parts else null
        }
        val left = halves(before)
        val right = halves(after)
        if (left != null && right != null) {
            fun plain(parts: List<String>) = parts[0].replace("\n", "") + parts[1].replace("\n", "")
            if (plain(left) != plain(right)) return false
            val beforeBreaks = left[0].count { it == '\n' } + left[1].count { it == '\n' }
            val afterBreaks = right[0].count { it == '\n' } + right[1].count { it == '\n' }
            return afterBreaks > beforeBreaks
        }
        if (left != null || right != null) return false
        if (before.replace("\n", "") != after.replace("\n", "")) return false
        return after.count { it == '\n' } > before.count { it == '\n' }
    }

    /**
     * One tap runs [plan] once. [snapshot] is the field text, or null when the connection
     * will not say. A newline is not a send: [restore] puts the original snapshot back.
     * A null snapshot never counts as a change, so the chain continues.
     */
    fun executeSendPlan(
        plan: List<SendStep>,
        inputType: Int,
        declaredAction: Int,
        snapshot: () -> String?,
        performAction: (Int) -> Boolean,
        sendKey: (Int, Int) -> Boolean,
        commitNewline: () -> Boolean,
        undoNewline: () -> Unit = {},
        restore: ((String) -> Unit)? = null,
    ) {
        val declared = declaredAction and EditorInfo.IME_MASK_ACTION
        val origin = snapshot()
        for (step in plan) {
            val before = snapshot()
            when {
                step.isEditorAction -> {
                    if (!performAction(step.actionId)) continue
                    val after = snapshot()
                    // performEditorAction often delivers KEYCODE_ENTER and returns true.
                    // A newline is that fall-through, not a send. Put the text back.
                    if (addedOnlyNewlines(origin, after) || onlyAddedNewline(before, after)) {
                        if (restore != null && origin != null) restore(origin) else undoNewline()
                        continue
                    }
                    // Go and Search count only when the field declared them. A fallback Go
                    // that returns true and leaves the text must not skip the enter key.
                    if (trustsTrueReturn(step.actionId, inputType) &&
                        (step.actionId == EditorInfo.IME_ACTION_NEXT
                            || step.actionId == EditorInfo.IME_ACTION_PREVIOUS
                            || step.actionId == declared)
                    ) return
                    if (changed(before, after)) return
                }
                step.isEnter || step.isCtrlEnter || step.isNumpadEnter || step.isDpadCenter -> {
                    sendKey(step.keyCode, step.meta)
                    val after = snapshot()
                    // A newline is not a send. Put the original text back and try the next
                    // key. Shopee, and a chat that declares Send and actually posts, change
                    // the text in some other way and stop.
                    if (addedOnlyNewlines(origin, after) || onlyAddedNewline(before, after)) {
                        if (restore != null && origin != null) restore(origin) else undoNewline()
                        val back = snapshot()
                        // The field kept the newlines. Do not press another key into them.
                        if (origin != null && back != null && back != origin
                            && (addedOnlyNewlines(origin, back) || onlyAddedNewline(origin, back))
                        ) return
                    } else if (changed(before, after)) return
                }
                step.isNewline -> {
                    // commitText("\n") is not a key event, so an app that sends from
                    // dispatchKeyEvent never sees it, and the character stays in the field.
                    // Prefer sendKeyEvent. If a newline was committed anyway, take it back.
                    commitNewline()
                    val after = snapshot()
                    if (addedOnlyNewlines(origin, after) || onlyAddedNewline(before, after) || changed(before, after)) {
                        if (restore != null && origin != null) restore(origin) else undoNewline()
                    }
                }
            }
        }
        val end = snapshot()
        if (restore != null && origin != null && addedOnlyNewlines(origin, end)) restore(origin)
    }

    private fun changed(before: String?, after: String?): Boolean = before != null && after != null && before != after

    private fun addAction(steps: MutableList<SendStep>, actionId: Int) {
        if (steps.any { it.isEditorAction && it.actionId == actionId }) return
        steps.add(SendStep.action(actionId))
    }

    private fun addKeyFallbacks(steps: MutableList<SendStep>, newline: Boolean) {
        // Plain Enter, then Ctrl+Enter. AOSP and HeliBoard perform the editor action.
        // FlorisBoard issue 3262: a committed newline is not a key event, so it is never
        // the first try. Ctrl+Enter is the chord some multiline editors use for send
        // when plain Enter is a newline (Unexpected Keyboard and the enter-sends option
        // in Signal). A newline-only result is undone and the next step is tried.
        steps.add(SendStep.enter())
        steps.add(SendStep.ctrlEnter())
        steps.add(SendStep.dpadCenter())
        steps.add(SendStep.numpadEnter())
        if (newline) steps.add(SendStep.newline())
    }

    class SendStep private constructor(val actionId: Int) {
        val isEditorAction: Boolean get() = actionId >= 0
        val isEnter: Boolean get() = actionId == -KeyEvent.KEYCODE_ENTER
        val isCtrlEnter: Boolean get() = actionId == CTRL_ENTER
        val isDpadCenter: Boolean get() = actionId == -KeyEvent.KEYCODE_DPAD_CENTER
        val isNumpadEnter: Boolean get() = actionId == -KeyEvent.KEYCODE_NUMPAD_ENTER
        val isNewline: Boolean get() = actionId == NEWLINE
        val keyCode: Int
            get() = when {
                isEnter || isCtrlEnter -> KeyEvent.KEYCODE_ENTER
                isDpadCenter -> KeyEvent.KEYCODE_DPAD_CENTER
                isNumpadEnter -> KeyEvent.KEYCODE_NUMPAD_ENTER
                else -> 0
            }
        val meta: Int
            get() = if (isCtrlEnter) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0
        companion object {
            private const val NEWLINE = -2
            private const val CTRL_ENTER = -3
            fun action(id: Int) = SendStep(id)
            fun enter() = SendStep(-KeyEvent.KEYCODE_ENTER)
            fun ctrlEnter() = SendStep(CTRL_ENTER)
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
    const val HOLD_TO_DICTATE_MS = 300L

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
