// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * What Settings > Advanced > backup and restore puts in the zip the user chooses.
 * The file stays on the phone. Android's own backup stays off, and nothing here
 * is uploaded. Words from password fields are never learned, and a preference
 * whose name looks like a password is left out of the file.
 */
object SettingsBackup {
    const val PREFS_ENTRY = "preferences.json"
    const val PROTECTED_PREFS_ENTRY = "protected_preferences.json"
    const val PERSONAL_DICTIONARY_ENTRY = "personal_dictionary.txt"
    const val PROTECTED_PREFIX = "unprotected/"

    data class PersonalWord(
        val word: String,
        val shortcut: String = "",
        val frequency: Int = 250,
        val locale: String = "",
    )

    data class Prefs(
        val booleans: Map<String, Boolean> = emptyMap(),
        val ints: Map<String, Int> = emptyMap(),
        val longs: Map<String, Long> = emptyMap(),
        val floats: Map<String, Float> = emptyMap(),
        val strings: Map<String, String> = emptyMap(),
        val stringSets: Map<String, Set<String>> = emptyMap(),
    ) {
        fun isEmpty(): Boolean =
            booleans.isEmpty() && ints.isEmpty() && longs.isEmpty() && floats.isEmpty()
                && strings.isEmpty() && stringSets.isEmpty()
    }

    /** Relative paths the zip may contain. Asset dictionaries and password files are not among them. */
    fun includeFile(relativePath: String): Boolean {
        val path = relativePath.replace('\\', '/').trim('/').trimStart('/')
        if (path.isEmpty() || path.contains("..") || path.indexOf('\u0000') >= 0) return false
        if (path.lowercase().contains("password")) return false
        return FILE_PATTERNS.any { it.matches(path) }
    }

    fun filesToSave(root: File, zipPrefix: String = ""): List<Pair<String, File>> {
        if (!root.isDirectory) return emptyList()
        val rootPath = root.path + File.separator
        val out = ArrayList<Pair<String, File>>()
        root.walk().forEach { file ->
            if (!file.isFile) return@forEach
            val relative = file.path.removePrefix(rootPath).replace('\\', '/')
            if (!includeFile(relative)) return@forEach
            out.add(zipPrefix + relative to file)
        }
        return out
    }

    fun isSensitivePref(key: String): Boolean {
        val name = key.lowercase()
        return name.contains("password") || name.contains("credential") || name.contains("secret")
    }

    fun encodePrefs(settings: Map<String?, Any?>): String {
        val kept = settings.filterKeys { it is String && !isSensitivePref(it) }
        val booleans = kept.filterValues { it is Boolean }.mapKeys { it.key as String }.mapValues { it.value as Boolean }
        val ints = kept.filterValues { it is Int }.mapKeys { it.key as String }.mapValues { it.value as Int }
        val longs = kept.filterValues { it is Long }.mapKeys { it.key as String }.mapValues { it.value as Long }
        val floats = kept.filterValues { it is Float }.mapKeys { it.key as String }.mapValues { it.value as Float }
        val strings = kept.filterValues { it is String }.mapKeys { it.key as String }.mapValues { it.value as String }
        val stringSets = kept.filterValues { it is Set<*> }.mapKeys { it.key as String }.mapValues {
            (it.value as Set<*>).filterIsInstance<String>().toSet()
        }
        return buildString {
            append("boolean settings\n")
            append(Json.encodeToString(booleans))
            append("\nint settings\n")
            append(Json.encodeToString(ints))
            append("\nlong settings\n")
            append(Json.encodeToString(longs))
            append("\nfloat settings\n")
            append(Json.encodeToString(floats))
            append("\nstring settings\n")
            append(Json.encodeToString(strings))
            append("\nstring set settings\n")
            append(Json.encodeToString(stringSets))
        }
    }

    fun decodePrefs(text: String): Prefs {
        val lines = text.split('\n')
        val i = lines.iterator()
        var booleans = emptyMap<String, Boolean>()
        var ints = emptyMap<String, Int>()
        var longs = emptyMap<String, Long>()
        var floats = emptyMap<String, Float>()
        var strings = emptyMap<String, String>()
        var stringSets = emptyMap<String, Set<String>>()
        while (i.hasNext()) {
            when (i.next()) {
                "boolean settings" -> if (i.hasNext()) booleans = Json.decodeFromString(i.next())
                "int settings" -> if (i.hasNext()) ints = Json.decodeFromString(i.next())
                "long settings" -> if (i.hasNext()) longs = Json.decodeFromString(i.next())
                "float settings" -> if (i.hasNext()) floats = Json.decodeFromString(i.next())
                "string settings" -> if (i.hasNext()) strings = Json.decodeFromString(i.next())
                "string set settings" -> if (i.hasNext()) stringSets = Json.decodeFromString(i.next())
            }
        }
        return Prefs(
            booleans.filterKeys { !isSensitivePref(it) },
            ints.filterKeys { !isSensitivePref(it) },
            longs.filterKeys { !isSensitivePref(it) },
            floats.filterKeys { !isSensitivePref(it) },
            strings.filterKeys { !isSensitivePref(it) },
            stringSets.filterKeys { !isSensitivePref(it) },
        )
    }

    fun encodePersonalWords(words: List<PersonalWord>): String {
        val out = StringBuilder("v1\n")
        for (word in words) {
            out.append(escape(word.word)).append('\t')
                .append(escape(word.shortcut)).append('\t')
                .append(word.frequency).append('\t')
                .append(escape(word.locale)).append('\n')
        }
        return out.toString()
    }

    fun decodePersonalWords(raw: String): List<PersonalWord> {
        val lines = raw.split('\n')
        if (lines.firstOrNull()?.trim() != "v1") return emptyList()
        val result = ArrayList<PersonalWord>()
        for (line in lines.drop(1)) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size < 4) continue
            val word = unescape(parts[0])
            if (word.isEmpty()) continue
            result.add(PersonalWord(word, unescape(parts[1]), parts[2].toIntOrNull() ?: 250, unescape(parts[3])))
        }
        return result
    }

    fun writeZip(
        out: OutputStream,
        files: List<Pair<String, File>>,
        preferences: Map<String?, Any?>,
        protectedPreferences: Map<String?, Any?>,
        personalWords: List<PersonalWord>,
        databaseName: String? = null,
        database: File? = null,
    ) {
        ZipOutputStream(out).use { zip ->
            for ((name, file) in files) {
                if (!file.isFile || !safeEntry(name)) continue
                zip.putNextEntry(ZipEntry(name))
                FileInputStream(file).use { it.copyTo(zip) }
                zip.closeEntry()
            }
            if (databaseName != null && database != null && database.isFile) {
                zip.putNextEntry(ZipEntry(databaseName))
                FileInputStream(database).use { it.copyTo(zip) }
                zip.closeEntry()
            }
            putText(zip, PREFS_ENTRY, encodePrefs(preferences))
            putText(zip, PROTECTED_PREFS_ENTRY, encodePrefs(protectedPreferences))
            putText(zip, PERSONAL_DICTIONARY_ENTRY, encodePersonalWords(personalWords))
        }
    }

    data class Restored(
        val files: Map<String, ByteArray>,
        val protectedFiles: Map<String, ByteArray>,
        val preferences: Prefs,
        val protectedPreferences: Prefs,
        val personalWords: List<PersonalWord>,
        val hadPersonalWords: Boolean,
        val database: ByteArray?,
    )

    fun readZip(input: InputStream, databaseName: String? = null): Restored {
        val files = LinkedHashMap<String, ByteArray>()
        val protectedFiles = LinkedHashMap<String, ByteArray>()
        var preferences = Prefs()
        var protectedPreferences = Prefs()
        var personalWords = emptyList<PersonalWord>()
        var hadPersonalWords = false
        var database: ByteArray? = null
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name.replace('\\', '/')
                val bytes = zip.readAll()
                when {
                    name == PREFS_ENTRY -> preferences = decodePrefs(bytes.decodeToString())
                    name == PROTECTED_PREFS_ENTRY -> protectedPreferences = decodePrefs(bytes.decodeToString())
                    name == PERSONAL_DICTIONARY_ENTRY -> {
                        hadPersonalWords = true
                        personalWords = decodePersonalWords(bytes.decodeToString())
                    }
                    databaseName != null && name == databaseName -> database = bytes
                    name.startsWith(PROTECTED_PREFIX) -> {
                        val relative = name.removePrefix(PROTECTED_PREFIX)
                        if (includeFile(relative)) protectedFiles[relative] = bytes
                    }
                    includeFile(name) -> files[name] = bytes
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return Restored(files, protectedFiles, preferences, protectedPreferences, personalWords, hadPersonalWords, database)
    }

    /**
     * After a load, put back every file from [previous] that the backup did not contain.
     * A backup from before shortcuts were saved (1.0.7 and older) used to wipe the shortcuts and
     * learned words on the phone (Zen, Nov 27). The backup still wins for every file it has.
     * Returns the relative paths that were kept.
     */
    fun keepFilesMissingFromBackup(previous: File, restoredRoot: File): List<String> {
        if (!previous.isDirectory) return emptyList()
        val prefix = previous.path + File.separator
        val kept = ArrayList<String>()
        previous.walk().forEach { file ->
            if (!file.isFile) return@forEach
            val relative = file.path.removePrefix(prefix).replace('\\', '/')
            val target = File(restoredRoot, relative)
            if (target.exists()) return@forEach
            target.parentFile?.mkdirs()
            file.copyTo(target)
            kept.add(relative)
        }
        return kept
    }

    /** Write restored files into [root]. Returns false if any name would leave the directory. */
    fun restoreFiles(root: File, files: Map<String, ByteArray>): Boolean {
        root.mkdirs()
        for ((name, bytes) in files) {
            if (!includeFile(name) || !isSafeZipEntry(root, name)) return false
            val target = File(root, name)
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
        return true
    }

    private fun safeEntry(name: String): Boolean {
        val path = name.removePrefix(PROTECTED_PREFIX)
        if (name == PREFS_ENTRY || name == PROTECTED_PREFS_ENTRY || name == PERSONAL_DICTIONARY_ENTRY) return true
        return !path.contains("..") && !path.startsWith("/") && path.indexOf('\u0000') < 0
    }

    private fun putText(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray())
        zip.closeEntry()
    }

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")

    private fun unescape(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            if (value[i] == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    '\\' -> out.append('\\')
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    else -> out.append(value[i + 1])
                }
                i += 2
            } else {
                out.append(value[i])
                i++
            }
        }
        return out.toString()
    }

    private val FILE_PATTERNS = listOf(
        Regex("blacklists/.*\\.txt"),
        Regex("layouts/.*custom\\..+"),
        Regex("dicts/.*/.*user\\.dict"),
        Regex("UserHistoryDictionary.+/UserHistoryDictionary.+\\.(body|header)"),
        Regex("UserHistoryDictionary\\..+\\.dict"),
        Regex("userunigram\\..+\\.dict"),
        Regex("UserBinaryDictionary.*"),
        Regex("text_replacements\\.txt(\\.bak|\\.prev)?"),
        Regex("accepted_typed_words\\.txt"),
        Regex("learned_words\\.txt"),
        Regex("learned_bigrams\\.txt"),
        Regex("correction_choices\\.txt"),
        Regex("custom_background_image.*"),
        Regex("custom_font"),
        Regex("custom_emoji_font"),
        Regex("clipboard/.*"),
    )
}

/** Read a zip entry fully. ZipInputStream.readBytes is fine; this keeps older runtimes happy. */
private fun ZipInputStream.readAll(): ByteArray {
    val buffer = ByteArrayOutputStream()
    val chunk = ByteArray(4096)
    while (true) {
        val n = read(chunk)
        if (n < 0) break
        buffer.write(chunk, 0, n)
    }
    return buffer.toByteArray()
}
