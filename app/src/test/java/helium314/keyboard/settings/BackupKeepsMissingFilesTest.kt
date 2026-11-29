// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class BackupKeepsMissingFilesTest {
    @Test fun anOldBackupWithoutShortcutsKeepsThePhonesShortcuts() {
        val previous = Files.createTempDirectory("files2").toFile()
        val restored = Files.createTempDirectory("files").toFile()
        File(previous, "text_replacements.txt").writeText("v1\nomw\tOn my way!\n")
        File(previous, "learned_words.txt").writeText("phone copy")
        File(previous, "dicts/en").mkdirs()
        File(previous, "dicts/en/x.user.dict").writeText("dict")
        // The backup (1.0.7) has learned words but no shortcuts.
        File(restored, "learned_words.txt").writeText("backup copy")

        val kept = SettingsBackup.keepFilesMissingFromBackup(previous, restored).sorted()

        assertEquals(listOf("dicts/en/x.user.dict", "text_replacements.txt"), kept)
        assertEquals("v1\nomw\tOn my way!\n", File(restored, "text_replacements.txt").readText())
        // A file the backup has is the backup's.
        assertEquals("backup copy", File(restored, "learned_words.txt").readText())
        assertEquals("dict", File(restored, "dicts/en/x.user.dict").readText())
    }

    @Test fun nothingToKeepWhenThereWasNoFolder() {
        val restored = Files.createTempDirectory("files").toFile()
        assertEquals(emptyList(), SettingsBackup.keepFilesMissingFromBackup(File(restored, "missing"), restored))
    }
}
