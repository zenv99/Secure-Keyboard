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

    @Test fun globeSitsInTheBottomRightCornerUnderTheCheck() {
        enableEnglishAndGerman()
        val keyboard = showKeyboard().keyboard!!
        val globe = assertNotNull(keyboard.getKey(KeyCode.LANGUAGE_SWITCH), "no globe key")
        val space = keyboard.getKey(Constants.CODE_SPACE)!!
        val bottomRow = keyboard.sortedKeys.filter { it.y == space.y && !it.isSpacer }.sortedBy { it.x }
        val action = bottomRow.last()
        assertTrue(bottomRow.none { it.code == KeyCode.LANGUAGE_SWITCH }, "globe is not in the space row: ${bottomRow.map { it.code }}")
        assertTrue(globe.y >= action.y + action.height, "globe is under the check")
        assertEquals(action.x, globe.x, "globe lines up with the check")
        assertEquals(action.width, globe.width, "globe is as wide as the check")
        assertTrue(keyboard.sortedKeys.none { it !== globe && !it.isSpacer && it.y >= globe.y + globe.height }, "nothing below the globe")
        assertTrue(keyboard.sortedKeys.none { it !== globe && !it.isSpacer && it.x < globe.x + globe.width && globe.x < it.x + it.width &&
            it.y < globe.y + globe.height && globe.y < it.y + it.height }, "nothing overlaps the globe")
        assertTrue(globe.y + globe.height <= space.y + space.height + space.verticalGap, "globe stays inside the space row's height")
        assertTrue(action.height > globe.height, "the check keeps the bigger part of the slot")
        assertTrue(globe.isLongPressEnabled, "long-press opens the language list")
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
        assertNotNull(showKeyboard().keyboard!!.getKey(KeyCode.LANGUAGE_SWITCH))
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
            assertNotNull(showKeyboard().keyboard!!.getKey(KeyCode.LANGUAGE_SWITCH), "globe shows with $languages language(s) when on")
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
            assertEquals(globeOn, keys.any { it.code == KeyCode.LANGUAGE_SWITCH }, "globe shown only when on")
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

    @Test fun withTwoLanguagesTheGlobeShows() {
        enableEnglishAndGerman()
        Settings.getInstance().loadSettings(latinIME)
        assertTrue(showKeyboard().keyboard!!.getKey(KeyCode.LANGUAGE_SWITCH) != null)
    }

    @Test fun globeIsReadAsSwitchLanguage() {
        enableEnglishAndGerman()
        val view = showKeyboard()
        val keyboard = view.keyboard!!
        val globe = keyboard.getKey(KeyCode.LANGUAGE_SWITCH)!!
        val description = KeyCodeDescriptionMapper.instance.getDescriptionForKey(latinIME, keyboard, globe, false)
        assertEquals("Switch language", description)
    }

    @Test fun globeCanBeTurnedOff() {
        enableEnglishAndGerman()
        latinIME.prefs().edit { putBoolean(Settings.PREF_SHOW_LANGUAGE_SWITCH_KEY, false) }
        val keyboard = showKeyboard().keyboard!!
        assertNull(keyboard.getKey(KeyCode.LANGUAGE_SWITCH))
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
