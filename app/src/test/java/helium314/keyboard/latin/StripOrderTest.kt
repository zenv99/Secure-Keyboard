// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.StripStartKey
import helium314.keyboard.latin.utils.migrateKnownPlusMenu
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.letterRowEdgeInsetPx
import helium314.keyboard.latin.utils.stripIconGapPx
import helium314.keyboard.latin.utils.packedStripKeyLayout
import helium314.keyboard.latin.utils.suggestionStripStartOrder
import helium314.keyboard.latin.utils.upgradeToolbarPrefs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class StripOrderTest {
    @Test fun stripStartsWithPlusThenEmoji() {
        assertEquals(listOf(StripStartKey.PLUS, StripStartKey.EMOJI), suggestionStripStartOrder())
    }

    @Test fun stripInsetMatchesHalfTheLetterGap() {
        assertEquals(8, letterRowEdgeInsetPx(1080, 0.015267f))
        assertEquals(16, stripIconGapPx(1080, 0.015267f))
    }

    @Test fun emojiIsPackedAgainstThePlus() {
        val params = packedStripKeyLayout(96)
        assertEquals(0f, params.weight)
        assertEquals(96, params.width)
        assertEquals(0, params.marginStart)
        assertEquals(0, params.marginEnd)
    }

    @Test fun aCustomPinnedOrderIsNotReplaced() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().prefs()
        val custom = "SETTINGS${Separators.KV}true${Separators.ENTRY}CLIPBOARD${Separators.KV}true${Separators.ENTRY}VOICE${Separators.KV}false"
        prefs.edit(commit = true) { putString(Settings.PREF_PINNED_TOOLBAR_KEYS, custom) }
        upgradeToolbarPrefs(prefs)
        migrateKnownPlusMenu(prefs)
        val stored = prefs.getString(Settings.PREF_PINNED_TOOLBAR_KEYS, "")!!
        // upgrade appends keys that were missing. The saved order stays at the front.
        assertEquals(custom, stored.split(Separators.ENTRY).take(3).joinToString(Separators.ENTRY))
    }
}
