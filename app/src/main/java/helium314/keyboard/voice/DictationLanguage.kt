// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.content.Context
import androidx.core.content.edit
import app.securekeyboard.asr.DictationLanguages
import app.securekeyboard.asr.VoicePacks
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.voice.unlock.DictationAccess

/**
 * Which language a dictation uses. The choice is made in Settings: follow the keyboard's current
 * language (what the globe key switches), English, auto-detect, or one fixed language.
 *
 * English uses the built-in model. Any other language needs the voice pack. Dictation itself,
 * in any language, is free for the trial and then needs the unlock; that is checked when the mic
 * is pressed. A language whose pack is missing simply stays English: no prompt while typing.
 * The explainers are shown only when the user picks a language in Settings.
 */
object DictationLanguage {
    const val PREF = "dictation_language"
    const val KEYBOARD = "keyboard"
    const val DEFAULT = KEYBOARD

    /** Pure rule, for tests. Returns the whisper language code for this dictation. */
    fun resolve(choice: String, keyboardLanguage: String?, packInstalled: Boolean, mayUsePremium: Boolean): String {
        val wanted = when (choice) {
            KEYBOARD -> keyboardLanguage?.let { DictationLanguages.forLocaleLanguage(it) } ?: DictationLanguages.ENGLISH
            DictationLanguages.AUTO -> DictationLanguages.AUTO
            else -> DictationLanguages.sanitize(choice)
        }
        if (wanted == DictationLanguages.ENGLISH) return wanted
        return if (packInstalled && mayUsePremium) wanted else DictationLanguages.ENGLISH
    }

    fun choice(context: Context): String = context.prefs().getString(PREF, DEFAULT) ?: DEFAULT

    fun setChoice(context: Context, choice: String) = context.prefs().edit { putString(PREF, choice) }

    /** The language of the dictation that is starting now, also kept in [lastSessionLanguage]. */
    fun forSession(context: Context): String {
        val keyboardLanguage = try {
            RichInputMethodManager.getInstance().currentSubtype.locale.language
        } catch (_: Exception) { null }
        val language = resolve(
            choice(context), keyboardLanguage,
            VoicePacks.installed(context).isNotEmpty(),
            DictationAccess.mayDictate(context),
        )
        lastSessionLanguage = language
        return language
    }

    /** Language of the newest dictation. The personal word list learns from English dictation only. */
    @Volatile
    @JvmStatic
    var lastSessionLanguage: String = DictationLanguages.ENGLISH
}
