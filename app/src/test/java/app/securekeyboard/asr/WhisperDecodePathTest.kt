// SPDX-License-Identifier: GPL-3.0-only
package app.securekeyboard.asr

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The phone and this test build whisper's input the same way: 16 kHz mono PCM16,
 * scaled by 1/32768, then the shared decode settings in whisper_decode.cpp.
 */
class WhisperDecodePathTest {
    @Test fun pcm16IsScaledIntoTheWhisperRange() {
        val pcm = ShortArray(DictationPipeline.SAMPLE_RATE) { 16_000 }
        val windows = DictationPipeline.whisperWindows(pcm, split = false)
        assertTrue(windows.isNotEmpty())
        val peak = windows.maxOf { window -> window.samples.maxOf { abs(it) } }
        // 16000 is raised to the -3 dBFS target, then divided by 32768.
        assertEquals(DictationPipeline.GAIN_TARGET_PEAK.toFloat() / 32_768f, peak, 0.02f)
        assertTrue(peak <= 1f)
    }

    @Test fun aLoneDigitIsNotDictation() {
        assertTrue(DictationPipeline.isJunkHallucination("9"))
        assertTrue(DictationPipeline.isJunkHallucination("9."))
        assertTrue(!DictationPipeline.isJunkHallucination("a"))
        assertTrue(!DictationPipeline.isJunkHallucination("the cat"))
    }

    @Test fun bundledModelOnTheJfkClipKeepsWordErrorUnder015() {
        val root = repoRoot()
        val model = File(root, "app/src/main/assets/asr/model.bin")
        assertTrue(model.isFile && model.length() > 1_000_000, "bundled whisper model is missing at ${model.path}")
        val wav = File(root, "third_party/whisper.cpp/samples/jfk.wav")
        val pcm = DictationPipeline.readWavPcm16Mono(wav.readBytes())
        assertEquals(16_000 * 11, pcm.size, "JFK clip must be 11 s of 16 kHz mono")
        val windows = DictationPipeline.whisperWindows(pcm)
        assertTrue(windows.isNotEmpty(), "the clip produced no whisper window")
        val peak = windows.maxOf { window -> window.samples.maxOf { abs(it) } }
        assertTrue(peak in 0.05f..1f, "floats left the whisper range: peak=$peak")
        val decoder = hostDecoder(root)
        var text = ""
        for (window in windows) {
            val samples = File.createTempFile("sk-whisper", ".f32")
            samples.writeBytes(floatBytes(window.samples))
            val process = ProcessBuilder(decoder.absolutePath, model.absolutePath, samples.absolutePath)
                .start()
            val output = process.inputStream.readBytes().decodeToString()
            val errors = process.errorStream.readBytes().decodeToString()
            val code = process.waitFor()
            samples.delete()
            assertEquals(0, code, errors)
            val piece = DictationPipeline.clean(output, window.seconds)
            if (!DictationPipeline.isJunkHallucination(piece)) text = DictationPipeline.joinChunk(text, piece)
        }
        val reference = (
            "and so my fellow americans ask not what your country can do for you " +
                "ask what you can do for your country"
            ).split(" ")
        val heard = text.lowercase().split(Regex("[^a-z0-9']+")).filter { it.isNotEmpty() }
        val wer = wordErrorRate(reference, heard)
        println("JFK transcript=$text WER=$wer")
        assertTrue(wer < 0.15, "WER $wer transcript=$text")
    }

    private fun hostDecoder(root: File): File {
        val built = File(root, "asr/build/host/sk-whisper-decode")
        if (!built.canExecute()) {
            val script = File(root, "securekeyboard-project/ci/build_whisper_decode.sh")
            val process = ProcessBuilder("bash", script.absolutePath)
                .directory(root)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.readBytes().decodeToString()
            val code = process.waitFor()
            assertEquals(0, code, output.take(2000))
        }
        assertTrue(built.canExecute(), "host decoder was not built")
        return built
    }

    private fun floatBytes(samples: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    private fun wordErrorRate(reference: List<String>, heard: List<String>): Double {
        val rows = IntArray(heard.size + 1) { it }
        for (i in reference.indices) {
            val next = IntArray(heard.size + 1)
            next[0] = i + 1
            for (j in heard.indices) {
                val cost = if (reference[i] == heard[j]) 0 else 1
                next[j + 1] = minOf(rows[j + 1] + 1, next[j] + 1, rows[j] + cost)
            }
            next.copyInto(rows)
        }
        return rows[heard.size].toDouble() / reference.size.coerceAtLeast(1)
    }

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(5) {
            if (File(dir, "settings.gradle").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return File(System.getProperty("user.dir") ?: ".")
    }
}
