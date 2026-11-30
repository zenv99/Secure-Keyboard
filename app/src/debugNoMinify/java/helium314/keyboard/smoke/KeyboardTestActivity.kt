// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.app.Activity
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SearchView

/** A text field that hosts the real keyboard. The default field is unchanged for the older smoke tests. */
class KeyboardTestActivity : Activity() {
    lateinit var field: EditText
    var web: WebView? = null
    var flutter: IgnoringSendField? = null
    var shopee: ActionRecordingField? = null
    var silent: SilentEditor? = null
    @Volatile var webLoaded: Boolean = false
    val editorActions = java.util.Collections.synchronizedList(mutableListOf<Int>())
    /** The second field of [FIELD_FORM] (Done). */
    var formSecond: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        field = EditText(this).apply {
            when (intent.getStringExtra(EXTRA_FIELD)) {
                FIELD_WHATSAPP -> {
                    inputType = InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                    imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                }
                FIELD_MESSAGE -> {
                    // A Messages-style compose box.
                    inputType = InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                        InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                    imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                }
                FIELD_TELEGRAM, FIELD_SIGNAL, FIELD_SMS -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                }
                FIELD_DONE -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
                }
                FIELD_URL, FIELD_FIREFOX -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                    imeOptions = EditorInfo.IME_ACTION_GO
                }
                FIELD_SEARCH -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                    imeOptions = EditorInfo.IME_ACTION_SEARCH
                }
                FIELD_FORM -> {
                    // Step one of a two-field form: a name, then Next to the second field.
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME
                    imeOptions = EditorInfo.IME_ACTION_NEXT
                }
                FIELD_PLAIN, FIELD_SINGLE -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                    imeOptions = EditorInfo.IME_ACTION_NONE
                }
                FIELD_MULTI -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_NONE
                }
                FIELD_PASSWORD -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    imeOptions = EditorInfo.IME_ACTION_GO
                }
                FIELD_EMAIL -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    imeOptions = EditorInfo.IME_ACTION_NEXT
                }
                FIELD_X, FIELD_X_REPLY -> {
                    // X 12.45.1 compose and reply use Compose KeyboardOptions. Multiline Default is
                    // unspecified plus the no-enter flag, so the enter key is a newline.
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                }
                FIELD_X_DM -> {
                    // X Chat sets ImeAction.Send. Compose does not add the no-enter flag for Send.
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                }
                FIELD_WEB -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
                }
                FIELD_FLUTTER -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
                }
                FIELD_GMAIL -> {
                    // The message body declares no send action. Send is a toolbar button.
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
                }
                FIELD_K9 -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
                }
                FIELD_SHOPEE -> {
                    // React Native multiline chat and search: no action, and the no-enter flag
                    // that TextView also sets on every multiline field.
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
                }
                FIELD_UNSPECIFIED -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                    imeOptions = EditorInfo.IME_ACTION_UNSPECIFIED
                }
                else -> inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            }
            contentDescription = "smoke-field"
            // Consume the action. Returning false makes the framework also report action 0,
            // and a Done action would hide the keyboard. The test checks the recorded id.
            setOnEditorActionListener { _, actionId, _ ->
                editorActions.add(actionId)
                val kindNow = intent.getStringExtra(EXTRA_FIELD)
                if (actionId == EditorInfo.IME_ACTION_SEND && (kindNow == FIELD_X_DM || kindNow == FIELD_WHATSAPP)) {
                    setText("")
                }
                // The form lets the framework move focus to the second field on Next.
                !(kindNow == FIELD_FORM && actionId == EditorInfo.IME_ACTION_NEXT)
            }
        }
        val kind = intent.getStringExtra(EXTRA_FIELD)
        if (kind == FIELD_FLUTTER) {
            val ignoring = IgnoringSendField(this).apply {
                inputType = field.inputType
                imeOptions = field.imeOptions
                contentDescription = "smoke-field"
            }
            field = ignoring
            flutter = ignoring
        }
        if (kind == FIELD_SHOPEE || kind == FIELD_UNSPECIFIED) {
            val recording = ActionRecordingField(this).apply {
                setSingleLine(kind == FIELD_UNSPECIFIED)
                inputType = field.inputType
                imeOptions = field.imeOptions
                contentDescription = "smoke-field"
            }
            field = recording
            shopee = recording
        }
        if (kind == FIELD_SETTINGS_SEARCH) {
            val search = SearchView(this)
            search.isIconified = false
            search.queryHint = "Search settings"
            setContentView(search)
            field = findEditText(search) ?: field
            field.contentDescription = "smoke-field"
            field.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        } else if (kind == FIELD_SILENT) {
            val editor = SilentEditor(this)
            editor.contentDescription = "smoke-field"
            silent = editor
            setContentView(editor)
        } else if (kind == FIELD_WEB_PAGE) {
            web = WebView(this).apply {
                settings.javaScriptEnabled = true
                contentDescription = "smoke-field"
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        webLoaded = true
                    }
                }
                loadDataWithBaseURL(
                    null,
                    """<html><body>
                    <textarea id="box">hello
world</textarea>
                    <input id="line" value="go">
                    <script>
                    window.enters = 0;
                    document.getElementById('line').addEventListener('keydown', function(e) {
                      if (e.key === 'Enter') window.enters++;
                    });
                    document.getElementById('box').addEventListener('keydown', function(e) {
                      if (e.key === 'Enter') window.enters++;
                    });
                    </script>
                    </body></html>""",
                    "text/html",
                    "utf-8",
                    null,
                )
            }
            setContentView(web)
        } else {
            setContentView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                if (kind == FIELD_WHATSAPP) {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    val send = android.widget.Button(this@KeyboardTestActivity).apply {
                        text = "Send"
                        contentDescription = "wa-send"
                        setOnClickListener { field.setText("") }
                    }
                    addView(send)
                    field.setTextColor(android.graphics.Color.WHITE)
                    field.setBackgroundColor(android.graphics.Color.BLACK)
                }
                addView(field)
                if (kind == FIELD_FORM) {
                    val second = EditText(this@KeyboardTestActivity).apply {
                        inputType = InputType.TYPE_CLASS_TEXT
                        imeOptions = EditorInfo.IME_ACTION_DONE
                        contentDescription = "smoke-field-2"
                        setOnEditorActionListener { _, actionId, _ ->
                            editorActions.add(actionId)
                            true
                        }
                    }
                    formSecond = second
                    addView(second)
                }
            })
        }
        instance = this
    }

    private var voiceNoteRunning = false
    private val audioFocus = AudioManager.OnAudioFocusChangeListener { }
    @Volatile var voiceNoteRecorded: Boolean = false

    /**
     * What WhatsApp does for its own mic, not ours: take the microphone, hide the keyboard,
     * and drop focus. [endWhatsAppVoiceNote] gives the field back and restarts input.
     * It does not call showSoftInput. The keyboard has to come back on its own.
     */
    fun beginWhatsAppVoiceNote() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        @Suppress("DEPRECATION")
        audio.requestAudioFocus(audioFocus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        voiceNoteRunning = true
        voiceNoteRecorded = false
        Thread({
            var rec: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (min > 0) {
                    rec = AudioRecord(
                        MediaRecorder.AudioSource.MIC, 16000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2,
                    )
                    if (rec.state == AudioRecord.STATE_INITIALIZED) {
                        rec.startRecording()
                        voiceNoteRecorded = rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
                        val buf = ShortArray(1600)
                        val end = System.currentTimeMillis() + 400
                        while (voiceNoteRunning && System.currentTimeMillis() < end) rec.read(buf, 0, buf.size)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { rec?.stop() } catch (_: Exception) { }
                rec?.release()
            }
        }, "voice-note").start()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(field.windowToken, 0)
        field.isFocusable = false
        field.isFocusableInTouchMode = false
        field.clearFocus()
    }

    fun endWhatsAppVoiceNote() {
        voiceNoteRunning = false
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        @Suppress("DEPRECATION")
        audio.abandonAudioFocus(audioFocus)
        field.isFocusable = true
        field.isFocusableInTouchMode = true
        field.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.restartInput(field)
    }

    override fun onResume() {
        super.onResume()
        val target = web ?: silent ?: field
        target.requestFocus()
        // The first showSoftInput often runs before the view is served ("is not served") and is ignored.
        target.post { showKeyboard(8) }
    }

    private fun showKeyboard(triesLeft: Int) {
        val target = web ?: silent ?: field
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT) || triesLeft <= 0) return
        target.postDelayed({ showKeyboard(triesLeft - 1) }, 250)
    }

    companion object {
        const val EXTRA_FIELD = "field"
        const val FIELD_WHATSAPP = "whatsapp"
        const val FIELD_DONE = "done"
        const val FIELD_URL = "url"
        const val FIELD_SEARCH = "search"
        const val FIELD_FORM = "form"
        const val FIELD_PLAIN = "plain"
        const val FIELD_PASSWORD = "password"
        const val FIELD_EMAIL = "email"
        const val FIELD_WEB = "web"
        const val FIELD_X = "x"
        const val FIELD_X_REPLY = "x-reply"
        const val FIELD_X_DM = "x-dm"
        const val FIELD_SINGLE = "single"
        const val FIELD_MULTI = "multi"
        const val FIELD_FLUTTER = "flutter"
        const val FIELD_WEB_PAGE = "web-page"
        const val FIELD_SETTINGS_SEARCH = "settings-search"
        const val FIELD_SILENT = "silent"
        const val FIELD_SHOPEE = "shopee"
        const val FIELD_TELEGRAM = "telegram"
        const val FIELD_SIGNAL = "signal"
        const val FIELD_SMS = "sms"
        const val FIELD_MESSAGE = "message"
        const val FIELD_GMAIL = "gmail"
        const val FIELD_K9 = "k9"
        const val FIELD_FIREFOX = "firefox"
        const val FIELD_UNSPECIFIED = "unspecified"
        @Volatile var instance: KeyboardTestActivity? = null
    }
}

/**
 * A Flutter-style field: performEditorAction returns true and does nothing, and setSelection
 * past the text jumps to the end. That is the connection Revolut-like editors present.
 */
class IgnoringSendField(context: Context) : EditText(context) {
    val actions = java.util.Collections.synchronizedList(mutableListOf<Int>())
    val keyDowns = java.util.Collections.synchronizedList(mutableListOf<Int>())
    @Volatile var wrappedSelection: Boolean = false

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(base, true) {
            override fun performEditorAction(editorAction: Int): Boolean {
                actions.add(editorAction)
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) keyDowns.add(event.keyCode)
                return super.sendKeyEvent(event)
            }

            override fun setSelection(start: Int, end: Int): Boolean {
                val len = text?.length ?: 0
                if (start < 0 || end < 0 || start > len || end > len) {
                    wrappedSelection = true
                    return super.setSelection(len, len)
                }
                return super.setSelection(start, end)
            }
        }
    }
}

/**
 * Records editor actions, key events, and a committed newline, in order.
 * performEditorAction returns true and leaves the text, the way a React Native field
 * ignores an action it did not declare.
 */
class ActionRecordingField(context: Context) : EditText(context) {
    val events = java.util.Collections.synchronizedList(mutableListOf<String>())

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        outAttrs.imeOptions = imeOptions
        outAttrs.inputType = inputType
        return object : InputConnectionWrapper(base, true) {
            override fun performEditorAction(editorAction: Int): Boolean {
                events.add("action:$editorAction")
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) events.add("key:${event.keyCode}")
                return super.sendKeyEvent(event)
            }

            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                if (text.toString() == "\n") events.add("newline")
                return super.commitText(text, newCursorPosition)
            }
        }
    }
}

private fun findEditText(view: View): EditText? = when (view) {
    is EditText -> view
    is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findEditText(view.getChildAt(it)) }
    else -> null
}

/**
 * An editor that never calls onUpdateSelection and returns null from the cursor reads.
 * The text is only available through getExtractedText, like some search fields.
 */
class SilentEditor(context: Context) : View(context) {
    private val buffer = StringBuilder()
    private var composing = ""

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor(): Boolean = true

    fun contents(): String = buffer.toString() + composing

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT
        outAttrs.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        outAttrs.initialSelStart = -1
        outAttrs.initialSelEnd = -1
        return object : BaseInputConnection(this, false) {
            override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = null
            override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = null
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                // An empty commit ends the composing span. It does not keep that span.
                composing = ""
                if (text.isNotEmpty()) buffer.append(text)
                return true
            }

            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                composing = text.toString()
                return true
            }

            override fun finishComposingText(): Boolean {
                buffer.append(composing)
                composing = ""
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DEL) {
                    val all = contents()
                    if (all.isNotEmpty()) {
                        buffer.setLength(0)
                        buffer.append(all.dropLast(1))
                        composing = ""
                    }
                    return true
                }
                return false
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                val all = contents()
                val keep = (all.length - beforeLength).coerceAtLeast(0)
                buffer.setLength(0)
                buffer.append(all.substring(0, keep))
                composing = ""
                return true
            }

            override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText {
                return ExtractedText().apply {
                    text = contents()
                    selectionStart = -1
                    selectionEnd = -1
                }
            }
        }
    }
}
