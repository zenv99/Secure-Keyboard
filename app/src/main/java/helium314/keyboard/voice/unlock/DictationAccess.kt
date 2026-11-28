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
 * The $2.99 offline dictation unlock. Free for 7 days or 20 dictations, whichever ends first.
 * Then the big key opens the pay screen instead of recording.
 *
 * Stored in its own preferences file in device-protected storage. Settings Save/Load only
 * copies the default preferences and the keyboard's files, so the unlock is never in a backup,
 * and "Wipe everything learned" does not touch it. The app has no internet permission: paying
 * happens in the browser, and the key is checked here with [UnlockKey].
 *
 * Payments are off until a public key AND a Stripe link are built in (gradle properties
 * skUnlockPublicKey and skStripeLink). Off, dictation stays free, exactly as before.
 */
object DictationAccess {
    const val FILE = "sk_dictation_access"
    const val TRIAL_USES = 20
    const val TRIAL_DAYS = 7
    private const val DAY_MS = 24L * 60 * 60 * 1000

    sealed class State {
        object Free : State()            // payments not set up in this build
        object Unlocked : State()
        data class Trial(val usesLeft: Int, val daysLeft: Int) : State()
        object TrialOver : State()
    }

    /** Pure rule, for tests. [startedAt] is 0 before the first dictation. */
    fun state(paymentsOn: Boolean, unlocked: Boolean, uses: Int, startedAt: Long, now: Long): State {
        if (!paymentsOn) return State.Free
        if (unlocked) return State.Unlocked
        val usesLeft = TRIAL_USES - uses
        val elapsed = if (startedAt <= 0L) 0L else (now - startedAt).coerceAtLeast(0L)
        val daysLeft = TRIAL_DAYS - (elapsed / DAY_MS).toInt()
        // A clock set back before the start does not reset the trial: elapsed stays at 0 then,
        // but uses still count.
        if (usesLeft <= 0 || elapsed >= TRIAL_DAYS * DAY_MS) return State.TrialOver
        return State.Trial(usesLeft, daysLeft)
    }

    fun publicKey(): ByteArray? = BuildConfig.SK_UNLOCK_PUBLIC_KEY.takeIf { it.isNotBlank() }?.let { UnlockKey.decode(it) }

    /**
     * Payments (and so the trial limit) are on only when this build has BOTH a valid public key and
     * a real checkout link. Without a way to pay, nobody is ever locked out of dictation.
     */
    fun paymentsOn(): Boolean = paymentsOn(publicKey(), BuildConfig.SK_STRIPE_LINK)

    fun paymentsOn(publicKey: ByteArray?, stripeLink: String): Boolean =
        publicKey?.size == 32 && stripeLink.startsWith("https://")

    fun prefs(context: Context): SharedPreferences {
        val storage = if (android.os.Build.VERSION.SDK_INT >= 24) context.createDeviceProtectedStorageContext() else context
        return storage.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun current(context: Context, now: Long = System.currentTimeMillis(), payments: Boolean = paymentsOn()): State {
        val p = prefs(context)
        return state(payments, p.getBoolean("unlocked", false), p.getInt("uses", 0), p.getLong("started", 0L), now)
    }

    /** Called when the big key is pressed. True if a dictation may start. Nothing is counted here. */
    fun mayStartDictation(context: Context, now: Long = System.currentTimeMillis(), payments: Boolean = paymentsOn()): Boolean =
        current(context, now, payments) != State.TrialOver

    /**
     * Called once per hold, when the first dictated text goes into the box: audio was recorded
     * and text inserted. An accidental tap on the big key records nothing and is not counted.
     */
    fun noteDictationUsed(context: Context, now: Long = System.currentTimeMillis(), payments: Boolean = paymentsOn()) {
        if (current(context, now, payments) !is State.Trial) return
        val p = prefs(context)
        p.edit {
            if (p.getLong("started", 0L) <= 0L) putLong("started", now)
            putInt("uses", p.getInt("uses", 0) + 1)
        }
    }

    /** Checks a pasted key and stores the unlock. The key itself is not kept. */
    fun unlock(context: Context, typed: String, publicKey: ByteArray? = publicKey()): Boolean {
        if (!UnlockKey.isValid(publicKey, typed)) return false
        prefs(context).edit(commit = true) { putBoolean("unlocked", true) }
        return true
    }
}
