// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit

/**
 * Multiline boxes that declare no action and where only the app's own button sends.
 * There the big key stays the mic, because no keyboard can press that button.
 *
 * Zen (Nov 27): on Shopee the Send face did nothing, and on X compose the text jumped while the
 * keyboard tried Enter and undid the new line. Those apps are known. Any other app whose box
 * ignores a Send tap is learned after one try. A box that does send (one that clears on Enter)
 * is never blocked. Only the package and the field type are stored, never any text.
 */
object NoSendFields {
    const val PREF = "no_send_fields"
    private const val ROUTE = "no-action-multiline"

    /** Compose and reply on X, Shopee chat on every Shopee app, the Gmail body, the Claude app. */
    private val KNOWN = listOf("com.twitter.android", "com.shopee.", "com.google.android.gm", "com.anthropic.claude")

    fun key(pkg: String, imeOptions: Int, inputType: Int): String {
        val action = imeOptions and EditorInfo.IME_MASK_ACTION
        val type = inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        return "$pkg|$action|$type"
    }

    fun isKnown(pkg: String): Boolean =
        KNOWN.any { if (it.endsWith(".")) pkg.startsWith(it) else pkg == it || pkg.startsWith("$it.") }

    /** True when the big key must stay the mic in this box. */
    fun blocked(prefs: SharedPreferences?, pkg: String?, route: String, imeOptions: Int, inputType: Int): Boolean {
        if (route != ROUTE || pkg.isNullOrEmpty()) return false
        if (isKnown(pkg)) return true
        val learned = prefs?.getStringSet(PREF, null) ?: return false
        return key(pkg, imeOptions, inputType) in learned
    }

    /** A Send tap left the text exactly as it was. Remember the box so the mic stays. */
    fun recordIgnored(prefs: SharedPreferences, pkg: String?, route: String, imeOptions: Int, inputType: Int) {
        if (route != ROUTE || pkg.isNullOrEmpty()) return
        val now = HashSet(prefs.getStringSet(PREF, emptySet()) ?: emptySet())
        if (now.size >= 200) return
        if (now.add(key(pkg, imeOptions, inputType))) prefs.edit { putStringSet(PREF, now) }
    }
}
