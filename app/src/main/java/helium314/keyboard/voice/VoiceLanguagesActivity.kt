// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.securekeyboard.asr.DictationLanguages
import app.securekeyboard.asr.VoicePack
import app.securekeyboard.asr.VoicePacks
import helium314.keyboard.compat.locale
import helium314.keyboard.latin.R
import helium314.keyboard.settings.ReleasesLink
import helium314.keyboard.voice.unlock.DictationAccess
import helium314.keyboard.voice.unlock.UnlockActivity
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Settings > Voice dictation languages. Pick the dictation language, add a voice pack, remove one.
 *
 * The keyboard has no internet permission. A pack is downloaded in the browser, then picked with
 * the system file picker (no storage permission) and copied into app-private storage, but only
 * if its fingerprint matches one built into the app.
 */
class VoiceLanguagesActivity : Activity() {
    /** Ways to get a voice pack, shown as one button each. More can be added later. */
    private sealed class GetPackOption(val label: Int, val hint: Int) {
        object Browser : GetPackOption(R.string.voice_pack_option_browser, R.string.voice_pack_option_browser_hint)
    }
    private val getPackOptions: List<GetPackOption> = listOf(GetPackOption.Browser)

    private enum class Screen { MAIN, GET_PACK }
    private var screen = Screen.MAIN
    private var status: CharSequence? = null
    private var importedUri: Uri? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_GET_PACK, false) == true) screen = Screen.GET_PACK
        render()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun render() {
        val pad = dp(20)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        when (screen) {
            Screen.MAIN -> renderMain(column)
            Screen.GET_PACK -> renderGetPack(column)
        }
        status?.let { column.addView(text(it, 16f)) }
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun renderMain(column: LinearLayout) {
        val installed = VoicePacks.installed(this)
        column.addView(text(getString(R.string.voice_languages_title), 22f))
        column.addView(text(getString(R.string.voice_languages_intro)))
        column.addView(text(getString(R.string.voice_language_choice_title), 18f))
        val group = RadioGroup(this)
        val current = DictationLanguage.choice(this)
        val choices = listOf(
            DictationLanguage.KEYBOARD to getString(R.string.voice_language_keyboard),
            DictationLanguages.ENGLISH to getString(R.string.voice_language_english),
            DictationLanguages.AUTO to getString(R.string.voice_language_auto),
        ) + DictationLanguages.FEATURED.map { it to displayName(it) }
        choices.forEachIndexed { i, (code, label) ->
            group.addView(RadioButton(this).apply {
                id = 1000 + i
                text = label
                minHeight = dp(48)
                isChecked = code == current
            })
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            val code = choices.getOrNull(checkedId - 1000)?.first ?: return@setOnCheckedChangeListener
            onLanguagePicked(code)
        }
        column.addView(group)

        column.addView(bigButton(getString(R.string.voice_pack_add)) { screen = Screen.GET_PACK; status = null; render() })

        column.addView(text(getString(R.string.voice_packs_installed_title), 18f))
        if (installed.isEmpty()) column.addView(text(getString(R.string.voice_packs_none)))
        installed.forEach { pack ->
            column.addView(text(getString(R.string.voice_pack_multilingual) + " · " + megabytes(pack.bytes)))
            column.addView(Button(this).apply {
                setText(R.string.voice_pack_remove)
                setOnClickListener { confirmRemove(pack) }
            })
        }
        if (DictationAccess.paymentsOn()) {
            // Always here, so entering a key (a restore after a reinstall) never depends on the trial state.
            if (!DictationAccess.mayDictate(this)) column.addView(text(getString(R.string.voice_pack_locked_note)))
            column.addView(Button(this).apply {
                setText(R.string.unlock_open)
                setOnClickListener { startActivity(Intent(this@VoiceLanguagesActivity, UnlockActivity::class.java)) }
            })
        }
    }

    /** A pick in the list. A language without its pack goes straight to getting the pack. */
    private fun onLanguagePicked(code: String) {
        DictationLanguage.setChoice(this, code)
        val needsPack = code != DictationLanguages.ENGLISH && code != DictationLanguage.KEYBOARD
        if (!needsPack) return
        if (VoicePacks.installed(this).isEmpty()) {
            screen = Screen.GET_PACK
            status = null
            render()
        } else if (!DictationAccess.mayDictate(this)) {
            startActivity(Intent(this, UnlockActivity::class.java))
        }
    }

    private fun renderGetPack(column: LinearLayout) {
        val pack = VoicePacks.MULTILINGUAL
        column.addView(text(getString(R.string.voice_pack_get_title), 22f))
        column.addView(text(getString(R.string.voice_pack_multilingual) + " · " + megabytes(pack.bytes)))
        column.addView(text(getString(R.string.voice_pack_explainer)))
        getPackOptions.forEach { option ->
            column.addView(bigButton(getString(option.label)) { start(option, pack) })
            column.addView(text(getString(option.hint), 14f))
        }
        column.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.voice_pack_copy_link)
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("voice pack", pack.url))
                Toast.makeText(this@VoiceLanguagesActivity, R.string.voice_pack_link_copied, Toast.LENGTH_SHORT).show()
            }
        })
        column.addView(bigButton(getString(R.string.voice_pack_downloaded)) { pickFile() })
        importedUri?.let { uri ->
            column.addView(Button(this).apply {
                setText(R.string.voice_pack_delete_download)
                setOnClickListener { deleteDownload(uri) }
            })
        }
        column.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.voice_pack_back)
            setOnClickListener { screen = Screen.MAIN; status = null; importedUri = null; render() }
        })
    }

    private fun start(option: GetPackOption, pack: VoicePack) {
        when (option) {
            GetPackOption.Browser -> ReleasesLink.open(this, pack.url)
        }
    }

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        if (Build.VERSION.SDK_INT >= 26) {
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(DOWNLOADS))
        }
        try {
            startActivityForResult(intent, REQUEST_PICK)
        } catch (_: Exception) {
            status = getString(R.string.voice_pack_no_picker)
            render()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        importFrom(uri)
    }

    private fun importFrom(uri: Uri) {
        status = getString(R.string.voice_pack_checking)
        importedUri = null
        render()
        val app = applicationContext
        worker.execute {
            val dir = VoicePacks.dir(app)
            val result = try {
                val input = app.contentResolver.openInputStream(uri)
                if (input == null) VoicePacks.ImportResult.Failed
                else VoicePacks.import(dir, input, app.filesDir.usableSpace)
            } catch (_: Exception) {
                VoicePacks.ImportResult.Failed
            }
            main.post { if (!isDestroyed) showResult(result, uri) }
        }
    }

    private fun showResult(result: VoicePacks.ImportResult, uri: Uri) {
        status = when (result) {
            is VoicePacks.ImportResult.Installed -> {
                importedUri = uri
                getString(R.string.voice_pack_ready)
            }
            VoicePacks.ImportResult.NotAVoicePack -> getString(R.string.voice_pack_rejected)
            is VoicePacks.ImportResult.LowStorage -> getString(R.string.voice_pack_low_storage, megabytes(result.neededBytes))
            VoicePacks.ImportResult.Failed -> getString(R.string.voice_pack_failed)
        }
        render()
    }

    private fun deleteDownload(uri: Uri) {
        val deleted = try { DocumentsContract.deleteDocument(contentResolver, uri) } catch (_: Exception) { false }
        importedUri = null
        status = getString(if (deleted) R.string.voice_pack_download_deleted else R.string.voice_pack_download_not_deleted)
        render()
    }

    private fun confirmRemove(pack: VoicePack) {
        AlertDialog.Builder(this)
            .setMessage(R.string.voice_pack_remove_confirm)
            .setPositiveButton(R.string.voice_pack_remove) { _, _ ->
                VoicePacks.remove(VoicePacks.dir(this), pack)
                status = getString(R.string.voice_pack_removed)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun displayName(code: String): String {
        val locale = Locale(code)
        val own = locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        val here = locale.getDisplayLanguage(resources.configuration.locale())
        return if (own.equals(here, ignoreCase = true)) here else "$here · $own"
    }

    private fun megabytes(bytes: Long) = getString(R.string.voice_pack_size_mb, (bytes + 999_999) / 1_000_000)

    private fun text(value: CharSequence, size: Float = 16f) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun bigButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        minHeight = dp(56)
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        const val EXTRA_GET_PACK = "get_pack"
        private const val REQUEST_PICK = 41
        private const val DOWNLOADS = "content://com.android.externalstorage.documents/document/primary%3ADownload"
    }
}
