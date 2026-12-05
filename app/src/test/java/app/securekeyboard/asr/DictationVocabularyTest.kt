// SPDX-License-Identifier: GPL-3.0-only
package app.securekeyboard.asr

import helium314.keyboard.latin.LearnedDataFiles
import helium314.keyboard.latin.autocorrect.LearnedWords
import helium314.keyboard.settings.SettingsBackup
import helium314.keyboard.voice.DictationWordLearner
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DictationVocabularyTest {
    private lateinit var dir: File
    private val known = setOf("i", "met", "at", "the", "office", "today", "and", "we", "went", "to", "with", "is", "here", "hello")
    private val isKnown: (String) -> Boolean = { it.lowercase() in known }

    @BeforeTest fun setUp() {
        dir = Files.createTempDirectory("dictvocab").toFile()
        DictationVocabulary.reload(dir)
        LearnedWords.reload(dir)
    }

    @AfterTest fun tearDown() {
        DictationVocabulary.wipe(dir)
        dir.deleteRecursively()
    }

    @Test fun findsNamesAndUnknownWordsOnly() {
        val words = DictationVocabulary.candidates("I met Ketut at the office today, and we went to Gojek with Wayan.", isKnown)
        assertEquals(listOf("Ketut", "Gojek", "Wayan"), words)
        // A known word that starts a sentence is not a name; one mid-sentence is.
        assertEquals(listOf("Hello"), DictationVocabulary.candidates("Hello is here. we met Hello", isKnown))
        assertTrue(DictationVocabulary.candidates("Hello is here", isKnown).isEmpty())
        // Numbers, handles and links are not words.
        assertTrue(DictationVocabulary.candidates("we met 42 @bob http://x.y", isKnown).isEmpty())
    }

    @Test fun listGrowsWithCounts() {
        DictationVocabulary.record(dir, listOf("Ketut"))
        DictationVocabulary.record(dir, listOf("Ketut", "Wayan"))
        DictationVocabulary.record(dir, listOf("ketut"))
        assertEquals(2, DictationVocabulary.size(dir))
        assertEquals(listOf("Ketut", "Wayan"), DictationVocabulary.top(dir, 5), "most used first, capitalized spelling kept")
        DictationVocabulary.reload(dir)
        assertEquals(listOf("Ketut", "Wayan"), DictationVocabulary.top(dir, 5), "survives a restart")
    }

    @Test fun storedListIsCapped() {
        repeat(DictationVocabulary.MAX_STORED + 50) { DictationVocabulary.record(dir, listOf("Name${'a' + it % 26}${'a' + it / 26}x")) }
        DictationVocabulary.record(dir, listOf("Ketut", "Ketut"))
        assertEquals(DictationVocabulary.MAX_STORED, DictationVocabulary.size(dir))
        assertTrue(DictationVocabulary.contains(dir, "Ketut"), "a used word is not the one dropped")
    }

    @Test fun promptIncludesTheWordsWithinBudget() {
        DictationVocabulary.record(dir, listOf("Ketut", "Ketut", "Wayan", "Gojek"))
        val words = DictationVocabulary.promptWords(dir)
        assertEquals(listOf("Ketut", "Gojek", "Wayan").toSet(), words.toSet())
        val prompt = DictationPipeline.biasPrompt(words, DictationPipeline.carryPrompt("see you at the market"))
        assertTrue(prompt.startsWith("Ketut, "), prompt)
        assertTrue("Wayan" in prompt && "Gojek" in prompt, prompt)
        assertTrue(prompt.endsWith("see you at the market"), prompt)
        assertEquals("just carry", DictationPipeline.biasPrompt(emptyList(), "just carry"))

        repeat(200) { DictationVocabulary.record(dir, listOf("Longername${'a' + it % 26}${'a' + it / 26}abcdef")) }
        val capped = DictationVocabulary.promptWords(dir)
        assertTrue(capped.size <= DictationVocabulary.PROMPT_WORDS)
        assertTrue(capped.sumOf { it.length + 2 } <= DictationVocabulary.PROMPT_CHAR_BUDGET)
    }

    @Test fun wipeLearnedDeletesTheList() {
        DictationVocabulary.record(dir, listOf("Ketut", "Wayan"))
        assertTrue(File(dir, DictationVocabulary.FILE_NAME).isFile)
        LearnedDataFiles.deleteUserHistoryFiles(dir)
        assertFalse(File(dir, DictationVocabulary.FILE_NAME).exists())
        assertEquals(0, DictationVocabulary.size(dir))
        assertTrue(DictationVocabulary.promptWords(dir).isEmpty())
    }

    @Test fun listIsNotInBackupsAndSurvivesUpdates() {
        assertFalse(SettingsBackup.includeFile(DictationVocabulary.FILE_NAME))
        assertTrue(LearnedDataFiles.isPreservedOnUpgrade(DictationVocabulary.FILE_NAME))
    }

    @Test fun keptDictationIsLearnedAndUndoneDictationIsNot() {
        val learner = DictationWordLearner(dir)
        learner.onCommitted("I met Ketut at the office", isKnown)
        assertTrue(learner.confirm("Hey. I met Ketut at the office").contains("Ketut"))
        assertTrue(DictationVocabulary.contains(dir, "Ketut"))
        assertTrue(LearnedWords.remembers("Ketut"), "typing autocorrect knows it too")

        learner.onCommitted("we went to Gojek", isKnown)
        assertTrue(learner.confirm("Hey. I met Ketut at the office").isEmpty(), "deleted right away, not learned")
        assertFalse(DictationVocabulary.contains(dir, "Gojek"))

        learner.onCommitted("with Wayan", isKnown)
        assertTrue(learner.confirm(null).isEmpty(), "an unreadable field learns nothing")
        learner.onCommitted("with Wayan", isKnown)
        learner.drop()
        assertTrue(learner.confirm("with Wayan").isEmpty())
        assertFalse(DictationVocabulary.contains(dir, "Wayan"))
    }

    /** Measured on the JVM, not on the phone: the per-hold read of a full list. */
    @Test fun loadingTheFullListIsCheap() {
        repeat(DictationVocabulary.MAX_STORED) { DictationVocabulary.record(dir, listOf("Name${'a' + it % 26}${'a' + it / 26}x")) }
        val runs = 50
        val start = System.nanoTime()
        repeat(runs) {
            DictationVocabulary.reload(dir)
            DictationPipeline.biasPrompt(DictationVocabulary.promptWords(dir), "carry words")
        }
        val ms = (System.nanoTime() - start) / 1e6 / runs
        println("DictationVocabulary load+prompt for ${DictationVocabulary.MAX_STORED} words: %.3f ms per hold".format(ms))
        assertTrue(ms < 50.0, "took $ms ms")
    }
}
