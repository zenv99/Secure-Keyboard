// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.Context
import androidx.core.app.LocaleManagerCompat
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.latin.settings.Settings
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

@Implements(LocaleManagerCompat::class)
object ShadowGermanPhone {
    @Implementation
    @JvmStatic
    fun getSystemLocales(context: Context) = LocaleListCompat.create(Locale.GERMANY)
}

@RunWith(StallGuardRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class, ShadowGermanPhone::class])
class QwertyDefaultTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.prefs()

    @Before fun clean() {
        prefs.edit { clear() }
    }

    @org.junit.After fun forgetEnabledLanguages() {
        prefs.edit { clear() }
        SubtypeSettings.init(context)
        SubtypeSettings.reloadEnabledSubtypes(context)
    }

    private fun firstEnabledLayout(): String? {
        SubtypeSettings.init(context)
        SubtypeSettings.reloadEnabledSubtypes(context)
        return SubtypeSettings.getEnabledSubtypes(true).first().mainLayoutName()
    }

    @Test fun newInstallOnAGermanPhoneStartsOnQwerty() {
        assertEquals("qwerty", firstEnabledLayout())
        assertEquals(Locale.GERMAN.language, SubtypeSettings.getEnabledSubtypes(true).first().locale().language)
        assertEquals(true, prefs.getBoolean(QwertyDefault.PREF, false))
    }

    @Test fun updateFromAnOlderVersionKeepsThePhoneLanguageLayout() {
        prefs.edit { putInt(Settings.PREF_VERSION_CODE, 4853) }
        assertEquals("qwertz+", firstEnabledLayout())
        // decided once: later starts keep it
        assertEquals("qwertz+", firstEnabledLayout())
    }

    @Test fun resetStartsOnQwertyAgain() {
        prefs.edit { putInt(Settings.PREF_VERSION_CODE, 4853) }
        assertEquals("qwertz+", firstEnabledLayout())
        prefs.edit { clear() } // what a reset of the settings leaves behind
        assertEquals("qwerty", firstEnabledLayout())
    }

    @Test fun aChosenLayoutIsKept() {
        val qwertz = SubtypeSettings.getResourceSubtypesForLocale(Locale.GERMAN)
            .first { it.mainLayoutName() == "qwertz" }
        SubtypeSettings.init(context)
        SubtypeSettings.addEnabledSubtype(prefs, qwertz)
        assertEquals("qwertz", firstEnabledLayout())
    }

    @Test fun languagesWithoutQwertyKeepTheirOwnLayout() {
        val russian = SubtypeSettings.getResourceSubtypesForLocale(Locale("ru"))
        assertEquals(russian.first(), QwertyDefault.choose(russian, true))
    }
}
