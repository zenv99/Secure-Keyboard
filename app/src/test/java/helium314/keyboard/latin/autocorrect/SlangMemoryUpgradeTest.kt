// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import helium314.keyboard.latin.LearnedDataFiles
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlangMemoryUpgradeTest {
    private val vocab = ProximityAutocorrect.ListWords(listOf(
        ProximityAutocorrect.VocabWord("lot", 180),
        ProximityAutocorrect.VocabWord("old", 160),
        ProximityAutocorrect.VocabWord("the", 250),
        ProximityAutocorrect.VocabWord("you", 220),
        ProximityAutocorrect.VocabWord("going", 180),
        ProximityAutocorrect.VocabWord("want", 170),
        ProximityAutocorrect.VocabWord("got", 160),
        ProximityAutocorrect.VocabWord("brother", 80),
        ProximityAutocorrect.VocabWord("from", 150),
    ))

    @Test fun slangIsNotCorrected() {
        for (word in listOf(
            "lol", "lmao", "gonna", "wanna", "gotta", "ya", "bro", "fr", "ngl",
            "tbh", "idk", "smh", "yall", "ain't", "aint", "omw", "brb", "rn",
        )) {
            assertNull(ProximityAutocorrect.correct(word, vocab), word)
            assertTrue(SlangWords.isSlang(word), word)
        }
        assertTrue(SlangWords.completions("gon").contains("gonna"))
    }

    @Test fun aKeptWordSurvivesARestartAndIsNotCorrected() {
        val dir = Files.createTempDirectory("learned-restart").toFile()
        LearnedWords.reload(dir)
        assertFalse(LearnedWords.remembers("zqkeep"))
        LearnedWords.note(dir, "zqkeep", "hey")
        LearnedWords.note(dir, "word", "zqkeep")
        assertTrue(LearnedWords.remembers("zqkeep"))
        assertEquals(listOf("word"), LearnedWords.nextWords("zqkeep"))
        // A new process reads the same files.
        LearnedWords.reload(dir)
        assertTrue(LearnedWords.remembers("zqkeep"))
        assertEquals(listOf("word"), LearnedWords.nextWords("zqkeep"))
        assertNull(ProximityAutocorrect.correct("zqkeep", vocab, kept = LearnedWords.remembers("zqkeep")))
    }

    @Test fun anUpdateReplacesOnlyTheAssetDictionary() {
        assertTrue(LearnedDataFiles.isReplaceableAssetCache("main.dict"))
        assertTrue(LearnedDataFiles.isReplaceableAssetCache("emoji.dict"))
        for (name in listOf(
            "UserHistoryDictionary.en-US.dict",
            "UserBinaryDictionary.en-US.dict",
            "user.dict",
            "accepted_typed_words.txt",
            "learned_words.txt",
            "learned_bigrams.txt",
            "text_replacements.txt",
        )) {
            assertTrue(LearnedDataFiles.isPreservedOnUpgrade(name), name)
            assertFalse(LearnedDataFiles.isReplaceableAssetCache(name), name)
        }
    }

    @Test fun theExistingWipeRemovesLearnedWords() {
        val dir = Files.createTempDirectory("learned-wipe").toFile()
        LearnedWords.reload(dir)
        LearnedWords.note(dir, "zqkeep", null)
        assertTrue(LearnedDataFiles.deleteUserHistoryFiles(dir) >= 1)
        LearnedWords.reload(dir)
        assertFalse(LearnedWords.remembers("zqkeep"))
    }
}
