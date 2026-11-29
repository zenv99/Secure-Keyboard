// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContextGuardTest {
    private fun keeps(before: String, typed: String, separator: String? = " ") =
        ContextGuard.keepsAsTyped(before + typed, typed, separator)

    @Test fun afterASchemeNothingIsCorrected() {
        assertTrue(keeps("https://", "gihtub"))
        assertTrue(keeps("see https://github.com/", "zenv"))
        assertTrue(keeps("ftp://files.", "exmaple"))
        assertTrue(keeps("open myapp://", "settigns"))
        assertTrue(keeps("", "https", ":"))
        assertTrue(keeps("see ", "mailto", ":"))
        assertFalse(keeps("", "https", " "))
        assertFalse(keeps("Note: ", "teh", ":"))
    }

    @Test fun webAddresses() {
        assertTrue(keeps("", "www.exmaple"))
        assertTrue(keeps("go to example.", "cmo"))
        assertTrue(keeps("visit www.", "gogle"))
    }

    @Test fun emails() {
        assertTrue(keeps("write to zen@", "archonaerospace"))
        assertTrue(keeps("write to ", "zne", "@"))
        assertTrue(keeps("", "mail@exmaple"))
    }

    @Test fun filePaths() {
        assertTrue(keeps("/sdcard/", "Downlods"))
        assertTrue(keeps("C:\\Users\\", "documnets"))
        assertTrue(keeps("~/", "notse"))
        assertTrue(keeps("open ", "documnets", "/"))
    }

    @Test fun handlesAndTags() {
        assertTrue(keeps("thanks @", "zenv"))
        assertTrue(keeps("", "@zenv"))
        assertTrue(keeps("so good #", "tbt"))
        assertTrue(keeps("", "#throwbak"))
    }

    @Test fun identifiers() {
        assertTrue(keeps("call ", "getVeiw"))
        assertTrue(keeps("set ", "myVar"))
        assertTrue(keeps("", "snake_csae"))
        assertTrue(keeps("3", "bruh"))
        assertTrue(keeps("h2", "testt"))
        assertFalse(keeps("3 ", "teh"))
        assertTrue(ContextGuard.isCamelCase("iPhone"))
        assertFalse(ContextGuard.isCamelCase("Hello"))
        assertFalse(ContextGuard.isCamelCase("HEllo"))
        assertFalse(ContextGuard.isCamelCase("NASA"))
    }

    @Test fun proseIsStillCorrected() {
        assertFalse(keeps("", "teh"))
        assertFalse(keeps("I think ", "teh"))
        assertFalse(keeps("It ended. ", "Teh"))
        assertFalse(keeps("wait... ", "teh"))
        assertFalse(keeps("wait...", "teh"))
        assertFalse(keeps("\"", "teh"))
        assertFalse(keeps("(", "teh"))
        assertFalse(keeps("I'm ", "hapyp", "."))
        assertFalse(keeps("say ", "Hullo"))
        assertFalse(ContextGuard.keepsAsTyped(null, "teh", null))
        assertFalse(ContextGuard.keepsAsTyped("x", "", " "))
    }
}
