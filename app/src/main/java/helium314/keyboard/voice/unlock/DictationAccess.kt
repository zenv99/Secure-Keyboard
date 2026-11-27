// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * The $2.99 dictation unlock (Google Play build). Free for 7 days or 20 dictations, whichever
 * ends first. Then the big key opens [UnlockActivity], which offers the Google Play purchase.
 * The price is set in Play Console, never in code.
 *
 * The unlock is kept in its own preferences file in device-protected storage. Settings
 * Save/Load only copies the default preferences and the keyboard's files, so the unlock is never
 * in a backup, and "Wipe everything learned" does not touch it. After a reinstall Google Play is
 * asked again (queryPurchasesAsync) and a bought unlock comes back.
 *
 * The keyboard makes no network calls of its own. Only the Google Play Billing library talks to
 * the Play Store app on the phone.
 */
object DictationAccess {
    const val FILE = "sk_dictation_access"
    const val PRODUCT_ID = "dictation_unlock"
    const val TRIAL_USES = 20
    const val TRIAL_DAYS = 7
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private const val KEY_UNLOCKED = "unlocked"
    private const val KEY_PENDING = "pending"
    private const val KEY_USES = "uses"
    private const val KEY_STARTED = "started"

    sealed class State {
        object Unlocked : State()
        data class Trial(val usesLeft: Int, val daysLeft: Int) : State()
        object TrialOver : State()
    }

    /** Pure rule, for tests. [startedAt] is 0 before the first dictation. */
    fun state(unlocked: Boolean, uses: Int, startedAt: Long, now: Long): State {
        if (unlocked) return State.Unlocked
        val usesLeft = TRIAL_USES - uses
        // A clock set back before the start does not reset the trial: elapsed stays at 0 then,
        // but uses still count.
        val elapsed = if (startedAt <= 0L) 0L else (now - startedAt).coerceAtLeast(0L)
        if (usesLeft <= 0 || elapsed >= TRIAL_DAYS * DAY_MS) return State.TrialOver
        val daysLeft = TRIAL_DAYS - (elapsed / DAY_MS).toInt()
        return State.Trial(usesLeft, daysLeft)
    }

    fun prefs(context: Context): SharedPreferences {
        val storage = if (android.os.Build.VERSION.SDK_INT >= 24) context.createDeviceProtectedStorageContext() else context
        return storage.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun current(context: Context, now: Long = System.currentTimeMillis()): State {
        val p = prefs(context)
        return state(p.getBoolean(KEY_UNLOCKED, false), p.getInt(KEY_USES, 0), p.getLong(KEY_STARTED, 0L), now)
    }

    fun isUnlocked(context: Context): Boolean = prefs(context).getBoolean(KEY_UNLOCKED, false)

    /** True on the very first dictation after install, before anything was counted. */
    fun isFirstUse(context: Context): Boolean = prefs(context).getLong(KEY_STARTED, 0L) <= 0L

    /** Called when the big key is pressed. True if a dictation may start; it is then counted. */
    fun tryStartDictation(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        return when (current(context, now)) {
            State.Unlocked -> true
            State.TrialOver -> false
            is State.Trial -> {
                val p = prefs(context)
                p.edit {
                    if (p.getLong(KEY_STARTED, 0L) <= 0L) putLong(KEY_STARTED, now)
                    putInt(KEY_USES, p.getInt(KEY_USES, 0) + 1)
                }
                true
            }
        }
    }

    /** Stores a purchase that Google Play reported as PURCHASED. */
    fun markUnlocked(context: Context) {
        prefs(context).edit(commit = true) {
            putBoolean(KEY_UNLOCKED, true)
            putBoolean(KEY_PENDING, false)
        }
    }

    fun setPending(context: Context, pending: Boolean) {
        prefs(context).edit { putBoolean(KEY_PENDING, pending) }
    }

    fun isPending(context: Context): Boolean = prefs(context).getBoolean(KEY_PENDING, false)
}
