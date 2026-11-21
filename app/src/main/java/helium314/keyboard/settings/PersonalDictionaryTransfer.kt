// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.content.Context
import android.provider.UserDictionary
import java.util.Locale

/**
 * The personal dictionary lives in the system user-dictionary provider.
 * A save/load copies those words into the zip and writes them back.
 * This is the same store the personal-dictionary screen edits. It is not a password field.
 */
object PersonalDictionaryTransfer {
    fun read(context: Context): List<SettingsBackup.PersonalWord> {
        val cursor = context.contentResolver.query(
            UserDictionary.Words.CONTENT_URI,
            arrayOf(
                UserDictionary.Words.WORD,
                UserDictionary.Words.SHORTCUT,
                UserDictionary.Words.FREQUENCY,
                UserDictionary.Words.LOCALE,
            ),
            null, null, null,
        ) ?: return emptyList()
        cursor.use {
            if (!it.moveToFirst()) return emptyList()
            val wordIndex = it.getColumnIndexOrThrow(UserDictionary.Words.WORD)
            val shortcutIndex = it.getColumnIndexOrThrow(UserDictionary.Words.SHORTCUT)
            val frequencyIndex = it.getColumnIndexOrThrow(UserDictionary.Words.FREQUENCY)
            val localeIndex = it.getColumnIndexOrThrow(UserDictionary.Words.LOCALE)
            val words = ArrayList<SettingsBackup.PersonalWord>()
            while (!it.isAfterLast) {
                val word = it.getString(wordIndex) ?: ""
                if (word.isNotEmpty()) {
                    words.add(
                        SettingsBackup.PersonalWord(
                            word = word,
                            shortcut = it.getString(shortcutIndex) ?: "",
                            frequency = it.getInt(frequencyIndex),
                            locale = it.getString(localeIndex) ?: "",
                        )
                    )
                }
                it.moveToNext()
            }
            return words
        }
    }

    fun replace(context: Context, words: List<SettingsBackup.PersonalWord>) {
        context.contentResolver.delete(UserDictionary.Words.CONTENT_URI, null, null)
        for (word in words) {
            val locale = word.locale.takeIf { it.isNotEmpty() }?.let { Locale.forLanguageTag(it.replace('_', '-')) }
            UserDictionary.Words.addWord(
                context,
                word.word,
                word.frequency,
                word.shortcut.takeIf { it.isNotEmpty() },
                locale,
            )
        }
    }
}
