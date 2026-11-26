// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings

/**
 * Portrait phone geometry matched to the iOS 17/18 keyboard on a 393pt-wide phone.
 * The previous default height was 205.6dp, and on a 1080px-wide screen the minimum
 * height clamp raised that to 61.8% of the width. A stored height scale is rewritten
 * once so that absolute height stays put. A missing scale keeps the new default.
 */
object IosKeyboardGeometry {
    const val APPLIED = "ios_keyboard_geometry_applied"
    const val PREVIOUS_PORTRAIT_HEIGHT_DP = 205.6f
    const val PORTRAIT_HEIGHT_DP = 223.0f
    const val MAX_HEIGHT_FRACTION = 0.46f
    /** The floor that used to lift 205.6dp up to 61.8% of the width. */
    const val PREVIOUS_MIN_HEIGHT_OF_WIDTH = 0.618f
    /** Zen preferred the 1.0.9 key size: keep the 61.8%-of-width floor (Nov 26). */
    const val MIN_HEIGHT_OF_WIDTH = 0.618f
    const val NUMBER_ROW_FACTOR = 1.33f

    fun clampedHeightPx(
        dimenDp: Float,
        density: Float,
        widthPx: Int,
        heightPx: Int,
        showsNumberRow: Boolean,
        minOfWidth: Float,
    ): Float {
        val raw = dimenDp * density * (if (showsNumberRow) NUMBER_ROW_FACTOR else 1f)
        val maxH = MAX_HEIGHT_FRACTION * heightPx
        val minH = minOfWidth * widthPx
        return raw.coerceIn(minH, maxH)
    }

    fun compensatedHeightScale(
        storedScale: Float,
        density: Float,
        widthPx: Int,
        heightPx: Int,
        showsNumberRow: Boolean,
    ): Float {
        val oldH = clampedHeightPx(
            PREVIOUS_PORTRAIT_HEIGHT_DP, density, widthPx, heightPx, showsNumberRow, PREVIOUS_MIN_HEIGHT_OF_WIDTH,
        )
        val newH = clampedHeightPx(
            PORTRAIT_HEIGHT_DP, density, widthPx, heightPx, showsNumberRow, MIN_HEIGHT_OF_WIDTH,
        )
        if (newH <= 0f) return storedScale
        return storedScale * oldH / newH
    }

    fun applyUnlessHeightWasCustomized(context: Context, prefs: SharedPreferences) {
        if (prefs.getBoolean(APPLIED, false)) return
        val dm = context.resources.displayMetrics
        val numberRow = prefs.getBoolean(Settings.PREF_SHOW_NUMBER_ROW, Defaults.PREF_SHOW_NUMBER_ROW)
        prefs.edit(commit = true) {
            // Portrait only. Landscape keeps its own height resource.
            for (index in intArrayOf(0, 2)) {
                val key = createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, index, 2)
                if (!prefs.contains(key)) continue
                val scale = prefs.getFloat(key, 1f)
                putFloat(key, compensatedHeightScale(scale, dm.density, dm.widthPixels, dm.heightPixels, numberRow))
            }
            putBoolean(APPLIED, true)
        }
    }
}
