// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import helium314.keyboard.latin.autocorrect.AcceptedTypedWords
import java.io.File

/** User-history dictionary files live only in app-private storage and are named with this prefix. */
object LearnedDataFiles {
    const val USER_HISTORY_PREFIX = "UserHistoryDictionary"

    fun isUserHistoryName(name: String): Boolean = name.startsWith(USER_HISTORY_PREFIX)

    /** Files an update must never delete. The extracted main dictionary is not one of these. */
    fun isPreservedOnUpgrade(name: String): Boolean {
        if (isUserHistoryName(name)) return true
        if (name == AcceptedTypedWords.FILE_NAME) return true
        if (name == "learned_words.txt" || name == "learned_bigrams.txt") return true
        if (name == "correction_choices.txt") return true
        if (name == helium314.keyboard.latin.autocorrect.PersonalNgrams.PAIR_FILE
            || name == helium314.keyboard.latin.autocorrect.PersonalNgrams.KEPT_FILE) return true
        if (name == app.securekeyboard.asr.DictationVocabulary.FILE_NAME) return true
        if (name == "text_replacements.txt" || name == "text_replacements.txt.bak") return true
        if (name.endsWith("user.dict")) return true
        if (name.startsWith("UserBinaryDictionary")) return true
        return false
    }

    /** Only the copied asset dictionary is replaced when a newer main dictionary ships. */
    fun isReplaceableAssetCache(name: String): Boolean {
        if (isPreservedOnUpgrade(name)) return false
        return name == "main.dict" || name.startsWith("main_") || name.startsWith("emoji")
    }

    /** Deletes history files in [dir]. Returns how many were removed. Other files are left alone. */
    fun deleteUserHistoryFiles(dir: File): Int {
        val files = dir.listFiles() ?: return 0
        var removed = 0
        for (file in files) {
            if (!isUserHistoryName(file.name)) continue
            val ok = if (file.isDirectory) file.deleteRecursively() else file.delete()
            if (ok) removed++
        }
        val accepted = File(dir, AcceptedTypedWords.FILE_NAME)
        if (accepted.isFile && accepted.delete()) {
            removed++
            AcceptedTypedWords.forgetIfLoadedFrom(dir)
        }
        for (name in listOf("learned_words.txt", "learned_bigrams.txt", "correction_choices.txt",
            helium314.keyboard.latin.autocorrect.PersonalNgrams.PAIR_FILE,
            helium314.keyboard.latin.autocorrect.PersonalNgrams.KEPT_FILE)) {
            val file = File(dir, name)
            if (file.isFile && file.delete()) removed++
        }
        helium314.keyboard.latin.autocorrect.LearnedWords.forgetIfLoadedFrom(dir)
        helium314.keyboard.latin.autocorrect.CorrectionChoices.forgetIfLoadedFrom(dir)
        helium314.keyboard.latin.autocorrect.PersonalNgrams.forgetIfLoadedFrom(dir)
        // Words learned from dictation go with everything else learned.
        if (File(dir, app.securekeyboard.asr.DictationVocabulary.FILE_NAME).isFile) removed++
        app.securekeyboard.asr.DictationVocabulary.wipe(dir)
        return removed
    }
}
