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
 * The $2.99 unlock for dictation. Typing is free forever. Dictation, in any language, is free for a
 * trial of 7 days or 20 real dictations, whichever comes first, then needs the one-time unlock.
 *
 * Stored in its own preferences file in device-protected storage, so it is never in a settings
 * backup and "Wipe everything learned" does not touch it. Paying happens in the browser (the
 * keyboard has no internet permission) and the key is checked here with [UnlockKey].
 *
 * The trial clock starts at the first dictation, so someone updating from an older build gets a
 * full trial and is never locked out on the spot. A stored unlock from an earlier build stays.
 * Without a public key AND a checkout link in the build there is no way to pay, so nothing is locked.
 */
object DictationAccess {
    const val FILE = "sk_dictation_access"
    const val TRIAL_DAYS = 7
    const val TRIAL_DICTATIONS = 20
    const val DAY_MS = 24L * 60 * 60 * 1000
    private const val KEY_UNLOCKED = "unlocked"
    private const val KEY_TRIAL_START = "trial_start"
    private const val KEY_COUNT = "dictations"

    fun publicKey(): ByteArray? = BuildConfig.SK_UNLOCK_PUBLIC_KEY.takeIf { it.isNotBlank() }?.let { UnlockKey.decode(it) }

    /** Tests only. Null in the app, so the build's own key and checkout link decide, exactly as before. */
    @Volatile internal var paymentsOverrideForTests: Boolean? = null

    fun paymentsOn(): Boolean = paymentsOverrideForTests ?: paymentsOn(publicKey(), BuildConfig.SK_STRIPE_LINK)

    fun paymentsOn(publicKey: ByteArray?, stripeLink: String): Boolean =
        publicKey?.size == 32 && stripeLink.startsWith("https://")

    /** Where the trial stands. [started] is false until the first dictation. */
    data class Trial(val started: Boolean, val dictationsLeft: Int, val msLeft: Long) {
        val active: Boolean get() = dictationsLeft > 0 && msLeft > 0
        val daysLeft: Int get() = ((msLeft + DAY_MS - 1) / DAY_MS).toInt().coerceAtLeast(0)
    }

    /** Pure rule: a trial that has not started is full; a clock set back never extends it. */
    fun trial(startedAt: Long, count: Int, now: Long): Trial {
        if (startedAt <= 0L) return Trial(false, TRIAL_DICTATIONS, TRIAL_DAYS * DAY_MS)
        val elapsed = (now - startedAt).coerceAtLeast(0L)
        return Trial(true, (TRIAL_DICTATIONS - count).coerceAtLeast(0), (TRIAL_DAYS * DAY_MS - elapsed).coerceAtLeast(0L))
    }

    /** Pure rule. Dictation is allowed when nothing is sold, once unlocked, or while the trial runs. */
    fun mayDictate(paymentsOn: Boolean, unlocked: Boolean, trial: Trial): Boolean =
        !paymentsOn || unlocked || trial.active

    fun prefs(context: Context): SharedPreferences {
        val storage = if (android.os.Build.VERSION.SDK_INT >= 24) context.createDeviceProtectedStorageContext() else context
        return storage.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun isUnlocked(context: Context): Boolean = prefs(context).getBoolean(KEY_UNLOCKED, false)

    fun trial(context: Context, now: Long = System.currentTimeMillis()): Trial {
        val p = prefs(context)
        return trial(p.getLong(KEY_TRIAL_START, 0L), p.getInt(KEY_COUNT, 0), now)
    }

    fun mayDictate(context: Context, payments: Boolean = paymentsOn(), now: Long = System.currentTimeMillis()): Boolean =
        mayDictate(payments, isUnlocked(context), trial(context, now))

    /** Called when a dictation starts: the trial clock begins with the first one. */
    fun startTrialIfNeeded(context: Context, payments: Boolean = paymentsOn(), now: Long = System.currentTimeMillis()) {
        if (!payments || isUnlocked(context)) return
        val p = prefs(context)
        if (p.getLong(KEY_TRIAL_START, 0L) <= 0L) p.edit(commit = true) { putLong(KEY_TRIAL_START, now) }
    }

    /** Called once for each dictation that put text in the field. Nothing is stored after unlocking. */
    fun recordDictation(context: Context, payments: Boolean = paymentsOn(), now: Long = System.currentTimeMillis()) {
        if (!payments || isUnlocked(context)) return
        val p = prefs(context)
        p.edit(commit = true) {
            if (p.getLong(KEY_TRIAL_START, 0L) <= 0L) putLong(KEY_TRIAL_START, now)
            putInt(KEY_COUNT, p.getInt(KEY_COUNT, 0) + 1)
        }
    }

    /** Checks a pasted key and stores the unlock. The key itself is not kept. */
    fun unlock(context: Context, typed: String, publicKey: ByteArray? = publicKey()): Boolean {
        if (!UnlockKey.isValid(publicKey, typed)) return false
        prefs(context).edit(commit = true) { putBoolean(KEY_UNLOCKED, true) }
        return true
    }
}
