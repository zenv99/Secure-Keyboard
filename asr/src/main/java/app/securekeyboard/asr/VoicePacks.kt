// SPDX-License-Identifier: GPL-3.0-only
package app.securekeyboard.asr

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** A downloadable voice model. Its fingerprint is compiled into the APK; nothing else is accepted. */
data class VoicePack(
    val id: String,
    val fileName: String,
    val sha256: String,
    val bytes: Long,
    val url: String,
)

/**
 * Voice packs for dictation in languages other than English. The keyboard has no internet
 * permission: the user downloads a pack in the browser and picks the file with the system file
 * picker. The file is copied into app-private storage only if its SHA-256 matches a pack listed
 * here. English always uses the model built into the APK.
 */
object VoicePacks {
    const val RELEASE_TAG = "voice-packs-test-1"
    const val RELEASE_PAGE = "https://github.com/zenv99/Secure-Keyboard/releases/tag/$RELEASE_TAG"

    /** whisper.cpp ggml-base-q5_1.bin (multilingual base, same quantization as the English model). */
    val MULTILINGUAL = VoicePack(
        id = "multilingual-base",
        fileName = "multilingual-base.skvoice",
        sha256 = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898",
        bytes = 59_707_625L,
        url = "https://github.com/zenv99/Secure-Keyboard/releases/download/$RELEASE_TAG/multilingual-base.skvoice",
    )

    val KNOWN: List<VoicePack> = listOf(MULTILINGUAL)

    /** Kept free beyond the pack itself, so importing never fills the phone. */
    const val HEADROOM_BYTES = 32L shl 20

    sealed class ImportResult {
        data class Installed(val pack: VoicePack) : ImportResult()
        /** Not one of the packs this app knows: wrong file, damaged or changed download. */
        object NotAVoicePack : ImportResult()
        data class LowStorage(val neededBytes: Long, val freeBytes: Long) : ImportResult()
        object Failed : ImportResult()
    }

    fun dir(context: Context) = File(context.filesDir, "voicepacks")

    fun installed(context: Context): List<VoicePack> = installed(dir(context))

    fun installed(dir: File, known: List<VoicePack> = KNOWN): List<VoicePack> = known.filter { isInstalled(dir, it) }

    fun isInstalled(dir: File, pack: VoicePack): Boolean {
        val model = modelFile(dir, pack)
        val marker = markerFile(dir, pack)
        return model.isFile && model.length() == pack.bytes && marker.isFile && marker.readText().trim() == pack.sha256
    }

    /** The model to use for [language], or null for English (the built-in model). Null too when no pack is installed. */
    fun modelFor(context: Context, language: String): File? {
        if (language == "en") return null
        return installed(context).firstOrNull()?.let { modelFile(dir(context), it) }
    }

    fun neededBytes(): Long = KNOWN.maxOf { it.bytes } + HEADROOM_BYTES

    /**
     * Copies [input] into [dir] while hashing it. The file is kept only if its SHA-256 matches a
     * known pack. [freeBytes] is the free space where [dir] lives. Blocking: call off the main thread.
     */
    fun import(dir: File, input: InputStream, freeBytes: Long, known: List<VoicePack> = KNOWN): ImportResult {
        val needed = known.maxOf { it.bytes } + HEADROOM_BYTES
        if (freeBytes < needed) return ImportResult.LowStorage(needed, freeBytes)
        if (!dir.isDirectory && !dir.mkdirs()) return ImportResult.Failed
        val tmp = File(dir, "import.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        val limit = known.maxOf { it.bytes }
        var total = 0L
        try {
            input.use { source ->
                tmp.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        // Larger than any pack: not ours. Stop before filling storage.
                        if (total > limit) {
                            tmp.delete()
                            return ImportResult.NotAVoicePack
                        }
                        digest.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                    }
                }
            }
        } catch (_: IOException) {
            tmp.delete()
            val free = dir.usableSpace
            return if (free < needed) ImportResult.LowStorage(needed, free) else ImportResult.Failed
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        val pack = known.firstOrNull { it.sha256 == actual && it.bytes == total }
        if (pack == null) {
            tmp.delete()
            return ImportResult.NotAVoicePack
        }
        val model = modelFile(dir, pack)
        model.delete()
        if (!tmp.renameTo(model)) {
            tmp.delete()
            return ImportResult.Failed
        }
        markerFile(dir, pack).writeText(pack.sha256)
        return ImportResult.Installed(pack)
    }

    fun remove(dir: File, pack: VoicePack) {
        markerFile(dir, pack).delete()
        modelFile(dir, pack).delete()
    }

    fun modelFile(dir: File, pack: VoicePack) = File(dir, pack.id + ".bin")
    private fun markerFile(dir: File, pack: VoicePack) = File(dir, pack.id + ".sha256")
}
