// SPDX-License-Identifier: GPL-3.0-only
package app.securekeyboard.asr

import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoicePacksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val content = ByteArray(300_000) { (it * 31 + 7).toByte() }
    private val pack = VoicePack("test-pack", "test.skvoice", sha(content), content.size.toLong(), "https://example.invalid/test.skvoice")
    private val known = listOf(pack)
    private val plenty = 10L shl 30

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun leftovers(dir: File) = dir.listFiles()?.map { it.name }?.sorted().orEmpty()

    @Test fun aGoodPackImports() {
        val dir = tmp.newFolder("packs")
        val result = VoicePacks.import(dir, ByteArrayInputStream(content), plenty, known)
        assertEquals(VoicePacks.ImportResult.Installed(pack), result)
        assertTrue(VoicePacks.isInstalled(dir, pack))
        assertEquals(listOf(pack), VoicePacks.installed(dir, known))
        assertTrue(VoicePacks.modelFile(dir, pack).readBytes().contentEquals(content))
        assertFalse(File(dir, "import.tmp").exists())
    }

    @Test fun aTamperedPackIsRejectedAndNothingIsKept() {
        val dir = tmp.newFolder("packs")
        val tampered = content.copyOf().also { it[123_456] = (it[123_456] + 1).toByte() }
        assertEquals(VoicePacks.ImportResult.NotAVoicePack, VoicePacks.import(dir, ByteArrayInputStream(tampered), plenty, known))
        assertEquals(emptyList(), leftovers(dir))
        assertTrue(VoicePacks.installed(dir, known).isEmpty())
    }

    @Test fun aTruncatedOrOversizedFileIsRejected() {
        val dir = tmp.newFolder("packs")
        assertEquals(VoicePacks.ImportResult.NotAVoicePack,
            VoicePacks.import(dir, ByteArrayInputStream(content.copyOf(1000)), plenty, known))
        assertEquals(VoicePacks.ImportResult.NotAVoicePack,
            VoicePacks.import(dir, ByteArrayInputStream(content + ByteArray(10)), plenty, known))
        assertEquals(emptyList(), leftovers(dir))
    }

    @Test fun lowStorageIsReportedBeforeCopying() {
        val dir = tmp.newFolder("packs")
        val free = content.size.toLong() // the pack fits, but not with the headroom
        val result = VoicePacks.import(dir, ByteArrayInputStream(content), free, known)
        assertIs<VoicePacks.ImportResult.LowStorage>(result)
        assertEquals(content.size + VoicePacks.HEADROOM_BYTES, result.neededBytes)
        assertEquals(emptyList(), leftovers(dir))
    }

    @Test fun aDamagedInstallIsNotUsedAndRemoveDeletesIt() {
        val dir = tmp.newFolder("packs")
        VoicePacks.import(dir, ByteArrayInputStream(content), plenty, known)
        VoicePacks.modelFile(dir, pack).appendBytes(byteArrayOf(1))
        assertFalse(VoicePacks.isInstalled(dir, pack))
        VoicePacks.remove(dir, pack)
        assertEquals(emptyList(), leftovers(dir))
    }

    @Test fun theRealMultilingualPackMatchesItsPin() {
        val file = File("/workspace/sk-ac-work/voicepack/ggml-base-q5_1.bin")
        assumeTrue("multilingual model not on this machine", file.isFile)
        val dir = tmp.newFolder("packs")
        val result = VoicePacks.import(dir, file.inputStream(), plenty)
        assertEquals(VoicePacks.ImportResult.Installed(VoicePacks.MULTILINGUAL), result)
    }

    @Test fun languagesAreSanitizedForWhisper() {
        assertEquals("en", DictationLanguages.sanitize(null))
        assertEquals("en", DictationLanguages.sanitize("xx"))
        assertEquals("en", DictationLanguages.sanitize("en\u0000--"))
        assertEquals("id", DictationLanguages.sanitize("ID"))
        assertEquals("auto", DictationLanguages.sanitize("auto"))
        assertEquals("id", DictationLanguages.forLocaleLanguage("in"))
        assertNull(DictationLanguages.forLocaleLanguage("zz"))
        assertTrue(DictationLanguages.FEATURED.all { it in DictationLanguages.WHISPER })
    }
}
