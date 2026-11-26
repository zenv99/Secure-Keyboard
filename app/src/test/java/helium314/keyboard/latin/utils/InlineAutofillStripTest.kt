// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.latin.R
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(StallGuardRunner::class)
@Config(application = android.app.Application::class)
class InlineAutofillStripTest {
    @Test fun stripDoesNotShowChipsUntilThePlusItemOpensThem() {
        assertFalse(showInlineAutofillInStripByDefault())
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(
            "No autofill suggestions for this field",
            context.getString(R.string.autofill_none),
        )
        assertEquals(context.getString(R.string.autofill_none), inlineAutofillEmptyMessage(context, 0))
        assertNull(inlineAutofillEmptyMessage(context, 2))
        assertTrue(ToolbarKey.AUTOFILL in standardPlusMenu)
        assertTrue(ToolbarKey.AUTOFILL in enabledToolbarKeys(defaultToolbarPref))
    }

    @Test fun anUnmodifiedPlusMenuGainsAutofillAndACustomMenuDoesNot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val plain = context.getSharedPreferences("plain-plus", Context.MODE_PRIVATE)
        plain.edit().clear().commit()
        save(plain, plusMenuBeforeAutofill())
        ensureAutofillOnUnmodifiedPlusMenu(plain)
        assertEquals(standardPlusMenu, getEnabledToolbarKeys(plain))

        val custom = context.getSharedPreferences("custom-plus", Context.MODE_PRIVATE)
        custom.edit().clear().commit()
        val own = listOf(ToolbarKey.EMOJI, ToolbarKey.SETTINGS)
        save(custom, own)
        ensureAutofillOnUnmodifiedPlusMenu(custom)
        assertEquals(own, getEnabledToolbarKeys(custom))
        assertFalse(ToolbarKey.AUTOFILL in getEnabledToolbarKeys(custom))
    }

    private fun save(prefs: android.content.SharedPreferences, enabled: List<ToolbarKey>) {
        val on = enabled.toSet()
        val others = ToolbarKey.entries.filterNot { it in on || it == ToolbarKey.CLOSE_HISTORY }
        val entry = helium314.keyboard.latin.common.Constants.Separators.ENTRY
        val kv = helium314.keyboard.latin.common.Constants.Separators.KV
        val value = enabled.joinToString(entry) { it.name + kv + true } + entry +
            others.joinToString(entry) { it.name + kv + false }
        prefs.edit().putString(helium314.keyboard.latin.settings.Settings.PREF_TOOLBAR_KEYS, value).commit()
    }
}
