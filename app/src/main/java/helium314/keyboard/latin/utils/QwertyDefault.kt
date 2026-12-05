// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.SharedPreferences
import android.view.inputmethod.InputMethodSubtype
import androidx.core.content.edit
import helium314.keyboard.latin.settings.Settings

/**
 * QWERTY is the layout a new install (or a reset) starts on, for every language that has a
 * QWERTY layout (German gets QWERTY, not QWERTZ). Someone updating from an older version keeps
 * what they had: their chosen languages are stored and untouched, and if they never chose,
 * they keep the layout their phone language gave them.
 */
object QwertyDefault {
    const val PREF = "qwerty_default_layout"

    /**
     * Decided once and stored. No stored version code means a new install or a reset.
     * A stored version code without this flag is an update from before QWERTY was the default.
     */
    fun decide(prefs: SharedPreferences): Boolean {
        if (prefs.contains(PREF)) return prefs.getBoolean(PREF, true)
        val fresh = prefs.getInt(Settings.PREF_VERSION_CODE, 0) == 0
        prefs.edit { putBoolean(PREF, fresh) }
        return fresh
    }

    /** The subtype to enable by default among [subtypesOfLocale] (the first is the locale's own default). */
    fun choose(subtypesOfLocale: List<InputMethodSubtype>, qwerty: Boolean): InputMethodSubtype? {
        val first = subtypesOfLocale.firstOrNull() ?: return null
        if (!qwerty) return first
        return subtypesOfLocale.firstOrNull { it.mainLayoutName() == SubtypeLocaleUtils.QWERTY } ?: first
    }
}
