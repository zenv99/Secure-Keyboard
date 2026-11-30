// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.inputlogic

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * What the check/enter key does. A declared Send, Done, Go, Search, Next or Previous
 * is performed. Unspecified and None insert a newline, which is what a multiline chat
 * field with no send action does. IME_FLAG_NO_ENTER_ACTION does not cancel a declared Send.
 */
object EnterKeyAction {
    const val NEWLINE = -1
    /** Enter was tapped in a one-line box with an action: no new line fits there, so say "hold". */
    const val HINT = -2

    /**
     * What a tap on Enter does. With [newlineMode] (the default) it is a new line in every box;
     * the declared action is on a long press ([KeyCode.FIELD_ACTION]). A one-line box with an
     * action cannot hold a new line, so the tap shows a hint instead of doing nothing.
     */
    @JvmStatic
    fun tapAction(newlineMode: Boolean, inputType: Int, imeOptions: Int, editorActionId: Int, hasActionLabel: Boolean): Int {
        val action = actionId(imeOptions, editorActionId, hasActionLabel)
        if (!newlineMode || action == NEWLINE) return action
        return if (isSingleLine(inputType)) HINT else NEWLINE
    }

    /** A box that cannot hold a new line. Raw key boxes (TYPE_NULL, terminals) take the Enter key. */
    @JvmStatic
    fun isSingleLine(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (inputType == InputType.TYPE_NULL) return false
        if (cls != InputType.TYPE_CLASS_TEXT) return true
        return inputType and (InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) == 0
    }

    @JvmStatic
    fun actionId(imeOptions: Int, editorActionId: Int, hasActionLabel: Boolean): Int {
        if (hasActionLabel && editorActionId != 0) return editorActionId
        return when (imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_DONE,
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_NEXT,
            EditorInfo.IME_ACTION_PREVIOUS -> imeOptions and EditorInfo.IME_MASK_ACTION
            else -> NEWLINE
        }
    }
}
