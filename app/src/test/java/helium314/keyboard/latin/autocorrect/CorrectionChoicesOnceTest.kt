// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Zen (Nov 27): "it should remember what I correct". One correction is enough. */
class CorrectionChoicesOnceTest {
    @Test fun oneCorrectionIsRememberedAndSurvivesAReload() {
        val dir = Files.createTempDirectory("choices").toFile()
        CorrectionChoices.reload(dir)
        assertNull(CorrectionChoices.choice("vaby"))
        CorrectionChoices.note(dir, "vaby", "baby")
        assertEquals("baby", CorrectionChoices.choice("vaby"))
        CorrectionChoices.reload(dir) // as after an update or a restart
        assertEquals("baby", CorrectionChoices.choice("vaby"))
        // A later different choice replaces it.
        CorrectionChoices.note(dir, "vaby", "vanity")
        assertEquals("vanity", CorrectionChoices.choice("vaby"))
    }
}
