// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import kotlin.test.Test
import kotlin.test.assertEquals

class DictationLanguageTest {
    private fun resolve(choice: String, keyboard: String? = "en", pack: Boolean = true, premium: Boolean = true) =
        DictationLanguage.resolve(choice, keyboard, pack, premium)

    @Test fun englishNeedsNothing() {
        assertEquals("en", resolve("en", pack = false, premium = false))
        assertEquals("en", resolve(DictationLanguage.KEYBOARD, "en", pack = false, premium = false))
    }

    @Test fun followsTheGlobeLanguage() {
        assertEquals("id", resolve(DictationLanguage.KEYBOARD, "in"))
        assertEquals("de", resolve(DictationLanguage.KEYBOARD, "de"))
        // a keyboard language whisper does not know dictates English
        assertEquals("en", resolve(DictationLanguage.KEYBOARD, "zz"))
        assertEquals("en", resolve(DictationLanguage.KEYBOARD, null))
    }

    @Test fun aFixedLanguageOrAutoNeedsThePack() {
        assertEquals("es", resolve("es"))
        assertEquals("auto", resolve("auto"))
        assertEquals("en", resolve("es", pack = false))
        assertEquals("en", resolve("auto", pack = false))
        assertEquals("en", resolve("garbage"))
    }
}
