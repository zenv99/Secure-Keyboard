// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.utils.IosKeyboardGeometry
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port")
class IosKeyboardGeometryTest {
    private val widthNorm = 393.0 / (1080.0 / (420.0 / 160.0))

    @Test fun portraitDefaultsMatchIosWithinTwoPercent() {
        val res = ApplicationProvider.getApplicationContext<Context>().resources
        val density = res.displayMetrics.density
        fun dp(id: Int) = res.getDimension(id) / density
        val keysPt = dp(R.dimen.config_default_keyboard_height) * widthNorm
        val stripPt = dp(R.dimen.config_suggestions_strip_height) * widthNorm
        // 4×54pt rows, with 9pt under the last key. The nav inset is not in these dimens.
        assertClose(keysPt, 213.0)
        assertClose(stripPt, 45.0)
        assertClose(keysPt + stripPt, 258.0)

        val height = 213.0
        val top = res.getFraction(R.fraction.config_keyboard_top_padding_holo, 1, 1) * height
        val bottom = res.getFraction(R.fraction.config_keyboard_bottom_padding_holo, 1, 1) * height
        val vGap = res.getFraction(R.fraction.config_key_vertical_gap_holo, 1, 1) * height
        val hGap = res.getFraction(R.fraction.config_key_horizontal_gap_holo, 1, 1) * 393.0
        val row = (height - top - bottom + vGap) / 4.0
        val key = row - vGap
        val letter = 393.0 / 10.0 - hGap
        assertClose(key, 42.0)
        assertClose(vGap, 12.0)
        assertClose(hGap, 6.0)
        assertClose(letter, 33.3)
        assertClose(row, 54.0)
        assertClose(bottom, 9.0)
        assertTrue(top < 0.5)
        assertEquals(1f, Defaults.PREF_BOTTOM_ROW_SCALE[0])
        assertEquals(1f, Defaults.PREF_KEYBOARD_HEIGHT_SCALE[0])
    }

    @Test fun aSavedHeightScaleKeepsItsPixelHeight() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.prefs()
        val portrait = createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, 0, 2)
        val landscape = createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, 1, 2)
        prefs.edit(commit = true) {
            remove(IosKeyboardGeometry.APPLIED)
            putFloat(portrait, 0.8f)
            putFloat(landscape, 1.2f)
        }
        val dm = context.resources.displayMetrics
        val before = IosKeyboardGeometry.clampedHeightPx(
            IosKeyboardGeometry.PREVIOUS_PORTRAIT_HEIGHT_DP, dm.density, dm.widthPixels, dm.heightPixels, false,
            IosKeyboardGeometry.PREVIOUS_MIN_HEIGHT_OF_WIDTH,
        ) * 0.8f
        IosKeyboardGeometry.applyUnlessHeightWasCustomized(context, prefs)
        val scale = prefs.getFloat(portrait, 1f)
        val after = IosKeyboardGeometry.clampedHeightPx(
            IosKeyboardGeometry.PORTRAIT_HEIGHT_DP, dm.density, dm.widthPixels, dm.heightPixels, false,
            IosKeyboardGeometry.MIN_HEIGHT_OF_WIDTH,
        ) * scale
        assertTrue(abs(before - after) < 0.5f, "before $before after $after scale $scale")
        assertEquals(1.2f, prefs.getFloat(landscape, 0f))
        IosKeyboardGeometry.applyUnlessHeightWasCustomized(context, prefs)
        assertEquals(scale, prefs.getFloat(portrait, 0f))
    }

    @Test fun aMissingHeightScaleIsLeftAlone() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.prefs()
        val portrait = createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, 0, 2)
        prefs.edit(commit = true) { remove(IosKeyboardGeometry.APPLIED) }
        IosKeyboardGeometry.applyUnlessHeightWasCustomized(context, prefs)
        assertTrue(!prefs.contains(portrait))
        assertEquals(1f, Defaults.PREF_KEYBOARD_HEIGHT_SCALE[0])
    }

    private fun assertClose(actual: Double, target: Double) {
        assertTrue(abs(actual - target) / target <= 0.02, "expected $target ±2%, was $actual")
    }
}
