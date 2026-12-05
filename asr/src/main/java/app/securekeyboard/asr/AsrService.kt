package app.securekeyboard.asr

import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import java.util.concurrent.Executors

/**
 * Push-to-talk speech recognition, fully on device, in its own process (":asr").
 *
 * Protocol (Messenger): client sends MSG_START with replyTo set, holds, then sends MSG_STOP.
 * The service replies with one MSG_FINAL per audio chunk (KEY_TEXT, KEY_LAST) or MSG_ERROR (KEY_CODE).
 * The last reply of a session always has KEY_LAST = true, so the client can always reset.
 *
 * Privacy: audio exists only in memory while the key is held, plus a 400 ms tail after release,
 * and is dropped after transcription. The microphone is closed as soon as that tail is read.
 * Neither audio nor recognised text is ever written to disk or to the log.
 */
class AsrService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private var recorder: Recorder? = null // main thread only
    private var startToken = 0 // newest press; older retry loops give up
    private var pendingStart = false // MSG_START received, microphone not open yet (main thread only)
    private var pendingClient: Messenger? = null
    private var whisper: WhisperBridge? = null // worker thread only
    private var whisperPath = "" // model file the loaded whisper came from (worker thread only)
    private var startLanguage = LANGUAGE // language of the newest MSG_START (main thread only)
    // Language of the current hold: "en" uses the built-in model, anything else (or "auto") a voice pack.
    @Volatile private var sessionLanguage = LANGUAGE
    // Worker thread. Reset when a hold starts. Timings only, never audio or text.
    private var loadMs = 0L
    private var holdDecodeMs = 0L
    private var releaseDecodeMs = 0L
    @Volatile private var stopAt = 0L

    private val idleUnload = Runnable { worker.execute { closeWhisper() } }

    private val incoming = Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            MSG_START -> {
                startLanguage = DictationLanguages.sanitize(message.data?.getString(KEY_LANGUAGE))
                pendingStart = true; startToken++; handleStart(message.replyTo, startToken); true
            }
            MSG_STOP -> {
                stopAt = System.currentTimeMillis()
                // Released before the microphone was even opened (fast tap / retry window): cancel that start, otherwise
                // the recorder would start later with nobody left to stop it and keep the microphone busy.
                if (pendingStart) {
                    pendingStart = false
                    pendingClient?.let { reply(it, MSG_FINAL, last = true, meta = "released before the microphone opened") }
                    pendingClient = null
                }
                recorder?.stop()
                true
            }
            MSG_WARM -> { worker.execute { warmModel() }; true }
            else -> false
        }
    }
    private val messenger by lazy { Messenger(incoming) }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onUnbind(intent: Intent?): Boolean {
        // Client is gone (keyboard closed or killed): never keep the microphone open.
        recorder?.cancel()
        return false
    }

    private fun handleStart(client: Messenger?, token: Int, attempt: Int = 0) {
        if (client == null) return
        if (!pendingStart || token != startToken) return // released or superseded while waiting: this start was cancelled
        pendingClient = client
        if (recorder != null) {
            // A new hold must not wait out the previous recording. Cancel it and open the mic again.
            recorder?.cancel()
            if (attempt < 8) main.postDelayed({ handleStart(client, token, attempt + 1) }, 40)
            else { pendingStart = false; pendingClient = null; reply(client, MSG_ERROR, code = ERR_AUDIO) }
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingStart = false; pendingClient = null
            reply(client, MSG_ERROR, code = ERR_NO_PERMISSION)
            return
        }
        main.removeCallbacks(idleUnload)
        loadMs = 0L
        holdDecodeMs = 0L
        releaseDecodeMs = 0L
        pendingStart = false
        pendingClient = null
        val created = try {
            Recorder(client)
        } catch (_: Exception) {
            reply(client, MSG_ERROR, code = ERR_AUDIO)
            return
        }
        recorder = created
        // Load the model while the user is still speaking, to hide start-up latency.
        // A test clip (CI dictation gates) decodes with no personal words, so gate results stay comparable.
        val testClip = created.usesTestClip
        val language = startLanguage
        worker.execute {
            sessionLanguage = language
            // The personal word list is English only.
            vocabulary = if (testClip || language != LANGUAGE) emptyList() else loadVocabulary()
            try { ensureWhisper() } catch (_: AsrException) { /* reported when transcribing */ }
        }
        created.start()
    }

    private inner class Recorder(private val client: Messenger) {
        private val record: AudioRecord?
        private val injected: ShortArray?
        private val effects = ArrayList<android.media.audiofx.AudioEffect>()
        @Volatile private var running = true
        @Volatile private var cancelled = false
        // Worker thread only. Previous windows of this hold, used as a short prompt. Never logged.
        private var sessionText = ""
        val usesTestClip: Boolean get() = injected != null

        init {
            val fromFile = injectedClip()
            injected = fromFile
            if (fromFile != null) {
                record = null
            } else {
                val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minBuffer <= 0) throw IllegalStateException()
                val opened = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 4
                )
                if (opened.state != AudioRecord.STATE_INITIALIZED) {
                    opened.release()
                    throw IllegalStateException()
                }
                // VOICE_RECOGNITION is the speech source. AGC lifts a quiet voice before
                // we see the samples. The noise suppressor is left off: on this path it
                // was cutting the same soft speech the normalizer is meant to keep.
                val session = opened.audioSessionId
                if (AutomaticGainControl.isAvailable()) {
                    AutomaticGainControl.create(session)?.let { it.enabled = true; effects.add(it) }
                }
                record = opened
            }
        }

        fun start() {
            Thread({ loop() }, "asr-record").start()
        }

        fun stop() { running = false }

        fun cancel() { cancelled = true; running = false }

        private var pending = ShortArray(0)
        private var captured = ShortArray(0)

        private fun loop() {
            val chunk = ShortArray(SAMPLE_RATE / 10) // 100 ms
            var total = 0L
            var failed = false
            val file = injected
            try {
                if (file == null) record?.startRecording()
                reply(client, MSG_STARTED) // capture has really begun: the user may speak
                if (file != null) {
                    failed = readInjected(file, chunk)
                } else while (running && !failed) {
                    val read = record!!.read(chunk, 0, chunk.size)
                    if (read < 0) { failed = true; break }
                    if (read == 0) continue
                    takeSamples(chunk, read)
                    total += read
                    if (total > SAMPLE_RATE.toLong() * MAX_HOLD_SECONDS) running = false // stuck-key safety
                }
                // Finger is up, but AudioRecord.stop() discards samples the HAL already captured,
                // and the last syllable is often still arriving. Keep the mic for the tail only.
                // A test clip already included its own tail inside readInjected.
                if (file == null && !cancelled && !failed) {
                    val deadline = System.nanoTime() + DictationPipeline.TAIL_NS
                    while (!cancelled && System.nanoTime() < deadline) {
                        val read = record!!.read(chunk, 0, chunk.size)
                        if (read < 0) break // keep what we already have
                        if (read == 0) continue
                        takeSamples(chunk, read, flush = false)
                    }
                }
            } catch (_: Exception) {
                failed = true
            } finally {
                try { record?.stop() } catch (_: Exception) { }
                effects.forEach { try { it.release() } catch (_: Exception) { } }
                effects.clear()
                record?.release()
            }
            main.post { if (recorder === this) recorder = null }
            android.util.Log.i(
                "SecureKeyboard.Dictate",
                "captured samples=" + captured.size + " rms=" + DictationPipeline.rms(captured)
                    + " failed=" + failed + " cancelled=" + cancelled,
            )
            when {
                cancelled -> pending.fill(0)
                failed -> reply(client, MSG_ERROR, code = ERR_AUDIO)
                else -> submit(pending.copyOf(), last = true, full = captured.copyOf())
            }
            pending.fill(0)
            pending = ShortArray(0)
            captured.fill(0)
            captured = ShortArray(0)
        }

        /** Appends samples and, while the finger is down, decodes each finished phrase. */
        private fun takeSamples(chunk: ShortArray, read: Int, flush: Boolean = true) {
            val next = ShortArray(pending.size + read)
            pending.copyInto(next)
            chunk.copyInto(next, pending.size, 0, read)
            pending.fill(0)
            pending = next
            val all = ShortArray(captured.size + read)
            captured.copyInto(all)
            chunk.copyInto(all, captured.size, 0, read)
            captured.fill(0)
            captured = all
            if (!flush) return
            val cut = DictationPipeline.streamCut(pending)
            if (cut <= DictationPipeline.OVERLAP_SAMPLES) return
            submit(pending.copyOf(cut), last = false)
            val keepFrom = DictationPipeline.streamKeepFrom(pending, cut)
            val rest = pending.copyOfRange(keepFrom, pending.size)
            pending.fill(0)
            pending = rest
        }

        /** Reads a test clip at 100 ms per step, and only while the button is still held. */
        private fun readInjected(file: ShortArray, chunk: ShortArray): Boolean {
            var index = 0
            var total = 0L
            while (running) {
                if (index >= file.size) {
                    try { Thread.sleep(100) } catch (_: InterruptedException) { }
                    continue
                }
                val n = minOf(chunk.size, file.size - index)
                file.copyInto(chunk, 0, index, index + n)
                index += n
                takeSamples(chunk, n)
                total += n
                if (total > SAMPLE_RATE.toLong() * MAX_HOLD_SECONDS) running = false
                try { Thread.sleep(100) } catch (_: InterruptedException) { }
            }
            if (!cancelled) {
                val tailEnd = minOf(file.size, index + DictationPipeline.TAIL_SAMPLES)
                while (index < tailEnd) {
                    val n = minOf(chunk.size, tailEnd - index)
                    file.copyInto(chunk, 0, index, index + n)
                    index += n
                    takeSamples(chunk, n, flush = false)
                }
            }
            return false
        }

        private fun injectedClip(): ShortArray? {
            val candidates = ArrayList<java.io.File>()
            candidates.add(java.io.File(filesDir, "sk-dictation.wav"))
            val deviceProtected = applicationInfo.deviceProtectedDataDir
            if (!deviceProtected.isNullOrEmpty()) {
                candidates.add(java.io.File(deviceProtected, "files/sk-dictation.wav"))
            }
            val credential = applicationInfo.dataDir
            if (!credential.isNullOrEmpty()) {
                candidates.add(java.io.File(credential, "files/sk-dictation.wav"))
            }
            candidates.add(java.io.File("/data/local/tmp/sk-dictation.wav"))
            for (file in candidates) {
                if (!file.isFile) continue
                try {
                    val pcm = DictationPipeline.readWavPcm16Mono(file.readBytes())
                    android.util.Log.i(
                        "SecureKeyboard.Dictate",
                        "recorder start injected=true samples=" + pcm.size
                            + " rms=" + DictationPipeline.rms(pcm)
                            + " file=" + file.absolutePath,
                    )
                    return pcm
                } catch (e: Exception) {
                    android.util.Log.i(
                        "SecureKeyboard.Dictate",
                        "inject unreadable file=" + file.absolutePath
                            + " " + e.javaClass.simpleName + " " + e.message,
                    )
                }
            }
            android.util.Log.i("SecureKeyboard.Dictate", "recorder start injected=false samples=-1 rms=-1 file=none")
            return null
        }

        private fun submit(pcm: ShortArray, last: Boolean, full: ShortArray? = null) {
            worker.execute {
                // Earlier windows can be decoded before the model is loaded and then discarded.
                // If they produced no words, the release must decode the whole capture, not the tail.
                var audio = pcm
                if (last && full != null && full.size > audio.size && sessionText.isBlank()) audio = full
                var text = ""
                var meta = "clip=" + String.format(java.util.Locale.US, "%.1f", audio.size / SAMPLE_RATE.toDouble()) + "s too-short"
                val startedAt = System.currentTimeMillis()
                if (audio.size >= MIN_SAMPLES) {
                    try {
                        val engine = ensureWhisper()
                        val silent = audio.all { it.toInt() == 0 }
                        val level = DictationPipeline.rms(audio)
                        android.util.Log.i(
                            "SecureKeyboard.Dictate",
                            "decode source=" + (if (audio === full) "full" else "pending")
                                + " samples=" + audio.size
                                + " captured=" + (full?.size ?: audio.size),
                        )
                        // Energy VAD: drop leading and trailing silence, but keep a soft ending.
                        var speech = DictationPipeline.trimSilence(audio)
                        // Only a hold that has typed nothing yet may fall back to the whole capture.
                        // Otherwise the release decoded every phrase of the hold a second time.
                        if (speech == null && last && full != null && full.size > audio.size && sessionText.isBlank()) {
                            speech = DictationPipeline.trimSilence(full)
                        }
                        if (speech == null && level > 80) {
                            android.util.Log.i("SecureKeyboard.Dictate", "vad dropped audible audio rms=$level, using the buffer")
                            speech = audio
                        }
                        val segments = if (speech == null) 0 else DictationPipeline.speechSegments(speech).size
                        android.util.Log.i(
                            "SecureKeyboard.Dictate",
                            "submit last=$last samples=${audio.size} rms=$level speech=${speech?.size ?: 0} segments=$segments",
                        )
                        if (silent) {
                            meta = "all-zero audio (mic blocked)"
                            reply(client, MSG_ERROR, code = ERR_SILENT)
                        } else if (speech == null) {
                            // nothing but background noise: Whisper would invent words ("you"), so type nothing
                            meta = "only background noise, clip=" + String.format(java.util.Locale.US, "%.1f", audio.size / SAMPLE_RATE.toDouble()) + "s"
                            if (last && sessionText.isBlank()) reply(client, MSG_ERROR, code = ERR_NO_SPEECH)
                        } else {
                            val prompt = DictationPipeline.carryPrompt(sessionText)
                            val tModel = System.currentTimeMillis()
                            text = transcribeSpeech(engine, speech, prompt)
                            if (DictationPipeline.isJunkHallucination(text)) text = ""
                            val decodeMs = System.currentTimeMillis() - tModel
                            if (last) releaseDecodeMs += decodeMs else holdDecodeMs += decodeMs
                            val delta = DictationPipeline.addedWords(sessionText, text)
                            sessionText = DictationPipeline.joinChunk(sessionText, text)
                            text = delta
                            meta = String.format(java.util.Locale.US,
                                "clip=%.1fs voiced=%.1fs words=%d model-wait=%dms transcribe=%dms load=%d hold_decode=%d release_decode=%d tail=%d",
                                audio.size / SAMPLE_RATE.toDouble(), DictationPipeline.voicedSeconds(speech), DictationPipeline.wordCount(text),
                                tModel - startedAt, decodeMs, loadMs, holdDecodeMs, releaseDecodeMs, DictationPipeline.TAIL_MS)
                            if (text.isBlank() && last && sessionText.isBlank()) reply(client, MSG_ERROR, code = ERR_NO_SPEECH)
                        }
                    } catch (e: AsrException) {
                        android.util.Log.i("SecureKeyboard.Dictate", "stage failed last=$last ${e.javaClass.simpleName} ${e.message}")
                        if (last) reply(client, MSG_ERROR, code = e.code)
                    } catch (e: Exception) {
                        android.util.Log.i("SecureKeyboard.Dictate", "stage failed last=$last ${e.javaClass.simpleName} ${e.message}")
                        // A mid-hold failure must not cancel the rest of the recording.
                        if (last) reply(client, MSG_ERROR, code = ERR_AUDIO)
                    } catch (e: Throwable) {
                        android.util.Log.i("SecureKeyboard.Dictate", "stage failed last=$last ${e.javaClass.simpleName} ${e.message}")
                        if (last) reply(client, MSG_ERROR, code = ERR_AUDIO)
                    }
                }
                audio.fill(0)
                pcm.fill(0)
                if (last) {
                    sessionText = ""
                    if (stopAt > 0) {
                        android.util.Log.i(
                            "SecureKeyboard.Dictate",
                            "release-to-text ms=" + (System.currentTimeMillis() - stopAt),
                        )
                    }
                }
                reply(client, MSG_FINAL, text = text, last = last, meta = meta)
                main.removeCallbacks(idleUnload)
                main.postDelayed(idleUnload, IDLE_UNLOAD_MS)
            }
        }
    }

    // worker thread only
    private fun ensureWhisper(): WhisperBridge {
        val started = System.currentTimeMillis()
        // English: the model built into the APK. Other languages: the imported voice pack.
        val file = if (sessionLanguage == LANGUAGE) ModelStore(this).ensure()
            else VoicePacks.modelFor(this, sessionLanguage) ?: throw AsrException(ERR_NO_MODEL)
        whisper?.let { if (whisperPath == file.path) return it }
        closeWhisper()
        if (!WhisperBridge.available) throw AsrException(ERR_NATIVE)
        val engine = WhisperBridge()
        if (!engine.load(file.path)) throw AsrException(ERR_MODEL_LOAD)
        whisper = engine
        whisperPath = file.path
        loadMs = System.currentTimeMillis() - started
        return engine
    }

    /** Load the model and run one short decode when the keyboard is shown. Does not open the mic. */
    private fun warmModel() {
        try {
            val engine = ensureWhisper()
            val tone = FloatArray(SAMPLE_RATE / 2) { i -> kotlin.math.sin(i * 0.2).toFloat() * 0.05f }
            engine.transcribe(tone, sessionLanguage, threads(), "")
        } catch (_: AsrException) {
        } catch (_: Exception) {
        }
    }

    /**
     * One whisper pass when the clip fits in the 30 s window. Longer audio is overlapping
     * windows with the previous text as a short prompt, then joined in order.
     */
    private fun transcribeSpeech(engine: WhisperBridge, speech: ShortArray, prompt: String, split: Boolean = true): String {
        if (split) {
            val phrases = DictationPipeline.speechSegments(speech)
            if (phrases.size > 1) {
                var joined = ""
                for (phrase in phrases) {
                    val piece = speech.copyOfRange(phrase.first, phrase.last + 1)
                    if (piece.size < MIN_SAMPLES) continue
                    val part = transcribeSpeech(
                        engine, piece,
                        DictationPipeline.carryPrompt(if (joined.isBlank()) prompt else joined),
                        split = false,
                    )
                    if (part.isNotBlank()) joined = DictationPipeline.joinChunk(joined, part)
                    piece.fill(0)
                }
                return joined
            }
        }
        val ranges = if (speech.size <= DictationPipeline.SINGLE_PASS_MAX_SAMPLES) listOf(0 until speech.size)
            else DictationPipeline.windows(speech.size)
        var text = transcribeRanges(engine, speech, ranges, prompt)
        val seconds = speech.size / SAMPLE_RATE.toDouble()
        // One extra pass only when the first pass heard voice and typed nothing.
        // Repeating the whole clip, then again in short windows, was the multi-second pause after release.
        if (ranges.size == 1 && seconds >= 0.8 && DictationPipeline.wordCount(text) == 0
            && DictationPipeline.voicedSeconds(speech) >= 0.4) {
            val body = normalizedFloats(speech)
            val lead = FloatArray(SAMPLE_RATE * 3 / 10)
            val pad = FloatArray(SAMPLE_RATE / 2)
            val padded = pad + lead + body + pad
            body.fill(0f)
            val retry = DictationPipeline.clean(
                engine.transcribe(padded, sessionLanguage, threads(), withVocabulary(prompt)), seconds,
            )
            padded.fill(0f)
            if (DictationPipeline.wordCount(retry) > DictationPipeline.wordCount(text)) text = retry
        }
        return text
    }

    /** Worker thread only. The user's own dictation words for this hold. Never logged. */
    private var vocabulary: List<String> = emptyList()

    /** Read fresh each hold: the keyboard process writes the list. A missing file is an empty list. */
    private fun loadVocabulary(): List<String> = try {
        DictationVocabulary.reload(filesDir)
        DictationVocabulary.promptWords(filesDir)
    } catch (_: Exception) {
        emptyList()
    }

    private fun withVocabulary(carry: String): String = DictationPipeline.biasPrompt(vocabulary, carry)

    private fun transcribeRanges(
        engine: WhisperBridge, pcm: ShortArray, ranges: List<IntRange>, prompt: String,
    ): String {
        var committed = ""
        // ranges is only used to decide whether this was one window. The samples themselves
        // come from whisperWindows, which is also what the host unit test feeds the model.
        if (ranges.isEmpty()) return ""
        for (window in DictationPipeline.whisperWindows(pcm, split = false)) {
            val carry = DictationPipeline.carryPrompt(if (committed.isBlank()) prompt else committed)
            val raw = engine.transcribe(window.samples, sessionLanguage, threads(), withVocabulary(carry))
            var text = DictationPipeline.clean(raw, window.seconds)
            window.samples.fill(0f)
            if (DictationPipeline.isJunkHallucination(text)) text = ""
            if (text.isNotBlank()) committed = DictationPipeline.joinChunk(committed, text)
        }
        return committed
    }

    /** Samples as floats. Quiet speech is raised, and a noise floor is not. */
    private fun normalizedFloats(pcm: ShortArray): FloatArray = DictationPipeline.normalizeForDecode(pcm)

    // worker thread only
    private fun closeWhisper() {
        whisper?.close()
        whisper = null
        whisperPath = ""
    }

    // whisper.cpp's stream example uses min(4, cores). Capping here keeps a short decode on the
    // big cores instead of waking every little core. Explicit affinity is not set.
    private fun threads() = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

    private fun reply(target: Messenger, what: Int, text: String = "", code: Int = 0, last: Boolean = false, meta: String = "") {
        val response = Message.obtain(null, what)
        response.data = Bundle().apply {
            putString(KEY_TEXT, text)
            putInt(KEY_CODE, code)
            putBoolean(KEY_LAST, last || what == MSG_ERROR)
            putString(KEY_META, meta)
        }
        try {
            target.send(response)
        } catch (_: RemoteException) {
            // client disconnected; never retain recognised text
        }
    }

    override fun onDestroy() {
        recorder?.cancel()
        worker.execute { closeWhisper() }
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        const val MSG_START = 1
        const val MSG_STOP = 2
        const val MSG_WARM = 3 // load the model now so the first dictation is not slow
        const val MSG_FINAL = 4
        const val MSG_ERROR = 5
        const val MSG_STARTED = 6 // recording has really begun

        const val KEY_TEXT = "text"
        const val KEY_CODE = "code"
        const val KEY_LAST = "last"
        const val KEY_META = "meta" // timings and counts only, never text
        const val KEY_LANGUAGE = "language" // MSG_START: whisper language code, "auto", or absent for English

        const val ERR_NO_PERMISSION = 1
        const val ERR_NO_MODEL = 2
        const val ERR_MODEL_LOAD = 3
        const val ERR_AUDIO = 4
        const val ERR_NATIVE = 5
        const val ERR_MODEL_INTEGRITY = 6
        const val ERR_SILENT = 7 // microphone delivered only silence (blocked by the OS)
        const val ERR_NO_SPEECH = 8 // audio was fine but nothing was recognised

        private const val SAMPLE_RATE = DictationPipeline.SAMPLE_RATE
        private const val MAX_CHUNK_SECONDS = DictationPipeline.MAX_CHUNK_SECONDS
        private const val MAX_HOLD_SECONDS = 300 // longer than DictationPipeline.MIN_HOLD_SECONDS
        private const val MIN_SAMPLES = SAMPLE_RATE / 4 // ignore accidental taps under 250 ms
        private const val IDLE_UNLOAD_MS = 600_000L
        private const val LANGUAGE = "en"
    }
}
