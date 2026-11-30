// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype

/**
 * Tells Android which languages are on in the keyboard, so its own keyboard-switch button shows in
 * the navigation bar, opposite the hide arrow, and lists them. Android shows that button when more
 * than one keyboard or more than one language is enabled (IMMS shouldShowImeSwitcher). The manifest
 * only declares a placeholder subtype, so without this Android sees one language and never shows it.
 * With one language and no other keyboard there is still nothing to switch to, and no button.
 */
object SystemLanguageButton {
    private const val TAG = "SystemLanguageButton"
    private const val PLACEHOLDER_SUBTYPE_ID = 0x7000000f
    @Volatile private var lastSent: List<Int>? = null

    /** Whether Android was told about this language, so it can be made Android's current one. */
    fun isRegistered(subtype: InputMethodSubtype): Boolean = lastSent?.contains(subtype.hashCode()) == true

    fun sync(context: Context, imm: InputMethodManager) {
        // setExplicitlyEnabledInputMethodSubtypes is API 34. Older Android keeps its current behaviour.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        try {
            val imi = imm.inputMethodList.firstOrNull { it.packageName == context.packageName } ?: return
            val enabled = SubtypeSettings.getEnabledSubtypes(true)
                .filter { it.hashCode() != PLACEHOLDER_SUBTYPE_ID }
                .distinctBy { it.hashCode() }
            if (enabled.isEmpty()) return
            val ids = enabled.map { it.hashCode() }
            if (ids == lastSent) return
            val declared = (0 until imi.subtypeCount).map { imi.getSubtypeAt(it).hashCode() }.toSet()
            val missing = enabled.filter { it.hashCode() !in declared }
            @Suppress("DEPRECATION")
            if (missing.isNotEmpty()) imm.setAdditionalInputMethodSubtypes(imi.id, missing.toTypedArray<InputMethodSubtype>())
            imm.setExplicitlyEnabledInputMethodSubtypes(imi.id, ids.toIntArray())
            lastSent = ids
        } catch (e: Exception) {
            Log.w(TAG, "could not register languages with the system", e)
        }
    }
}
