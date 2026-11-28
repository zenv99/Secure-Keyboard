package app.securekeyboard.asr

import kotlin.math.ceil
import kotlin.math.min

/**
 * On-device dictation capture and text assembly. No Android types, so the release tail, the
 * silence trim, and the long-clip windows can be tested without a microphone or a model.
 *
 * Audio is 16 kHz mono PCM16, which is what whisper.cpp, the stream example, and the Android
 * example all consume. Speech boundaries use an energy VAD (20 ms frames). That stays inside
 * the app process: no Silero or WebRTC model is shipped.
 */
object DictationPipeline {
    const val SAMPLE_RATE = 16_000
    const val TAIL_MS = 400
    const val TAIL_SAMPLES = SAMPLE_RATE * TAIL_MS / 1000
    const val TAIL_NS = TAIL_MS * 1_000_000L
    /** Overlap kept when a hold crosses a whisper window, so a word on the cut is in both clips. */
    const val OVERLAP_SAMPLES = SAMPLE_RATE
    const val MAX_CHUNK_SECONDS = 28
    /** A hold must keep recording at least this long, including pauses. The service allows longer. */
    const val MIN_HOLD_SECONDS = 120
    /** A gap this long is a pause between phrases, not the end of the hold. */
    const val PAUSE_SPLIT_SAMPLES = SAMPLE_RATE * 350 / 1000
    const val WINDOW_SAMPLES = SAMPLE_RATE * 25
    /** At or under this length one whisper pass sees the whole clip (the model window is 30 s). */
    const val SINGLE_PASS_MAX_SAMPLES = SAMPLE_RATE * 29
    /** Decode a still-open phrase once it has been going this long, so release is only the tail. */
    const val STREAM_WINDOW_SAMPLES = SAMPLE_RATE * 8
    const val VAD_WINDOW = SAMPLE_RATE / 50
    /** Old fixed bar. A quiet voice sits under this, so it is now only a ceiling. */
    const val VAD_MEAN_ABS = 300
    /**
     * Do not multiply a segment by more than this. 24 reaches a -30 dBFS phrase
     * (peak about 1036) up to [GAIN_TARGET_PEAK] without turning room hiss into speech.
     */
    const val GAIN_CAP = 24f
    /** -3 dBFS on the 16-bit scale: 32768 * 10^(-3/20). Clipped at full scale. */
    const val GAIN_TARGET_PEAK = 23_198
    /** Below this peak the buffer is silence and is not amplified. */
    const val SILENCE_PEAK = 40
    /** Shorter than this is a click, not a word. */
    private const val MIN_LOUD_WINDOWS = 4
    const val TRIM_LEAD_SAMPLES = SAMPLE_RATE / 2
    /** Was 300 ms. 500 ms keeps a soft final syllable and the release tail. */
    const val TRIM_TRAIL_SAMPLES = SAMPLE_RATE / 2

    fun wordsOf(text: String): List<String> = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun wordCount(text: String) = wordsOf(text).size

    /**
     * A one-token hallucination ("9") from a noise window. A real one-letter word is only "a" or "i".
     */
    fun isJunkHallucination(text: String): Boolean {
        val words = wordsOf(text)
        if (words.size != 1) return false
        val word = words[0].trim { !it.isLetterOrDigit() }
        if (word.length == 1 && word.lowercase() !in setOf("a", "i")) return true
        return word.isNotEmpty() && word.all { it.isDigit() }
    }

    /** One whisper window: floats in [-1, 1], plus the seconds of speech those floats came from. */
    class WhisperWindow(val samples: FloatArray, val seconds: Double)

    /**
     * The buffers [AsrService] passes to whisper. 16 kHz mono, PCM16 scaled by 1/32768,
     * with 0.3 s of leading silence so the first word is not on the clip edge.
     */
    fun whisperWindows(speech: ShortArray, split: Boolean = true): List<WhisperWindow> {
        if (speech.size < SAMPLE_RATE / 4) return emptyList()
        if (split) {
            val phrases = speechSegments(speech)
            if (phrases.size > 1) {
                return phrases.flatMap { range ->
                    val piece = speech.copyOfRange(range.first, range.last + 1)
                    whisperWindows(piece, split = false)
                }
            }
        }
        val ranges = if (speech.size <= SINGLE_PASS_MAX_SAMPLES) listOf(0 until speech.size)
            else windows(speech.size)
        val lead = SAMPLE_RATE * 3 / 10
        val out = ArrayList<WhisperWindow>()
        for (range in ranges) {
            val piece = speech.copyOfRange(range.first, range.last + 1)
            if (piece.size < SAMPLE_RATE / 4) continue
            val trimmed = trimSilence(piece) ?: continue
            if (trimmed.size < SAMPLE_RATE / 4) continue
            val body = normalizeForDecode(trimmed)
            out.add(WhisperWindow(FloatArray(lead) + body, trimmed.size / SAMPLE_RATE.toDouble()))
        }
        return out
    }

    fun norm(word: String) = word.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Encoder frames that cover [seconds] of audio. 0 means the full 30 s model window.
     * 50 frames per second. A window shorter than the clip drops the ending.
     * Floor of 640 (12.8 s): tighter windows previously looped on short clips.
     * Keep this in sync with whisper_decode.cpp.
     */
    fun audioContextFrames(seconds: Double): Int {
        val frames = ceil(seconds * 50.0).toInt() + 50
        val ctx = ((frames + 63) / 64) * 64
        val covered = maxOf(640, ctx)
        return if (covered >= 1500) 0 else covered
    }

    /** Previous budget: about 6 tokens per second, hard-capped. 0 in the new path means no cap. */
    fun legacyMaxTokens(seconds: Double) = min(220, maxOf(16, (seconds * 6.0).toInt() + 8))

    fun maxTokens(@Suppress("UNUSED_PARAMETER") seconds: Double) = 0

    fun legacyWordCap(seconds: Double) = (seconds * 4.0).toInt() + 6

    fun wordCap(seconds: Double) = (seconds * 8.0).toInt() + 16

    /** Last few words only. A long prompt makes the next window repeat itself. */
    fun carryPrompt(committed: String): String = wordsOf(committed).takeLast(8).joinToString(" ")

    /**
     * Append [next] after [previous], dropping a repeated word run from the one-second overlap.
     */
    fun joinChunk(previous: String, next: String): String {
        val a = wordsOf(previous)
        val b = wordsOf(next)
        if (a.isEmpty()) return b.joinToString(" ")
        if (b.isEmpty()) return a.joinToString(" ")
        var overlap = min(min(a.size, b.size), 8)
        while (overlap > 0) {
            val same = (0 until overlap).all { norm(a[a.size - overlap + it]) == norm(b[it]) }
            if (same) break
            overlap--
        }
        if (overlap > 0) return (a + b.drop(overlap)).joinToString(" ")
        // No exact overlap. The one-second overlap is decoded again with a word or two of different
        // lead-in ("It came out correctly" after "... came out correctly"), or a letter off. A run
        // of MIN_REPEAT_WORDS words that loosely matches the end of what is typed is the same
        // speech, so it is not typed twice. Zen, Nov 28: "came out correctly" came out twice.
        for (skip in 0..2) {
            var k = min(min(a.size, b.size - skip), 8)
            while (k >= MIN_REPEAT_WORDS) {
                if ((0 until k).all { looseSame(a[a.size - k + it], b[skip + it]) }) {
                    return (a + b.drop(skip + k)).joinToString(" ")
                }
                k--
            }
        }
        return (a + b).joinToString(" ")
    }

    fun addedWords(previous: String, chunkText: String): String {
        val prev = wordsOf(previous)
        val merged = wordsOf(joinChunk(previous, chunkText))
        return merged.drop(prev.size).joinToString(" ")
    }

    /** The first samples of a capture hold the microphone's start-up click, which whisper can hear as a word. */
    const val START_SKIP_SAMPLES = SAMPLE_RATE / 10

    /** How many of [read] fresh samples to drop from the front while [skipLeft] samples of the start-up click remain. */
    fun skipFromChunk(read: Int, skipLeft: Int): Int = min(read, skipLeft.coerceAtLeast(0))

    /** A repeated run shorter than this is never treated as an echo of what was already typed. */
    const val MIN_REPEAT_WORDS = 3

    private fun looseSame(a: String, b: String): Boolean {
        val x = norm(a)
        val y = norm(b)
        if (x == y) return true
        // One letter off counts as the same word (then / than, your / yours), but only from four letters up.
        if (x.length < 4 || y.length < 4 || kotlin.math.abs(x.length - y.length) > 1) return false
        var i = 0
        while (i < x.length && i < y.length && x[i] == y[i]) i++
        return when {
            x.length == y.length -> x.substring(i + 1) == y.substring(i + 1)
            x.length > y.length -> x.substring(i + 1) == y.substring(i)
            else -> x.substring(i) == y.substring(i + 1)
        }
    }

    /**
     * A result that arrives after the finger is up can repeat the end of what this hold already
     * typed: the tail decode hears the last sentence again, a word or letter different, so
     * [joinChunk] does not see an exact overlap. Returns the words of [next] that are not already
     * the end of [committed]; "" when all of it is. Only a run of [MIN_REPEAT_WORDS] words or more
     * counts, so a short "yes" or "no no" spoken twice is kept.
     */
    fun dropRepeatedTail(committed: String, next: String): String {
        val a = wordsOf(committed)
        val b = wordsOf(next)
        var k = min(a.size, b.size)
        while (k >= MIN_REPEAT_WORDS) {
            val same = (0 until k).all { looseSame(a[a.size - k + it], b[it]) }
            if (same) return b.drop(k).joinToString(" ")
            k--
        }
        return b.joinToString(" ")
    }

    fun commitSegments(parts: List<String>): String {
        var acc = ""
        for (part in parts) acc = joinChunk(acc, part)
        return acc
    }

    /**
     * Drops bracketed noise tags, collapses a phrase repeated more than twice, and refuses a
     * word rate no person speaks. The cap keeps a fast sentence; it only cuts a runaway decode.
     */
    fun clean(raw: String, seconds: Double): String {
        val noTags = raw.replace(Regex("\\[[^\\]]*]|\\([^)]*\\)"), " ")
        var words = wordsOf(noTags)
        for (n in 1..40) {
            if (n * 2 > words.size) break
            val out = ArrayList<String>()
            var i = 0
            while (i < words.size) {
                var reps = 1
                if (i + n <= words.size) {
                    while (i + (reps + 1) * n <= words.size &&
                        (0 until n).all { norm(words[i + it]) == norm(words[i + reps * n + it]) }) reps++
                }
                if (reps > 3) {
                    repeat(2) { r -> for (k in 0 until n) out.add(words[i + r * n + k]) }
                    i += reps * n
                } else {
                    out.add(words[i]); i++
                }
            }
            words = out
        }
        if (words.size >= 4 && words.size % 2 == 0) {
            val half = words.size / 2
            if ((0 until half).all { norm(words[it]) == norm(words[it + half]) }) words = words.take(half)
        }
        val cap = wordCap(seconds)
        if (words.size > cap) words = words.take(cap)
        return words.joinToString(" ")
    }

    fun rms(pcm: ShortArray): Int {
        if (pcm.isEmpty()) return 0
        var sum = 0.0
        for (sample in pcm) sum += sample.toDouble() * sample
        return kotlin.math.sqrt(sum / pcm.size).toInt()
    }

    fun voicedSeconds(pcm: ShortArray): Double {
        val threshold = activityThreshold(pcm)
        var loud = 0
        var i = 0
        while (i + VAD_WINDOW <= pcm.size) {
            if (loudWindow(pcm, i, threshold)) loud++
            i += VAD_WINDOW
        }
        return loud * 0.02
    }

    /**
     * Level that counts as voice in this clip.
     *
     * The noise floor is the quiet fifth of the 20 ms frames. Voice has to rise clearly
     * above that floor, and it never has to be louder than the old fixed bar of 300.
     * A clip that is only hiss returns a bar nothing can clear, so it is not decoded.
     */
    fun activityThreshold(pcm: ShortArray): Int {
        val frames = pcm.size / VAD_WINDOW
        if (frames <= 0) return Int.MAX_VALUE
        val energy = IntArray(frames)
        for (w in 0 until frames) energy[w] = windowMeanAbs(pcm, w * VAD_WINDOW)
        energy.sort()
        val noise = energy[(frames * 0.20f).toInt().coerceIn(0, frames - 1)]
        val peak = energy[((frames - 1) * 0.95f).toInt().coerceIn(0, frames - 1)]
        if (peak < 36) return Int.MAX_VALUE
        // No quiet gap. A steady loud signal is speech. A steady hiss is not.
        if (peak < noise * 2) {
            // A phrase cut out of a sentence is steady and not very loud. That is still speech.
            // Only a near-silent buffer is hiss.
            return if (peak >= 80) min(VAD_MEAN_ABS, maxOf(40, peak / 4)) else Int.MAX_VALUE
        }
        val fromNoise = (noise * 2.5f).toInt().coerceAtLeast(30)
        val fromPeak = (peak * 0.12f).toInt().coerceAtLeast(30)
        return min(VAD_MEAN_ABS, maxOf(fromNoise, fromPeak))
    }

    /**
     * Brings a quiet phrase up to a normal level. The multiplier stops at [GAIN_CAP],
     * and a near-silent buffer is left at zero so noise is not turned into a voice.
     */
    fun normalizeForDecode(pcm: ShortArray): FloatArray {
        var peak = 0
        for (v in pcm) {
            val a = kotlin.math.abs(v.toInt())
            if (a > peak) peak = a
        }
        if (peak < SILENCE_PEAK) return FloatArray(pcm.size)
        val gain = if (peak < GAIN_TARGET_PEAK) min(GAIN_CAP, GAIN_TARGET_PEAK.toFloat() / peak) else 1f
        return FloatArray(pcm.size) { (pcm[it] * gain).coerceIn(-32767f, 32767f) / 32768f }
    }

    /**
     * Keeps [leadSamples] before the first loud frame and [trailSamples] after the last.
     * Null when the clip is only background noise (whisper would invent a word).
     */
    fun trimSilence(
        pcm: ShortArray,
        trailSamples: Int = TRIM_TRAIL_SAMPLES,
        leadSamples: Int = TRIM_LEAD_SAMPLES,
    ): ShortArray? {
        val threshold = activityThreshold(pcm)
        var first = -1
        var last = -1
        var loud = 0
        var i = 0
        while (i + VAD_WINDOW <= pcm.size) {
            if (loudWindow(pcm, i, threshold)) {
                if (first < 0) first = i
                last = i + VAD_WINDOW
                loud++
            }
            i += VAD_WINDOW
        }
        if (first < 0 || loud < MIN_LOUD_WINDOWS) return null
        val from = maxOf(0, first - leadSamples)
        val to = min(pcm.size, last + trailSamples)
        return pcm.copyOfRange(from, to)
    }

    /**
     * Phrases separated by a pause. Whisper ends a no-timestamp decode at the first
     * pause and then skips the rest of that window, so each phrase is transcribed
     * on its own. The ranges include a little audio before and after the voice.
     */
    fun speechSegments(pcm: ShortArray, gapSamples: Int = PAUSE_SPLIT_SAMPLES): List<IntRange> {
        if (pcm.isEmpty()) return emptyList()
        val threshold = activityThreshold(pcm)
        val loudAt = ArrayList<Int>()
        var i = 0
        while (i + VAD_WINDOW <= pcm.size) {
            if (loudWindow(pcm, i, threshold)) loudAt.add(i)
            i += VAD_WINDOW
        }
        if (loudAt.size < MIN_LOUD_WINDOWS) return emptyList()
        val ranges = ArrayList<IntRange>()
        var start = loudAt[0]
        var prev = loudAt[0]
        for (at in loudAt) {
            if (at - (prev + VAD_WINDOW) > gapSamples) {
                ranges.add(padded(pcm.size, start, prev + VAD_WINDOW))
                start = at
            }
            prev = at
        }
        ranges.add(padded(pcm.size, start, prev + VAD_WINDOW))
        return ranges
    }

    /**
     * How much of [pcm] can be decoded while the button is still down.
     * A finished phrase is ready. A phrase that never pauses is cut at [STREAM_WINDOW_SAMPLES].
     * Zero means keep listening. The caller leaves an overlap for the next piece.
     */
    fun streamCut(pcm: ShortArray): Int {
        if (pcm.size < SAMPLE_RATE / 2) return 0
        val threshold = activityThreshold(pcm)
        val loud = ArrayList<Int>()
        var at = 0
        while (at + VAD_WINDOW <= pcm.size) {
            if (windowMeanAbs(pcm, at) > threshold) loud.add(at)
            at += VAD_WINDOW
        }
        // No voice yet. Keep the samples. Dropping them here threw away a quiet or
        // not-yet-classified clip before the final decode.
        if (loud.isEmpty()) return 0
        var phraseStart = loud[0]
        var phraseEnd = loud[0] + VAD_WINDOW
        var previousEnd = -1
        var prev = loud[0]
        for (frame in loud) {
            if (frame - (prev + VAD_WINDOW) > PAUSE_SPLIT_SAMPLES) {
                previousEnd = phraseEnd
                phraseStart = frame
            }
            phraseEnd = frame + VAD_WINDOW
            prev = frame
        }
        if (pcm.size - phraseEnd >= PAUSE_SPLIT_SAMPLES) return phraseEnd
        if (previousEnd > 0) return previousEnd
        if (phraseEnd - phraseStart >= STREAM_WINDOW_SAMPLES) {
            return (phraseStart + STREAM_WINDOW_SAMPLES).coerceAtMost(pcm.size)
        }
        return 0
    }

    private fun padded(length: Int, from: Int, to: Int): IntRange {
        val start = maxOf(0, from - TRIM_LEAD_SAMPLES)
        val end = min(length, to + TRIM_TRAIL_SAMPLES)
        return start until end
    }

    /**
     * Overlapping windows for a clip that would not fit in one 30 s whisper pass.
     * Each range is exclusive at the end. A short clip is a single window.
     */
    fun windows(
        sampleCount: Int,
        windowSamples: Int = WINDOW_SAMPLES,
        overlapSamples: Int = OVERLAP_SAMPLES,
    ): List<IntRange> {
        if (sampleCount <= 0) return emptyList()
        if (sampleCount <= windowSamples) return listOf(0 until sampleCount)
        val step = maxOf(1, windowSamples - overlapSamples)
        val out = ArrayList<IntRange>()
        var start = 0
        while (start < sampleCount) {
            val end = min(sampleCount, start + windowSamples)
            out.add(start until end)
            if (end == sampleCount) break
            start += step
        }
        return out
    }

    fun readWavPcm16Mono(bytes: ByteArray): ShortArray {
        require(bytes.size > 44) { "wav too small" }
        fun text(at: Int) = bytes.decodeToString(at, at + 4)
        require(text(0) == "RIFF" && text(8) == "WAVE") { "not a wav" }
        var pos = 12
        var channels = 0
        var rate = 0
        var bits = 0
        var data: ShortArray? = null
        while (pos + 8 <= bytes.size) {
            val id = text(pos)
            val size = le32(bytes, pos + 4)
            val start = pos + 8
            if (start + size > bytes.size) break
            if (id == "fmt ") {
                channels = le16(bytes, start + 2)
                rate = le32(bytes, start + 4)
                bits = le16(bytes, start + 14)
            } else if (id == "data") {
                val n = size / 2
                data = ShortArray(n) { i ->
                    val o = start + i * 2
                    ((bytes[o].toInt() and 0xff) or (bytes[o + 1].toInt() shl 8)).toShort()
                }
            }
            pos = start + size + (size and 1)
        }
        require(channels == 1 && rate == SAMPLE_RATE && bits == 16) {
            "need 16 kHz mono PCM16, got $rate Hz $channels ch $bits bit"
        }
        return data ?: error("wav has no data chunk")
    }

    private fun windowMeanAbs(pcm: ShortArray, start: Int): Int {
        val end = min(pcm.size, start + VAD_WINDOW)
        if (end <= start) return 0
        var sum = 0L
        for (i in start until end) sum += kotlin.math.abs(pcm[i].toInt())
        return (sum / (end - start)).toInt()
    }

    private fun loudWindow(pcm: ShortArray, start: Int, threshold: Int): Boolean =
        windowMeanAbs(pcm, start) > threshold

    private fun le16(b: ByteArray, at: Int) = (b[at].toInt() and 0xff) or (b[at + 1].toInt() shl 8)

    private fun le32(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8) or
            ((b[at + 2].toInt() and 0xff) shl 16) or ((b[at + 3].toInt() and 0xff) shl 24)
}

/**
 * PCM gathered while the mic key is held, plus the short read after release.
 * The microphone is closed by the caller once [snapshot] has been taken.
 */
class PcmCapture(capacity: Int) {
    private var buffer = ShortArray(capacity)
    var count = 0
        private set

    /**
     * Copies [read] samples from the start of [incoming].
     * Returns a finished chunk when the buffer would pass one whisper window, keeping
     * [DictationPipeline.OVERLAP_SAMPLES] so the next chunk still contains the boundary.
     */
    fun append(incoming: ShortArray, read: Int): ShortArray? {
        var flushed: ShortArray? = null
        if (count + read > buffer.size) {
            flushed = buffer.copyOf(count)
            val keep = min(count, DictationPipeline.OVERLAP_SAMPLES)
            val next = ShortArray(buffer.size)
            if (keep > 0) System.arraycopy(buffer, count - keep, next, 0, keep)
            buffer.fill(0)
            buffer = next
            count = keep
        }
        System.arraycopy(incoming, 0, buffer, count, read)
        count += read
        return flushed
    }

    fun snapshot(): ShortArray = buffer.copyOf(count)

    fun wipe() {
        buffer.fill(0)
        count = 0
    }
}
