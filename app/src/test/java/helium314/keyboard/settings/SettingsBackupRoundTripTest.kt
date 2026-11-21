// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsBackupRoundTripTest {
    @Test fun exportWipeImportRestoresLearnedDataSettingsAndShortcuts() {
        val root = Files.createTempDirectory("backup-round").toFile()
        val history = file(root, "UserHistoryDictionary.en-US.dict", "HISTORY-KEEP")
        val personal = file(root, "userunigram.en-US.dict", "PERSONAL-KEEP")
        val addon = file(root, "dicts/en_US/names.user.dict", "ADDON-KEEP")
        val shortcuts = file(root, "text_replacements.txt", "v1\nomw\tOn my way\n")
        val accepted = file(root, "accepted_typed_words.txt", "zqkeep")
        val learned = file(root, "learned_words.txt", "zqkeep\t2")
        val bigrams = file(root, "learned_bigrams.txt", "zqkeep\tword")
        val oldHistory = file(root, "UserHistoryDictionary.en_US/UserHistoryDictionary.en_US.body", "OLD-HISTORY")
        file(root, "dicts/en_US/main.dict", "ASSET-DICT")
        file(root, "password_field_dump.txt", "secret-word")

        val prefs = mapOf<String?, Any?>(
            "toolbar_keys" to "EMOJI:true|TEXT_REPLACEMENT:true|SETTINGS:true",
            "auto_correction" to true,
            "account_password" to "should-not-export",
        )
        val words = listOf(
            SettingsBackup.PersonalWord("Shopee", "shop", 250, "en_US"),
            SettingsBackup.PersonalWord("zqname", "", 200, ""),
        )
        val zip = ByteArrayOutputStream()
        SettingsBackup.writeZip(zip, SettingsBackup.filesToSave(root), prefs, emptyMap(), words)

        root.deleteRecursively()
        assertFalse(history.exists())
        val restored = SettingsBackup.readZip(ByteArrayInputStream(zip.toByteArray()))
        val back = Files.createTempDirectory("backup-back").toFile()
        assertTrue(SettingsBackup.restoreFiles(back, restored.files))

        assertEquals("HISTORY-KEEP", text(back, "UserHistoryDictionary.en-US.dict"))
        assertEquals("PERSONAL-KEEP", text(back, "userunigram.en-US.dict"))
        assertEquals("ADDON-KEEP", text(back, "dicts/en_US/names.user.dict"))
        assertEquals("v1\nomw\tOn my way\n", text(back, "text_replacements.txt"))
        assertEquals("zqkeep", text(back, "accepted_typed_words.txt"))
        assertEquals("zqkeep\t2", text(back, "learned_words.txt"))
        assertEquals("zqkeep\tword", text(back, "learned_bigrams.txt"))
        assertEquals("OLD-HISTORY", text(back, "UserHistoryDictionary.en_US/UserHistoryDictionary.en_US.body"))
        assertFalse(File(back, "dicts/en_US/main.dict").exists())
        assertFalse(File(back, "password_field_dump.txt").exists())
        assertEquals("EMOJI:true|TEXT_REPLACEMENT:true|SETTINGS:true", restored.preferences.strings["toolbar_keys"])
        assertEquals(true, restored.preferences.booleans["auto_correction"])
        assertNull(restored.preferences.strings["account_password"])
        assertEquals(words, restored.personalWords)
        assertTrue(restored.hadPersonalWords)
        assertFalse(zip.toByteArray().decodeToString().contains("should-not-export"))
        assertFalse(zip.toByteArray().decodeToString().contains("secret-word"))
        // The files we created are the ones the wiped directory no longer has.
        assertFalse(personal.exists())
        assertFalse(shortcuts.exists())
        assertFalse(accepted.exists())
        assertFalse(learned.exists())
        assertFalse(bigrams.exists())
        assertFalse(addon.exists())
        assertFalse(oldHistory.exists())
    }

    @Test fun aHostileZipEntryIsNotRestored() {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use {
            it.putNextEntry(ZipEntry("../secrets.txt"))
            it.write("nope".toByteArray())
            it.closeEntry()
            it.putNextEntry(ZipEntry("text_replacements.txt"))
            it.write("v1\nomw\tOn my way\n".toByteArray())
            it.closeEntry()
        }
        val restored = SettingsBackup.readZip(ByteArrayInputStream(zip.toByteArray()))
        assertEquals(setOf("text_replacements.txt"), restored.files.keys)
        val root = Files.createTempDirectory("backup-hostile").toFile()
        assertTrue(SettingsBackup.restoreFiles(root, restored.files))
        assertFalse(File(root.parentFile, "secrets.txt").exists())
        assertTrue(File(root, "text_replacements.txt").isFile)
    }

    private fun file(root: File, relative: String, contents: String): File {
        val target = File(root, relative)
        target.parentFile?.mkdirs()
        target.writeText(contents)
        return target
    }

    private fun text(root: File, relative: String) = File(root, relative).readText()
}
