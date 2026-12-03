// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit

/**
 * Where the big key must stay the mic, because no keyboard can press the app's own Send button.
 *
 * Multiline boxes that declare no action in the apps checked by hand (Shopee, Gmail,
 * the Claude app): Enter there is a new line, and only the app's button sends. In every other
 * app the big key starts as Send, because many chats (Grab, for one) do send on Enter. If a Send
 * tap leaves the text untouched, that box is learned after one try, by package and field type
 * only, never text, and the mic stays there from then on. Boxes that declare Send keep Send.
 */
object NoSendFields {
    const val PREF = "no_send_fields"
    private const val ROUTE = "no-action-multiline"

    /** Apps checked by hand. Kept so a later change to the rule below cannot bring Send back there. */
    private val KNOWN = listOf(
        // X (com.twitter.android) is not here since 1.0.27: Zen wants Send once the compose or reply box has text, like iOS.
        "com.shopee.", "com.anthropic.claude",
        // Mail apps: the body has no send action and often starts with a signature or a quote.
        "com.google.android.gm", "com.zoho.mail", "com.microsoft.office.outlook", "ch.protonmail.android",
        "com.samsung.android.email.provider", "com.fsck.k9", "net.thunderbird.android", "com.yahoo.mobile.client.android.mail",
    )

    private val MAIL = listOf("com.google.android.gm", "com.zoho.mail", "com.microsoft.office.outlook", "ch.protonmail.android",
        "com.samsung.android.email.provider", "com.fsck.k9", "net.thunderbird.android", "com.yahoo.mobile.client.android.mail")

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
        if (route == ROUTE && isKnown(pkg)) return true
        // A mail body made as a web view may not say it is multiline. In a mail app, a box with
        // no action is never where Send belongs.
        if (route == "no-action" && isKnown(pkg) && MAIL.any { pkg == it || pkg.startsWith("$it.") }) return true
        val learned = prefs?.getStringSet(PREF, null) ?: return false
        return key(pkg, imeOptions, inputType) in learned
    }

    /** A declared Send, Done, Search or Go reaches the app, even when the text stays, so it is never learned away. */
    private val NEVER_BLOCKED = setOf("declared-send", "done-as-send", "search", "go", "password")

    /** A Send tap left the text exactly as it was. Remember the box so the mic stays. */
    fun recordIgnored(prefs: SharedPreferences, pkg: String?, route: String, imeOptions: Int, inputType: Int) {
        if (pkg.isNullOrEmpty() || route in NEVER_BLOCKED) return
        val now = HashSet(prefs.getStringSet(PREF, emptySet()) ?: emptySet())
        if (now.size >= 200) return
        if (now.add(key(pkg, imeOptions, inputType))) prefs.edit { putStringSet(PREF, now) }
    }
}
