// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.view.View.MeasureSpec
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.accessibility.KeyCodeDescriptionMapper
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.Duration
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(StallGuardRunner::class)
@Config(shadows = [ShadowInputMethodService::class], qualifiers = "w360dp-h780dp-xhdpi")
class GlobeKeyTest {
    private val latinIME: LatinIME = Robolectric.setupService(LatinIME::class.java)

    @org.junit.After fun forgetEnabledLanguages() {
        latinIME.prefs().edit { remove(Settings.PREF_ENABLED_SUBTYPES) }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
    }

    private fun showKeyboard(): MainKeyboardView {
        val switcher = KeyboardSwitcher.getInstance()
        switcher.onCreateInputView(latinIME, true)
        switcher.reloadMainKeyboard()
        val view = switcher.mainKeyboardView!!
        view.measure(
            MeasureSpec.makeMeasureSpec(720, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(560, MeasureSpec.EXACTLY),
        )
        view.layout(0, 1000, 720, 1560)
        return view
    }

    private fun enableEnglishAndGerman() {
        val prefs = latinIME.prefs()
        // other tests in this JVM may have enabled languages; start from exactly two
        prefs.edit { remove(Settings.PREF_ENABLED_SUBTYPES) }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
        SubtypeSettings.addEnabledSubtype(prefs, SubtypeSettings.getResourceSubtypesForLocale(Locale.US).first())
        SubtypeSettings.addEnabledSubtype(prefs, SubtypeSettings.getResourceSubtypesForLocale(Locale.GERMAN).first())
    }

    @Test fun globeIsOnByDefault() {
        assertTrue(Defaults.PREF_SHOW_LANGUAGE_SWITCH_KEY)
    }

    private fun setGlobe(on: Boolean) {
        latinIME.prefs().edit { putBoolean(Settings.PREF_SHOW_LANGUAGE_SWITCH_KEY, on) }
        Settings.getInstance().loadSettings(latinIME)
    }

    /** Zen, 1.0.20: no globe in the keyboard. Android's own switch button in the navigation bar does it. */
    @Test fun noGlobeInTheKeyboardWithOneOrTwoLanguages() {
        for (languages in listOf(1, 2)) {
            if (languages == 2) enableEnglishAndGerman()
            setGlobe(true)
            val keyboard = showKeyboard().keyboard!!
            assertNull(keyboard.getKey(KeyCode.LANGUAGE_SWITCH), "globe in the keyboard with $languages language(s)")
            val space = keyboard.getKey(Constants.CODE_SPACE)!!
            val action = keyboard.sortedKeys.filter { it.y == space.y && !it.isSpacer }.maxBy { it.x }
            assertEquals(space.height, action.height, "the check has the whole space-row height again")
        }
    }

    private fun geometry(): String {
        val out = StringBuilder()
        val prefs = latinIME.prefs()
        for (languages in listOf(1, 2)) {
            prefs.edit(commit = true) { remove(Settings.PREF_ENABLED_SUBTYPES) }
            SubtypeSettings.reloadEnabledSubtypes(latinIME)
            if (languages == 2) {
                SubtypeSettings.addEnabledSubtype(prefs, SubtypeSettings.getResourceSubtypesForLocale(Locale.US).first())
                SubtypeSettings.addEnabledSubtype(prefs, SubtypeSettings.getResourceSubtypesForLocale(Locale.GERMAN).first())
            }
            val switcher = KeyboardSwitcher.getInstance()
            switcher.onCreateInputView(latinIME, true)
            switcher.reloadMainKeyboard()
            val view = switcher.mainKeyboardView!!
            view.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(900, MeasureSpec.EXACTLY))
            view.layout(0, 1400, 1080, 2300)
            val kb = view.keyboard!!
            out.append("languages=$languages page=alpha height=${kb.mOccupiedHeight} width=${kb.mOccupiedWidth}\n")
            for (key in kb.sortedKeys) out.append("  code=${key.code} label=${key.label} x=${key.x} y=${key.y} w=${key.width} h=${key.height}\n")
        }
        return out.toString()
    }

    private fun golden(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    /**
     * Same phone as the goldens (411dp, xxhdpi). Against 1.0.16 every key, the check included, is
     * where it was, except the period (1.0.17 gave it a bigger face; 1.0.19 kept it). Against 1.0.19
     * every key is where it was, except the check, which gets back the height the globe took.
     */
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    @Test fun everyKeyMatches1016AndTheCheckIsItsFull1016Size() {
        val now = geometry().lines()
        val v16 = golden("key-geometry-1.0.16.txt").lines()
        val v19 = golden("key-geometry-1.0.19.txt").lines()
        val globe = "code=${KeyCode.LANGUAGE_SWITCH} "
        val period = "code=${Constants.CODE_PERIOD} "
        val check = "code=${Constants.CODE_ENTER} "
        assertEquals(v16.filterNot { globe in it || period in it }, now.filterNot { period in it }, "every key but the period, against 1.0.16")
        assertEquals(v19.filterNot { globe in it || check in it }, now.filterNot { check in it }, "every key but the check, against 1.0.19")
        assertEquals(v16.filter { check in it }, now.filter { check in it }, "the check, against 1.0.16")
    }

    /** 1.0.17 added a 48dp strip under the space row: every row moved up and taps landed a row low. */
    @Test fun theGlobeDoesNotMoveAnyRow() {
        enableEnglishAndGerman()
        fun rows(): Pair<Int, List<Pair<Int, Int>>> {
            val kb = showKeyboard().keyboard!!
            return kb.mOccupiedHeight to kb.sortedKeys.filter { !it.isSpacer && it.code != KeyCode.LANGUAGE_SWITCH && it.code != Constants.CODE_ENTER }
                .map { it.code to it.y }
        }
        setGlobe(false)
        val off = rows()
        setGlobe(true)
        val on = rows()
        assertEquals(off.first, on.first, "keyboard height")
        assertEquals(off.second, on.second, "every key's row")
    }

    private fun bottomRowWidthsDp(): List<Pair<Int, Float>> {
        val keyboard = showKeyboard().keyboard!!
        val space = keyboard.getKey(Constants.CODE_SPACE)!!
        val density = latinIME.resources.displayMetrics.density
        return keyboard.sortedKeys.filter { it.y == space.y && !it.isSpacer }.sortedBy { it.x }.map { it.code to it.width / density }
    }

    @Test fun theSpaceRowIsTheSameWithAndWithoutTheGlobe() {
        for (languages in listOf(1, 2)) {
            if (languages == 2) enableEnglishAndGerman() else {
                latinIME.prefs().edit { remove(Settings.PREF_ENABLED_SUBTYPES) }
                SubtypeSettings.reloadEnabledSubtypes(latinIME)
                SubtypeSettings.addEnabledSubtype(latinIME.prefs(), SubtypeSettings.getResourceSubtypesForLocale(Locale.US).first())
            }
            setGlobe(false)
            val off = bottomRowWidthsDp()
            setGlobe(true)
            val on = bottomRowWidthsDp()
            assertEquals(off, on, "space row with $languages language(s)")
            assertEquals(listOf(KeyCode.SYMBOL_ALPHA, Constants.CODE_SPACE, Constants.CODE_PERIOD), on.dropLast(1).map { it.first }, "period keeps its slot")
            val space = on.first { it.first == Constants.CODE_SPACE }.second
            assertTrue(space >= 185f, "space bar keeps its full width: ${space}dp")
        }
    }

    @Test fun everyKeyAnswersWhereItIsDrawnAndNothingOverlapsTheSpaceBar() {
        enableEnglishAndGerman()
        for (globeOn in listOf(false, true)) {
            setGlobe(globeOn)
            val view = showKeyboard()
            val keyboard = view.keyboard!!
            val space = keyboard.getKey(Constants.CODE_SPACE)!!
            val keys = keyboard.sortedKeys.filter { !it.isSpacer }
            assertTrue(keys.none { it.code == KeyCode.LANGUAGE_SWITCH }, "no globe in the keyboard")
            for (key in keys) {
                if (key === space) continue
                val overlapsX = key.x < space.x + space.width && space.x < key.x + key.width
                val overlapsY = key.y < space.y + space.height && space.y < key.y + key.height
                assertTrue(!(overlapsX && overlapsY), "globe=$globeOn: ${key.code} overlaps the space bar")
            }
            for (key in keys) {
                for (fx in if (key.code == Constants.CODE_PERIOD) listOf(0.55f, 0.8f) else listOf(0.2f, 0.5f, 0.8f)) for (fy in listOf(0.2f, 0.5f, 0.8f)) {
                    val x = key.x + (key.width * fx).toInt()
                    val y = key.y + (key.height * fy).toInt()
                    val hit = view.detectHitKey(x + view.paddingLeft, y + view.paddingTop)
                    assertEquals(key.code, hit?.code, "globe=$globeOn: tap at ($x,$y) drawn on ${key.code}")
                }
            }
        }
    }

    @Test fun tapGoesToTheNextLanguageAndTheSpaceBarNamesItBriefly() {
        enableEnglishAndGerman()
        val view = showKeyboard()
        val before = view.keyboard!!.mId.subtype.locale
        assertNull(view.flashedLanguage(), "nothing shown before a switch")
        latinIME.mKeyboardActionListener.onCodeInput(KeyCode.LANGUAGE_SWITCH, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
        val after = view.keyboard!!.mId.subtype
        assertTrue(after.locale != before, "language did not change from $before")
        assertEquals(after.middleDisplayName, view.flashedLanguage())
        ShadowLooper.idleMainLooper(SpaceBarLabel.LANGUAGE_FLASH_MS + 100, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertNull(view.flashedLanguage(), "the name goes away again")
        latinIME.mKeyboardActionListener.onCodeInput(KeyCode.LANGUAGE_SWITCH, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
        assertEquals(before, view.keyboard!!.mId.subtype.locale, "and back")
    }

    @Test fun spaceBarFallsBackWhenTheNameDoesNotFit() {
        assertEquals("German", SpaceBarLabel.pick(listOf("German", "DE", "space")) { true })
        assertEquals("DE", SpaceBarLabel.pick(listOf("Deutsch (Schweiz)", "DE", "space")) { it.length <= 6 })
        assertNull(SpaceBarLabel.pick(listOf("Deutsch", "", null)) { false })
    }
}
