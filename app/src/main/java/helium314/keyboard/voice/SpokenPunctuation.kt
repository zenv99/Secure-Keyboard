// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

/**
 * Spoken punctuation in dictation, the way Gboard and iPhone do it: "question mark",
 * "exclamation point" and "comma" become the mark; "period", "full stop", "new line" and
 * "new paragraph" only at the end of what was said or right before a new sentence, so
 * "the period of time" and "a new line of shoes" stay words.
 */
object SpokenPunctuation {
    private class Command(words: String, val mark: String, anywhere: Boolean) {
        val regex = Regex(
            "(?i)[ \\t]*[,.;:!?]?[ \\t]*\\b" + words.replace(" ", "[\\s-]+") + "\\b(?:[ \\t]*[.,;:!?])*" +
                if (anywhere) "" else "(?=\\s*$|\\s+(?-i:[A-Z\"']))"
        )
    }

    private val COMMANDS = listOf(
        Command("question mark", "?", true),
        Command("exclamation point", "!", true),
        Command("exclamation mark", "!", true),
        Command("comma", ",", true),
        Command("new paragraph", "\n\n", false),
        Command("new line", "\n", false),
        Command("full stop", ".", false),
        Command("period", ".", false),
    )

    fun apply(text: String): String {
        var s = text
        for (c in COMMANDS) s = c.regex.replace(s) { c.mark + if (c.mark.startsWith("\n")) "" else " " }
        // No spaces at the start of a new line, none before the end.
        s = s.replace(Regex("[ \\t]{2,}"), " ").replace(Regex("\n[ \\t]+"), "\n").replace(Regex("[ \\t]+$"), "").replace(Regex("^[ \\t]+"), "")
        // A new sentence starts with a capital letter.
        s = Regex("([.?!][ \\t]+|\n)([a-z])").replace(s) { it.groupValues[1] + it.groupValues[2].uppercase() }
        return s
    }
}
