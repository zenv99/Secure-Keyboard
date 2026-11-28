// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import app.securekeyboard.asr.AsrService

/**
 * Hold-to-talk dictation. Press starts recording in the isolated ASR process, release transcribes
 * on device and hands the text to [onText]. Everything stays on the phone.
 */
class PushToTalkController @JvmOverloads constructor(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onFinished: (Boolean) -> Unit = {},
) {
    private val handler = Handler(Looper.getMainLooper())
    private var service: Messenger? = null
    private var bound = false
    private var held = false // finger is currently down on the mic key
    private var sessionStarted = false // MSG_START was sent for the current hold
    private var lastErrorToast = 0L
    private var pendingWarm = false
    private var lastText = ""
    private var lastTextTime = 0L
    private var sessionId = 0 // increases with every hold of the mic
    private var lastTextSession = -1
    private var pressedAt = 0L
    private var releasedAt = 0L
    private var awaiting = false // a dictation session is open: only then is incoming text accepted
    private var committedAny = false // this hold already inserted text; the Done state is shown once, at the end
    private var rebinds = 0
    /** New holds of the mic. A second press must increment this; a stuck hold must not. */
    var pressesForTest: Int = 0
        private set

    private val replyTo = Messenger(Handler(Looper.getMainLooper()) { message -> handleReply(message) })

    /**
     * The reply of a hold that is not the newest one. A hold can be released and the next one
     * pressed before the first one's last words come back; those words are still the first
     * hold's, and must not close or reopen the new hold (Zen, Nov 28: two "testing" in a row,
     * the second was lost).
     */
    private fun isOlderHold(message: Message): Boolean {
        val tag = message.data.getInt(AsrService.KEY_SESSION, -1)
        return tag in 0 until sessionId
    }

    private fun handleReply(message: Message): Boolean {
        return when (message.what) {
            AsrService.MSG_FINAL -> {
                val text = message.data.getString(AsrService.KEY_TEXT).orEmpty()
                DictationLog.add(context, "result chars=" + text.length + " " + message.data.getString(AsrService.KEY_META).orEmpty())
                val isLast = message.data.getBoolean(AsrService.KEY_LAST)
                val older = isOlderHold(message)
                val tag = if (older) message.data.getInt(AsrService.KEY_SESSION, -1) else sessionId
                val now = System.currentTimeMillis()
                // An older hold's words are always wanted. Otherwise stray/duplicate deliveries
                // outside a session are dropped.
                val accept = older || awaiting
                if (isLast && !older) awaiting = false
                // A messenger retry can deliver the same result twice within a few hundred milliseconds.
                // The same words spoken again later in this hold are still inserted.
                val duplicate = text == lastText && tag == lastTextSession && now - lastTextTime < 400
                if (accept && text.isNotBlank() && !duplicate) {
                    lastText = text
                    lastTextTime = now
                    lastTextSession = tag
                    // A trial use is a real dictation: audio recorded and text inserted, once per hold.
                    if (!older) {
                        if (!committedAny) helium314.keyboard.voice.unlock.DictationAccess.noteDictationUsed(context)
                        committedAny = true
                    }
                    onText(text)
                }
                if (isLast && !older) {
                    if (releasedAt > 0) {
                        DictationLog.add(context, "release-to-text ms=" + (now - releasedAt))
                    }
                    // No toast here. A toast takes a window and Android hides the keyboard.
                    onFinished(committedAny)
                }
                true
            }
            AsrService.MSG_STARTED -> {
                if (isOlderHold(message)) return true
                DictationLog.add(context, "mic live after " + (System.currentTimeMillis() - pressedAt) + " ms, held=" + held)
                if (held) bump() // the microphone is live now: this buzz is the signal to start speaking
                true
            }
            AsrService.MSG_ERROR -> {
                if (isOlderHold(message)) return true // the newer hold is not the one that failed
                DictationLog.add(context, "error code=" + message.data.getInt(AsrService.KEY_CODE))
                awaiting = false
                held = false
                sessionStarted = false
                showError(message.data.getInt(AsrService.KEY_CODE))
                onFinished(false)
                true
            }
            else -> false
        }
    }

    /** Test only: a hold has been pressed and its session opened, as startSession does with a service. */
    @androidx.annotation.VisibleForTesting
    fun openSessionForTest(): Int {
        sessionId++
        committedAny = false
        awaiting = true
        held = true
        return sessionId
    }

    /** Test only: the finger came up on the newest hold. */
    @androidx.annotation.VisibleForTesting
    fun releaseForTest() { held = false; releasedAt = System.currentTimeMillis() }

    /** Test only: a reply from the voice service for [session]. */
    @androidx.annotation.VisibleForTesting
    fun deliverForTest(text: String, last: Boolean, session: Int) {
        val message = Message.obtain(null, AsrService.MSG_FINAL)
        message.data = android.os.Bundle().apply {
            putString(AsrService.KEY_TEXT, text)
            putBoolean(AsrService.KEY_LAST, last)
            putInt(AsrService.KEY_SESSION, session)
        }
        handleReply(message)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = Messenger(binder)
            if (pendingWarm) { pendingWarm = false; send(AsrService.MSG_WARM) }
            if (held) startSession() // finger went down while we were still binding
        }

        override fun onServiceDisconnected(name: ComponentName) {
            // the :asr process died (e.g. out of memory). A hold that is still down
            // starts again, so the words are not lost with the process.
            DictationLog.add(context, "voice service stopped unexpectedly (held=$held)")
            service = null
            bound = false
            val resume = held
            val wasWaiting = awaiting
            sessionStarted = false
            if (resume && rebinds < 2) {
                rebinds++
                bind()
                return
            }
            // No retry left, or the finger is already up: close the session so the mic key
            // leaves its listening/transcribing look and typing carries on as normal.
            held = false
            awaiting = false
            if (resume || wasWaiting) {
                DictationLog.add(context, "dictation ended after the voice service stopped")
                onFinished(committedAny)
            }
        }
    }

    /** Mic key went down. Returns false if the permission screen was opened instead. */
    fun onPress(): Boolean {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            DictationLog.add(context, "no microphone permission")
            context.startActivity(
                Intent(context, MicPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        if (held) return true // repeated down events must not start a second session
        // $2.99 unlock: after the free trial the big key opens the pay screen instead of recording.
        if (!helium314.keyboard.voice.unlock.DictationAccess.mayStartDictation(context)) {
            DictationLog.add(context, "trial over, pay screen")
            context.startActivity(
                Intent(context, helium314.keyboard.voice.unlock.UnlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        // A previous hold that never delivered its last message must not block this one.
        rebinds = 0
        awaiting = false
        committedAny = false
        sessionStarted = false
        held = true
        pressesForTest++
        pressedAt = System.currentTimeMillis()
        DictationLog.add(context, "press, service ready=" + (service != null))
        // Binding is not a failure, and a toast here is what closed the keyboard on press.
        if (service != null) startSession() else bind()
        return true
    }

    /** Mic key went up (or the touch was cancelled). */
    fun onRelease() {
        if (held) {
            releasedAt = System.currentTimeMillis()
            DictationLog.add(context, "release after " + (releasedAt - pressedAt) + " ms, session=" + sessionStarted)
        }
        if (held) bump() // small click when the finger lifts, like the one on press
        held = false
        if (sessionStarted) send(AsrService.MSG_STOP)
        sessionStarted = false
    }

    private fun bump() {
        try {
            val vibrator = if (android.os.Build.VERSION.SDK_INT >= 31)
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator)
            if (android.os.Build.VERSION.SDK_INT >= 29)
                vibrator.vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_CLICK))
            else if (android.os.Build.VERSION.SDK_INT >= 26)
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(25, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") vibrator.vibrate(25)
        } catch (_: Exception) { }
    }

    /** Bind and load the model in the background when the keyboard opens, so the first press is instant. */
    fun warmUp() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (service != null) send(AsrService.MSG_WARM) else { pendingWarm = true; bind() }
    }

    fun release() {
        onRelease()
        if (bound) {
            try { context.unbindService(connection) } catch (_: IllegalArgumentException) { }
        }
        bound = false
        service = null
    }

    private fun bind() {
        if (bound) return
        bound = context.bindService(
            Intent(context, AsrService::class.java), connection,
            // Android only lets a background process use the microphone if the visible client passes its
            // "while-in-use" capability on; without this flag the :asr process records pure silence.
            Context.BIND_AUTO_CREATE or Context.BIND_INCLUDE_CAPABILITIES
        )
    }

    private fun startSession() {
        sessionId++
        committedAny = false
        sessionStarted = send(AsrService.MSG_START, sessionId)
        awaiting = sessionStarted
    }

    private fun send(what: Int, arg1: Int = 0): Boolean {
        val target = service ?: return false
        return try {
            target.send(Message.obtain(null, what, arg1, 0).also { it.replyTo = replyTo })
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun showError(code: Int) {
        val now = System.currentTimeMillis()
        if (now - lastErrorToast < 2000) return
        lastErrorToast = now
        when (code) {
            AsrService.ERR_NO_PERMISSION ->
                context.startActivity(Intent(context, MicPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            else -> DictationLog.add(context, "dictation error " + code)
        }
    }
}
