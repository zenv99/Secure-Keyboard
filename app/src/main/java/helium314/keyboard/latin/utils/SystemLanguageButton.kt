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

    /** Runs off the main thread: it waits for Android to take the new list. */
    @Synchronized
    fun sync(context: Context, imm: InputMethodManager) {
        // setExplicitlyEnabledInputMethodSubtypes is API 34. Older Android keeps its current behaviour.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        try {
            fun ourIme() = imm.inputMethodList.firstOrNull { it.packageName == context.packageName }
            val imi = ourIme() ?: return
            val enabled = SubtypeSettings.getEnabledSubtypes(true)
                .filter { it.hashCode() != PLACEHOLDER_SUBTYPE_ID }
                .distinctBy { it.hashCode() }
            if (enabled.isEmpty()) return
            val ids = enabled.map { it.hashCode() }
            if (ids == lastSent) return
            // This call replaces Android's whole list for the keyboard, so it always gets every language.
            @Suppress("DEPRECATION")
            imm.setAdditionalInputMethodSubtypes(imi.id, enabled.toTypedArray<InputMethodSubtype>())
            // Android takes the new list a moment later, and ignores enabling a language it does not have yet.
            val end = android.os.SystemClock.uptimeMillis() + 3000
            while (true) {
                val known = ourIme()?.let { info -> (0 until info.subtypeCount).map { info.getSubtypeAt(it).hashCode() }.toSet() }
                if (known != null && known.containsAll(ids)) break
                if (android.os.SystemClock.uptimeMillis() > end) {
                    Log.w(TAG, "Android has not taken the languages: wanted $ids, has $known")
                    break
                }
                Thread.sleep(50)
            }
            imm.setExplicitlyEnabledInputMethodSubtypes(imi.id, ids.toIntArray())
            val listed = imm.getEnabledInputMethodSubtypeList(ourIme() ?: imi, false).map { it.hashCode() }
            Log.i(TAG, "languages registered with Android: ${enabled.size}, Android lists ${listed.size}")
            if (listed.containsAll(ids)) lastSent = ids
        } catch (e: Exception) {
            Log.w(TAG, "could not register languages with the system", e)
        }
    }
}
