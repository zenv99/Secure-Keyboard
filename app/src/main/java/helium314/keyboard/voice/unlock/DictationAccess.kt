// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.core.content.edit
import helium314.keyboard.latin.BuildConfig

/** An unlock key: "SK1-" + base64url(payload) + "." + base64url(Ed25519 signature of payload). */
object UnlockKey {
    const val PRODUCT = "SKD1:"

    /** True only for a key signed by the private key that matches [publicKey]. */
    fun isValid(publicKey: ByteArray?, typed: String): Boolean {
        if (publicKey == null || publicKey.size != 32) return false
        val key = typed.filterNot { it.isWhitespace() }
        if (!key.startsWith("SK1-") || key.length > 400) return false
        val dot = key.indexOf('.')
        if (dot < 0) return false
        val payload = decode(key.substring(4, dot)) ?: return false
        val signature = decode(key.substring(dot + 1)) ?: return false
        if (!String(payload, Charsets.US_ASCII).startsWith(PRODUCT)) return false
        return Ed25519.verify(publicKey, payload, signature)
    }

    fun decode(text: String): ByteArray? = try {
        if (text.isEmpty() || text.any { !(it.isLetterOrDigit() || it == '-' || it == '_') }) null
        else Base64.decode(text, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    } catch (_: IllegalArgumentException) { null }
}

/**
 * The one-time $2.99 unlock. Without it the keyboard shows a locked panel instead of the keys
 * (see [LockedPanel]); with it everything works, for good and offline. There is no trial.
 *
 * Stored in its own preferences file in device-protected storage, so it is never in a settings
 * backup and "Wipe everything learned" does not touch it. Paying happens in the browser (the
 * keyboard has no internet permission) and the key is checked here with [UnlockKey].
 *
 * Without a public key AND a checkout link in the build there is no way to pay, so nothing is locked.
 * CI test builds are made that way (-PskStripeLink=) so the typing suites can run; the shipped build is not.
 */
object DictationAccess {
    const val FILE = "sk_dictation_access"
    const val KEY_UNLOCKED = "unlocked"

    fun publicKey(): ByteArray? = BuildConfig.SK_UNLOCK_PUBLIC_KEY.takeIf { it.isNotBlank() }?.let { UnlockKey.decode(it) }

    fun paymentsOn(): Boolean = paymentsOn(publicKey(), BuildConfig.SK_STRIPE_LINK)

    fun paymentsOn(publicKey: ByteArray?, stripeLink: String): Boolean =
        publicKey?.size == 32 && stripeLink.startsWith("https://")

    fun prefs(context: Context): SharedPreferences {
        val storage = if (android.os.Build.VERSION.SDK_INT >= 24) context.createDeviceProtectedStorageContext() else context
        return storage.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun isUnlocked(context: Context): Boolean = prefs(context).getBoolean(KEY_UNLOCKED, false)

    /** True when this build sells the unlock and this phone does not have it yet: the keys stay hidden. */
    fun keyboardLocked(context: Context, payments: Boolean = paymentsOn()): Boolean = payments && !isUnlocked(context)

    /** Dictation follows the same unlock as typing. */
    fun mayDictate(context: Context, payments: Boolean = paymentsOn()): Boolean = !keyboardLocked(context, payments)

    /** Checks a pasted key and stores the unlock. The key itself is not kept. */
    fun unlock(context: Context, typed: String, publicKey: ByteArray? = publicKey()): Boolean {
        if (!UnlockKey.isValid(publicKey, typed)) return false
        prefs(context).edit(commit = true) { putBoolean(KEY_UNLOCKED, true) }
        return true
    }
}
