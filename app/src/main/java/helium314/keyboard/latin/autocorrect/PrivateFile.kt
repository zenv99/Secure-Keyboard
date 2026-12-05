// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Text files the keyboard learns from the user are stored encrypted (AES-256-GCM). The key is
 * created inside the Android Keystore, which keeps it in the phone's secure hardware where the
 * device has it, and it cannot be exported. A copy of the file alone is unreadable.
 * Older plain files are still read, and are encrypted the next time they are written.
 * Where no Keystore exists (unit tests on a computer) the text is written plain.
 */
object PrivateFile {
    private const val ALIAS = "securekeyboard_learned_v1"
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte())

    private fun key(): SecretKey? = try {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey) ?: run {
            val spec = android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply { init(spec) }.generateKey()
        }
    } catch (_: Throwable) {
        null
    }

    /** The text in [file], or null when it is missing or cannot be read. */
    @JvmStatic
    fun read(file: File): String? {
        if (!file.isFile) return null
        return try {
            val bytes = file.readBytes()
            if (bytes.size > MAGIC.size + 12 && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
                val secret = key() ?: return null
                val iv = bytes.copyOfRange(MAGIC.size, MAGIC.size + 12)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, iv))
                String(cipher.doFinal(bytes, MAGIC.size + 12, bytes.size - MAGIC.size - 12), Charsets.UTF_8)
            } else {
                String(bytes, Charsets.UTF_8)
            }
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    fun readLines(file: File): List<String> = read(file)?.lines().orEmpty()

    /** Writes [text] to [file] through a temporary file, encrypted when a Keystore is there. */
    @JvmStatic
    fun write(file: File, text: String) {
        try {
            val secret = key()
            val out = if (secret == null) {
                text.toByteArray(Charsets.UTF_8)
            } else {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, secret)
                MAGIC + cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
            }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(out)
            if (!tmp.renameTo(file)) {
                file.writeBytes(out)
                tmp.delete()
            }
        } catch (_: Throwable) {
            // Best effort: a failed write only loses the latest counts.
        }
    }
}
