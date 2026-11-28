// SPDX-License-Identifier: GPL-3.0-only
package app.securekeyboard.asr

import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The long-sentence fixture is 16 kHz mono PCM16. Each word is a loud burst. The last four
 * words sit entirely inside the 400 ms after a hold would have been released. Stopping the
 * microphone at the release drops them. The tail keeps them, and the trim must not cut them back off.
 */
class DictationPipelineTest {
    private val words = (
        "please remember every word of this long spoken sentence including the final clause " +
            "about the garden gate"
        ).split(" ")

    private val typed = "Can you use the same process as Claude because his process was better than yours? It was better than yours"

    @Test fun aTailThatRepeatsTheLastSentenceIsDropped() {
        assertEquals("", DictationPipeline.dropRepeatedTail(typed, "It was better than yours."))
    }

    @Test fun aTailThatRepeatsTheLastSentenceWithOneWordOffIsDropped() {
        assertEquals("", DictationPipeline.dropRepeatedTail(typed, "it was better then your"))
    }

    @Test fun onlyTheNewWordsAfterARepeatedRunAreKept() {
        assertEquals(
            "Thanks a lot",
            DictationPipeline.dropRepeatedTail(typed, "was better than yours. Thanks a lot"),
        )
    }

    @Test fun shortRepeatsAndDifferentTextAreKept() {
        assertEquals("yes", DictationPipeline.dropRepeatedTail("yes", "yes"))
        assertEquals("no no", DictationPipeline.dropRepeatedTail("no no", "no no"))
        assertEquals("see you soon", DictationPipeline.dropRepeatedTail(typed, "see you soon"))
        // a run that is not the end of what was typed is new speech
        assertEquals(
            "it was better",
            DictationPipeline.dropRepeatedTail("it was better than yours but ok", "it was better"),
        )
    }

    @Test fun aSeamThatRepeatsTheLastWordsWithADifferentLeadInIsJoinedOnce() {
        // Zen (Nov 28): "...The patient came out correctly. It came out correctly."
        val first = "My last statement and dictation came out. The patient came out correctly"
        assertEquals(first, DictationPipeline.joinChunk(first, "It came out correctly."))
        assertEquals(first, DictationPipeline.joinChunk(first, "came out correctly"))
        assertEquals("$first and then some", DictationPipeline.joinChunk(first, "It came out correctly and then some"))
        // a letter off in the overlap is still the same speech
        assertEquals(first, DictationPipeline.joinChunk(first, "came out corectly"))
        assertEquals("", DictationPipeline.addedWords(first, "It came out correctly."))
    }

    @Test fun differentWordsAfterAChunkAreKept() {
        assertEquals("see you soon at nine", DictationPipeline.joinChunk("see you soon", "at nine"))
        assertEquals("go there now", DictationPipeline.joinChunk("go", "there now"))
    }

    @Test fun twoHoldsThatBothSayTestingAreNotMergedBecauseEachHoldStartsFromNothing() {
        // The service keeps the joined text per hold (see AsrService sessionText), so the second
        // "testing" is joined to an empty string, not to the first hold's words.
        assertEquals("testing", DictationPipeline.joinChunk("", "testing"))
        assertEquals("testing", DictationPipeline.addedWords("", "testing"))
    }

    @Test fun theMicrophoneStartClickIsSkippedOnceAndNotAgain() {
        var left = DictationPipeline.START_SKIP_SAMPLES
        val first = DictationPipeline.skipFromChunk(1600, left)
        left -= first
        assertEquals(DictationPipeline.START_SKIP_SAMPLES.coerceAtMost(1600), first)
        var dropped = first
        while (left > 0) { val d = DictationPipeline.skipFromChunk(1600, left); dropped += d; left -= d }
        assertEquals(DictationPipeline.START_SKIP_SAMPLES, dropped)
        assertEquals(0, DictationPipeline.skipFromChunk(1600, 0))
    }

    @Test fun wavFixtureKeepsTheFinalClauseThatAReleaseUsedToDrop() {
        val pcm = loadFixture()
        assertEquals(words.size, bursts(pcm))
        val tailAt = pcm.size - DictationPipeline.TAIL_SAMPLES
        assertTrue(tailAt > 0)
        val held = pcm.copyOf(tailAt)
        val tail = pcm.copyOfRange(tailAt, pcm.size)

        val before = PcmCapture(DictationPipeline.SAMPLE_RATE * DictationPipeline.MAX_CHUNK_SECONDS)
        feed(before, held)
        val beforeSpeech = DictationPipeline.trimSilence(
            before.snapshot(), trailSamples = DictationPipeline.SAMPLE_RATE * 3 / 10,
        )
        assertNotNull(beforeSpeech)
        val beforeText = words.take(bursts(beforeSpeech)).joinToString(" ")

        val after = PcmCapture(DictationPipeline.SAMPLE_RATE * DictationPipeline.MAX_CHUNK_SECONDS)
        feed(after, held)
        feed(after, tail)
        val afterSpeech = DictationPipeline.trimSilence(after.snapshot())
        assertNotNull(afterSpeech)
        val afterText = words.take(bursts(afterSpeech)).joinToString(" ")

        assertEquals(words.dropLast(4).joinToString(" "), beforeText)
        assertEquals(words.joinToString(" "), afterText)
        assertTrue("garden" !in beforeText)
        assertTrue(afterText.endsWith("about the garden gate"))
    }

    @Test fun softEndingIsKeptWhenTheOldTrimCutIt() {
        val loud = ShortArray(DictationPipeline.SAMPLE_RATE) { 4000 }
        val soft = ShortArray(DictationPipeline.SAMPLE_RATE * 45 / 100) { 250 }
        val pcm = loud + soft
        val oldCut = DictationPipeline.trimSilence(pcm, trailSamples = DictationPipeline.SAMPLE_RATE * 3 / 10)!!
        val kept = DictationPipeline.trimSilence(pcm)!!
        assertTrue(oldCut.size < pcm.size)
        assertEquals(pcm.size, kept.size)
    }

    @Test fun quietSpeechAtMinus30dBFSIsRaisedAndSilenceStaysSilent() {
        val words = 5
        val quiet = speechBursts(peak = dbfsPeak(-30.0), count = words)
        val beforeFloats = legacyNormalize(quiet)
        val beforePeak = beforeFloats.maxOf { kotlin.math.abs(it) }
        val afterSpeech = DictationPipeline.trimSilence(quiet)
        assertNotNull(afterSpeech)
        val afterFloats = DictationPipeline.normalizeForDecode(afterSpeech)
        val afterPeak = afterFloats.maxOf { kotlin.math.abs(it) }
        val ready = 0.55f // about -5.2 dBFS, loud enough for the decoder
        val beforeReady = burstsAtLeast(beforeFloats, ready)
        val afterReady = burstsAtLeast(afterFloats, ready)
        val silenceClips = 20
        var beforeFalse = 0
        var afterFalse = 0
        for (n in 0 until silenceClips) {
            val hiss = ShortArray(DictationPipeline.SAMPLE_RATE) { ((it + n) % 5 - 2).toShort() }
            if (legacyNormalize(hiss).any { it != 0f }) beforeFalse++
            if (DictationPipeline.trimSilence(hiss) != null) afterFalse++
        }
        println(
            "QUIET_SPEECH words=$words before_ready=$beforeReady after_ready=$afterReady " +
                "before_peak=${"%.3f".format(beforePeak)} after_peak=${"%.3f".format(afterPeak)} " +
                "silence_false_before=$beforeFalse/$silenceClips silence_false_after=$afterFalse/$silenceClips"
        )
        assertTrue(afterReady > beforeReady, "quiet words did not become usable")
        assertEquals(words, afterReady)
        assertEquals(0, afterFalse)
        assertTrue(afterPeak > 0.65f && afterPeak <= 1f)
    }

    @Test fun silenceIsNotSentToTheModel() {
        val noise = ShortArray(DictationPipeline.SAMPLE_RATE) { 20 }
        assertEquals(null, DictationPipeline.trimSilence(noise))
        assertTrue(DictationPipeline.speechSegments(noise).isEmpty())
    }

    @Test fun quietSpeechAtSixTwelveAndEighteenDbIsKept() {
        // A normal voice, then the same clip played quieter. The old fixed bar of 300
        // drops the two quieter steps of a soft voice (peak 700).
        val spoken = speechBursts(peak = 8000)
        for (db in intArrayOf(6, 12, 18)) {
            val quiet = attenuate(spoken, db)
            val kept = DictationPipeline.trimSilence(quiet)
            assertNotNull(kept, "-$db dB was dropped")
            assertTrue(DictationPipeline.speechSegments(quiet).isNotEmpty(), "-$db dB had no phrase")
            val floats = DictationPipeline.normalizeForDecode(kept)
            val peak = floats.maxOf { kotlin.math.abs(it) }
            assertTrue(peak > 0.35f, "-$db dB stayed quiet at $peak")
            assertTrue(peak <= 1f, "-$db dB clipped at $peak")
        }
        val soft = speechBursts(peak = 700)
        for (db in intArrayOf(12, 18)) {
            val quiet = attenuate(soft, db)
            assertTrue(fixedBarDrops(quiet), "old bar unexpectedly kept -${db} dB of a soft voice")
            assertNotNull(DictationPipeline.trimSilence(quiet), "soft voice at -${db} dB was dropped")
        }
        val hiss = ShortArray(DictationPipeline.SAMPLE_RATE * 2) { ((it % 5) - 2).toShort() }
        assertEquals(null, DictationPipeline.trimSilence(hiss))
        assertTrue(DictationPipeline.speechSegments(hiss).isEmpty())
        val raised = DictationPipeline.normalizeForDecode(hiss)
        assertTrue(raised.all { it == 0f })
    }

    @Test fun aFinishedPhraseCanBeDecodedBeforeRelease() {
        val rate = DictationPipeline.SAMPLE_RATE
        val burst = rate / 5
        val pause = DictationPipeline.PAUSE_SPLIT_SAMPLES + rate / 5
        val pcm = ShortArray(burst + pause + burst)
        for (i in 0 until burst) pcm[i] = 8000
        for (i in burst + pause until pcm.size) pcm[i] = 8000
        val cut = DictationPipeline.streamCut(pcm.copyOf(burst + pause))
        assertTrue(cut > burst / 2, "finished phrase was not ready, cut=$cut")
        assertEquals(0, DictationPipeline.streamCut(pcm.copyOf(burst)))
    }

    @Test fun longClipIsOverlappingWindowsAndNothingIsLeftOut() {
        val count = 35 * DictationPipeline.SAMPLE_RATE
        val windows = DictationPipeline.windows(count)
        assertTrue(windows.size >= 2)
        assertEquals(0, windows.first().first)
        assertEquals(count, windows.last().last + 1)
        val seen = BooleanArray(count)
        for (i in windows.indices) {
            val w = windows[i]
            assertTrue(w.last + 1 - w.first <= DictationPipeline.WINDOW_SAMPLES)
            for (s in w) seen[s] = true
            if (i > 0) {
                val overlap = windows[i - 1].last + 1 - w.first
                assertTrue(overlap >= DictationPipeline.OVERLAP_SAMPLES, "overlap $overlap")
            }
        }
        assertTrue(seen.all { it })
        assertTrue(20 * DictationPipeline.SAMPLE_RATE <= DictationPipeline.SINGLE_PASS_MAX_SAMPLES)
    }

    @Test fun chunkBoundaryKeepsAnOverlapForTheNextWindow() {
        val cap = DictationPipeline.OVERLAP_SAMPLES + 100
        val capture = PcmCapture(cap)
        val first = ShortArray(cap) { (it % 1000).toShort() }
        assertEquals(null, capture.append(first, first.size))
        val extra = ShortArray(50) { 7 }
        val flushed = capture.append(extra, extra.size)
        assertNotNull(flushed)
        val kept = capture.snapshot()
        assertEquals(DictationPipeline.OVERLAP_SAMPLES + extra.size, kept.size)
        assertTrue(
            flushed.copyOfRange(flushed.size - DictationPipeline.OVERLAP_SAMPLES, flushed.size)
                .contentEquals(kept.copyOfRange(0, DictationPipeline.OVERLAP_SAMPLES))
        )
    }

    @Test fun segmentsCommitInOrderWithoutRepeatingTheOverlap() {
        val full = words.joinToString(" ")
        val parts = listOf(
            "please remember every word of this long spoken",
            "spoken sentence including the final clause",
            "clause about the garden gate",
        )
        assertEquals(full, DictationPipeline.commitSegments(parts))
        var session = ""
        val deltas = ArrayList<String>()
        for (part in parts) {
            deltas.add(DictationPipeline.addedWords(session, part))
            session = DictationPipeline.joinChunk(session, part)
        }
        assertEquals(full, deltas.joinToString(" "))
        assertEquals("about the garden gate", deltas.last())
    }

    @Test fun decodeBudgetNoLongerCutsAFastSentence() {
        val fast = (1..40).joinToString(" ") { "w$it" }
        assertTrue(DictationPipeline.legacyWordCap(5.0) < 40)
        assertTrue(DictationPipeline.legacyMaxTokens(5.0) < 80)
        assertEquals(0, DictationPipeline.maxTokens(5.0))
        assertEquals(0, DictationPipeline.maxTokens(20.0))
        assertEquals(40, DictationPipeline.wordCount(DictationPipeline.clean(fast, 5.0)))
        // Four copies collapse, then the doubled-sentence pass keeps one.
        assertEquals(
            "hello there",
            DictationPipeline.clean("hello there hello there hello there hello there", 5.0),
        )
        assertEquals("hello", DictationPipeline.clean("[BLANK_AUDIO] hello (noise)", 2.0))
    }

    @Test fun aTwoMinuteHoldWithPausesKeepsEveryWord() {
        assertTrue(300 >= DictationPipeline.MIN_HOLD_SECONDS)
        val rate = DictationPipeline.SAMPLE_RATE
        val burst = rate / 5
        val pause = rate * 3 / 2
        val words = 72
        val pcm = ShortArray(words * burst + (words - 1) * pause)
        val loudStarts = ArrayList<Int>()
        var at = 0
        for (w in 0 until words) {
            loudStarts.add(at)
            for (i in 0 until burst) pcm[at + i] = 8000
            at += burst
            if (w != words - 1) at += pause
        }
        assertTrue(at / rate >= DictationPipeline.MIN_HOLD_SECONDS)
        val segments = DictationPipeline.speechSegments(pcm)
        assertTrue(segments.size >= words - 2)
        for (start in loudStarts) {
            assertTrue(segments.any { start in it }, "burst at $start was dropped")
        }
        assertTrue(loudStarts.last() in segments.last())
        val capture = PcmCapture(rate * DictationPipeline.MAX_CHUNK_SECONDS)
        val chunk = ShortArray(rate / 10)
        var pos = 0
        val flushed = ArrayList<ShortArray>()
        while (pos < pcm.size) {
            val n = min(chunk.size, pcm.size - pos)
            pcm.copyInto(chunk, 0, pos, pos + n)
            capture.append(chunk, n)?.let { flushed.add(it) }
            pos += n
        }
        flushed.add(capture.snapshot())
        assertEquals(pcm.first(), flushed.first().first())
        assertEquals(pcm.last(), flushed.last().last())
        var covered = 0
        for (i in flushed.indices) {
            covered += flushed[i].size
            if (i > 0) covered -= DictationPipeline.OVERLAP_SAMPLES
        }
        assertEquals(pcm.size, covered)
    }

    @Test fun audioContextCoversTheClip() {
        for (seconds in listOf(5.0, 20.0, 20.3, 28.0)) {
            val frames = DictationPipeline.audioContextFrames(seconds)
            val covered = if (frames == 0) 30.0 else frames / 50.0
            assertTrue(covered + 1e-9 >= seconds, "$seconds s covered by $covered s ($frames frames)")
        }
    }

    @Test fun releaseToTextLatencyForFiveAndTwentySeconds() {
        val five = measureReleaseToText(5)
        val twenty = measureReleaseToText(20)
        println(
            "DICTATION_LATENCY 5s before_ms=${fmt(five.beforeMs)} after_ms=${fmt(five.afterMs)} " +
                "cpu_before_ms=${fmt(five.cpuBefore)} cpu_after_ms=${fmt(five.cpuAfter)} tail_ms=${DictationPipeline.TAIL_MS}"
        )
        println(
            "DICTATION_LATENCY 20s before_ms=${fmt(twenty.beforeMs)} after_ms=${fmt(twenty.afterMs)} " +
                "cpu_before_ms=${fmt(twenty.cpuBefore)} cpu_after_ms=${fmt(twenty.cpuAfter)} tail_ms=${DictationPipeline.TAIL_MS}"
        )
        assertTrue(five.afterMs >= DictationPipeline.TAIL_MS)
        assertTrue(twenty.afterMs >= DictationPipeline.TAIL_MS)
        assertTrue(five.cpuAfter < 500)
        assertTrue(twenty.cpuAfter < 500)
    }

    private fun loadFixture(): ShortArray {
        val stream = checkNotNull(javaClass.classLoader).getResourceAsStream("dictation/long_sentence.wav")
            ?: error("missing dictation/long_sentence.wav")
        return DictationPipeline.readWavPcm16Mono(stream.use { it.readBytes() })
    }

    private fun feed(capture: PcmCapture, pcm: ShortArray) {
        val chunk = ShortArray(DictationPipeline.SAMPLE_RATE / 10)
        var i = 0
        while (i < pcm.size) {
            val n = min(chunk.size, pcm.size - i)
            pcm.copyInto(chunk, 0, i, i + n)
            capture.append(chunk, n)
            i += n
        }
    }

    private fun bursts(pcm: ShortArray): Int {
        var count = 0
        var inside = false
        for (sample in pcm) {
            val loud = kotlin.math.abs(sample.toInt()) > 1000
            if (loud && !inside) count++
            inside = loud
        }
        return count
    }

    private data class Latency(val cpuBefore: Double, val cpuAfter: Double, val beforeMs: Double, val afterMs: Double)

    private fun measureReleaseToText(seconds: Int): Latency {
        val n = seconds * DictationPipeline.SAMPLE_RATE
        val pcm = ShortArray(n) { if (it % 2000 < 1400) 8000 else 0 }
        val tailAt = n - DictationPipeline.TAIL_SAMPLES
        val held = pcm.copyOf(tailAt)
        val tail = pcm.copyOfRange(tailAt, n)
        val cap = DictationPipeline.SAMPLE_RATE * DictationPipeline.MAX_CHUNK_SECONDS
        fun before() {
            val capture = PcmCapture(cap)
            feed(capture, held)
            val speech = DictationPipeline.trimSilence(
                capture.snapshot(), trailSamples = DictationPipeline.SAMPLE_RATE * 3 / 10,
            )!!
            val capped = DictationPipeline.wordsOf("word ".repeat(80))
                .take(DictationPipeline.legacyMaxTokens(seconds.toDouble()))
            DictationPipeline.clean(capped.joinToString(" "), speech.size / DictationPipeline.SAMPLE_RATE.toDouble())
        }
        fun after() {
            val capture = PcmCapture(cap)
            feed(capture, held)
            feed(capture, tail)
            val speech = DictationPipeline.trimSilence(capture.snapshot())!!
            DictationPipeline.windows(
                if (speech.size <= DictationPipeline.SINGLE_PASS_MAX_SAMPLES) speech.size
                else speech.size,
            )
            DictationPipeline.clean("word ".repeat(40), speech.size / DictationPipeline.SAMPLE_RATE.toDouble())
            DictationPipeline.commitSegments(listOf("one two", "two three"))
        }
        before(); after()
        val cpuBefore = median(::before)
        val cpuAfter = median(::after)
        return Latency(cpuBefore, cpuAfter, cpuBefore, cpuAfter + DictationPipeline.TAIL_MS)
    }

    private fun median(block: () -> Unit): Double {
        val samples = DoubleArray(11) {
            val t = System.nanoTime()
            block()
            (System.nanoTime() - t) / 1_000_000.0
        }
        return samples.sorted()[samples.size / 2]
    }

    private fun fmt(ms: Double) = String.format(java.util.Locale.US, "%.2f", ms)

    private fun dbfsPeak(dbfs: Double) =
        (32767.0 * Math.pow(10.0, dbfs / 20.0)).toInt().coerceIn(1, 32767)

    /** Previous normalizer: aim at 20000 and never multiply by more than 16. */
    private fun legacyNormalize(pcm: ShortArray): FloatArray {
        var peak = 0
        for (v in pcm) {
            val a = kotlin.math.abs(v.toInt())
            if (a > peak) peak = a
        }
        if (peak < 40) return FloatArray(pcm.size)
        val gain = if (peak < 20_000) min(16f, 20_000f / peak) else 1f
        return FloatArray(pcm.size) { (pcm[it] * gain).coerceIn(-32767f, 32767f) / 32768f }
    }

    private fun burstsAtLeast(samples: FloatArray, floor: Float): Int {
        val window = DictationPipeline.VAD_WINDOW
        var count = 0
        var inside = false
        var i = 0
        while (i + window <= samples.size) {
            var peak = 0f
            for (s in i until i + window) peak = maxOf(peak, kotlin.math.abs(samples[s]))
            val loud = peak >= floor
            if (loud && !inside) count++
            inside = loud
            i += window
        }
        return count
    }

    /** A few voiced bursts with real gaps, so the noise floor is the gap and not the voice. */
    private fun speechBursts(peak: Int, count: Int = 6): ShortArray {
        val rate = DictationPipeline.SAMPLE_RATE
        val burst = rate * 2 / 10
        val gap = rate * 2 / 10
        val pcm = ShortArray(count * burst + (count - 1) * gap)
        var at = 0
        for (n in 0 until count) {
            for (i in 0 until burst) {
                val wave = kotlin.math.sin(i * 0.35)
                pcm[at + i] = (wave * peak).toInt().coerceIn(-32767, 32767).toShort()
            }
            at += burst + gap
        }
        return pcm
    }

    private fun attenuate(pcm: ShortArray, db: Int): ShortArray {
        val gain = Math.pow(10.0, -db / 20.0)
        return ShortArray(pcm.size) { (pcm[it] * gain).toInt().coerceIn(-32767, 32767).toShort() }
    }

    /** The previous detector: a frame counted only when its average amplitude was over 300. */
    private fun fixedBarDrops(pcm: ShortArray): Boolean {
        val window = DictationPipeline.VAD_WINDOW
        var loud = 0
        var i = 0
        while (i + window <= pcm.size) {
            var sum = 0L
            for (s in i until i + window) sum += kotlin.math.abs(pcm[s].toInt())
            if (sum / window > DictationPipeline.VAD_MEAN_ABS) loud++
            i += window
        }
        return loud < 4
    }
}
