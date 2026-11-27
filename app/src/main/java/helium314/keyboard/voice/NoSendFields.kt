// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit

/**
 * Where the big key must stay the mic, because no keyboard can press the app's own Send button.
 *
 * Every multiline box that declares no action, in every app: Enter there is a new line, and only
 * the app's button sends (Shopee, X compose, Gmail, the Claude app, and so on). Zen (Nov 27):
 * "make sure this fixes all apps". Boxes that declare Send (WhatsApp, Telegram, Signal, Messages,
 * X DMs) keep Send. Any other box where a Send tap left the text untouched is learned after one
 * try, by package and field type only, never text.
 */
object NoSendFields {
    const val PREF = "no_send_fields"
    private const val ROUTE = "no-action-multiline"

    /** Apps checked by hand. Kept so a later change to the rule below cannot bring Send back there. */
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
        if (pkg.isNullOrEmpty() || route in NEVER_BLOCKED) return false
        if (route == ROUTE) return true
        val learned = prefs?.getStringSet(PREF, null) ?: return false
        return key(pkg, imeOptions, inputType) in learned
    }

    /** A declared Send, Done, Search or Go reaches the app, even when the text stays, so it is never learned away. */
    private val NEVER_BLOCKED = setOf("declared-send", "done-as-send", "search", "go", "password")

    /** A Send tap left the text exactly as it was. Remember the box so the mic stays. */
    fun recordIgnored(prefs: SharedPreferences, pkg: String?, route: String, imeOptions: Int, inputType: Int) {
        if (pkg.isNullOrEmpty() || route in NEVER_BLOCKED || route == ROUTE) return
        val now = HashSet(prefs.getStringSet(PREF, emptySet()) ?: emptySet())
        if (now.size >= 200) return
        if (now.add(key(pkg, imeOptions, inputType))) prefs.edit { putStringSet(PREF, now) }
    }
}
