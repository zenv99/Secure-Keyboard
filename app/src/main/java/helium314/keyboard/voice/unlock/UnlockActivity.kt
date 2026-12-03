// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import android.widget.TextView
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.R
import helium314.keyboard.settings.ReleasesLink

/**
 * One gentle screen: where the free trial stands, one button to pay in the browser, a way out, and an
 * always-visible place to paste a key (also how a reinstall is restored). It opens when the trial has
 * ended and the mic is pressed, when the user picks a language that needs it, or from Settings, never
 * while typing. Back or "Not now" simply closes it.
 */
class UnlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(20)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun text(value: CharSequence, size: Float = 16f) = TextView(this).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setPadding(0, dp(6), 0, dp(6))
        }
        fun text(id: Int, size: Float = 16f) = text(getString(id), size)
        column.addView(text(R.string.unlock_title, 22f))
        if (DictationAccess.isUnlocked(this)) {
            column.addView(text(R.string.unlock_done))
            setContentView(ScrollView(this).apply { addView(column) })
            return
        }
        column.addView(text(R.string.unlock_story))
        column.addView(text(trialLine(), 15f))
        column.addView(text(R.string.unlock_free_note, 14f))
        column.addView(Button(this).apply {
            setText(R.string.unlock_buy)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            minHeight = dp(56)
            setOnClickListener { ReleasesLink.open(this@UnlockActivity, checkoutLink()) }
        })
        column.addView(text(R.string.unlock_thanks_line))
        column.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.unlock_not_now)
            setOnClickListener { finish() }
        })
        // Restore: always visible, so a reinstall or a new phone is one paste away.
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            hint = "SK1-…"
            isSingleLine = false
        }
        val result = TextView(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }
        column.addView(text(R.string.unlock_restore_title))
        column.addView(field)
        column.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.unlock_paste_clipboard)
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val pasted = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@UnlockActivity)
                if (!pasted.isNullOrBlank()) field.setText(pasted)
            }
        })
        column.addView(Button(this).apply {
            setText(R.string.unlock_button)
            setOnClickListener {
                if (DictationAccess.unlock(this@UnlockActivity, field.text.toString())) {
                    field.setText("")
                    result.setText(R.string.unlock_success)
                    Toast.makeText(this@UnlockActivity, R.string.unlock_success, Toast.LENGTH_LONG).show()
                } else {
                    result.setText(R.string.unlock_bad_key)
                }
            }
        })
        column.addView(result)
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun trialLine(): String {
        val trial = DictationAccess.trial(this)
        return when {
            !trial.started -> getString(R.string.unlock_trial_not_started)
            trial.active -> getString(R.string.unlock_trial_left, trial.dictationsLeft, trial.daysLeft)
            else -> getString(R.string.unlock_trial_over)
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        /** The checkout page, or the releases page when this build has none. */
        fun checkoutLink(): String = BuildConfig.SK_STRIPE_LINK.takeIf { it.startsWith("https://") } ?: ReleasesLink.URL
    }
}
