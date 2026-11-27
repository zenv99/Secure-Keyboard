// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.inputlogic

import android.view.inputmethod.EditorInfo

/**
 * What the check/enter key does. A declared Send, Done, Go, Search, Next or Previous
 * is performed. Unspecified and None insert a newline, which is what a multiline chat
 * field with no send action does. IME_FLAG_NO_ENTER_ACTION does not cancel a declared Send.
 */
object EnterKeyAction {
    const val NEWLINE = -1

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
