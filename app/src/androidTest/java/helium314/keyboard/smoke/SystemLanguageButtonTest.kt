// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.content.Context
import android.os.Build
import android.view.inputmethod.InputMethodManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.locale
import helium314.keyboard.latin.utils.prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Android shows its own keyboard-switch button in the navigation bar only when it sees more than
 * one keyboard or language. With two languages on, Android must list both for this keyboard, and
 * its current language must follow ours; with one language, it must list one (no button).
 */
class SystemLanguageButtonTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext
    private val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    @After fun close() {
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    private fun systemList(): List<String> {
        val imi = imm.inputMethodList.first { it.packageName == context.packageName }
        return imm.getEnabledInputMethodSubtypeList(imi, false).map { it.locale().toLanguageTag() }
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!check() && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue(what, check())
    }

    @Test fun androidSeesOurLanguagesAndFollowsTheCurrentOne() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_MESSAGE)
        val prefs = context.prefs()
        val first = SubtypeSettings.getSelectedSubtype(prefs)
        // A fresh install runs on the system-language default with no list of its own; make it a real one.
        val addedFirst = SubtypeSettings.getEnabledSubtypes(false).isEmpty()
        if (addedFirst) instrumentation.runOnMainSync { SubtypeSettings.addEnabledSubtype(prefs, first) }
        val other = SubtypeSettings.getAllAvailableSubtypes().first { it.locale().language == "de" }
        val before = SubtypeSettings.getEnabledSubtypes(true).size
        println("LANG_BUTTON one: ours=${SubtypeSettings.getEnabledSubtypes(true).map { it.locale() }} system=${systemList()}")
        waitFor("Android lists ${systemList()}, we have $before") { systemList().size == before }
        try {
            instrumentation.runOnMainSync { SubtypeSettings.addEnabledSubtype(prefs, other) }
            waitFor("two languages: Android lists ${systemList()}") {
                systemList().size == before + 1 && "de" in systemList().map { it.substringBefore('-') } &&
                    first.locale().toLanguageTag() in systemList()
            }
            println("LANG_BUTTON two: system=${systemList()}")

            val ime = LatinIME.instanceForTest!!
            instrumentation.runOnMainSync { ime.switchToSubtype(other) }
            waitFor("Android's current language follows ours: ${imm.currentInputMethodSubtype?.locale()}") {
                imm.currentInputMethodSubtype?.hashCode() == other.hashCode()
            }
            assertEquals(other, SubtypeSettings.getSelectedSubtype(prefs))
            println("LANG_BUTTON current: ${imm.currentInputMethodSubtype?.locale()}")
            println("LANG_BUTTON dumpsys: " + device.executeShellCommand("dumpsys input_method").lines()
                .filter { "witcher" in it || "mCurrentSubtype" in it }.joinToString(" | ") { it.trim() })
            instrumentation.runOnMainSync { ime.switchToSubtype(first) }
            waitFor("back to the first language: Android has ${imm.currentInputMethodSubtype?.locale()}, list ${systemList()}") { imm.currentInputMethodSubtype?.hashCode() == first.hashCode() }
        } finally {
            instrumentation.runOnMainSync { SubtypeSettings.removeEnabledSubtype(context, other) }
        }
        waitFor("one language again: Android lists ${systemList()}") { systemList().size == before }
        if (addedFirst) instrumentation.runOnMainSync { SubtypeSettings.removeEnabledSubtype(context, first) }
    }
}
