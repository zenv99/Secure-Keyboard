// SPDX-License-Identifier: GPL-3.0-only
package app.securekeyboard.asr

/** Languages whisper can dictate, by whisper's own codes. */
object DictationLanguages {
    const val ENGLISH = "en"
    const val AUTO = "auto"

    /** Shown first in the picker, in this order. */
    val FEATURED = listOf("id", "es", "pt", "fr", "de", "ru", "hi", "ja", "ko", "zh", "ar", "tr", "it", "nl", "pl")

    /** Every language code the multilingual whisper model knows. */
    val WHISPER: Set<String> = (
        "en zh de es ru ko fr ja pt tr pl ca nl ar sv it id hi fi vi he uk el ms cs ro da hu ta no th ur hr bg lt la mi ml " +
        "cy sk te fa lv bn sr az sl kn et mk br eu is hy ne mn bs kk sq sw gl mr pa si km sn yo so af oc ka be tg sd gu am " +
        "yi lo uz fo ht ps tk nn mt sa lb my bo tl mg as tt haw ln ha ba jw su yue"
    ).split(" ").toSet()

    /** A safe language for whisper: a known code or "auto". Anything else is English. */
    fun sanitize(language: String?): String {
        val code = language?.trim()?.lowercase() ?: return ENGLISH
        return if (code == AUTO || code in WHISPER) code else ENGLISH
    }

    /** whisper's code for a keyboard locale's language, or null if whisper does not know it. */
    fun forLocaleLanguage(language: String): String? {
        val code = when (val l = language.lowercase()) {
            "in" -> "id" // old Java code for Indonesian
            "iw" -> "he"
            "ji" -> "yi"
            "nb" -> "no"
            "fil" -> "tl"
            "jv" -> "jw"
            else -> l
        }
        return code.takeIf { it in WHISPER }
    }
}
