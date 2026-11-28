// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.R

/**
 * The "Support Secure Keyboard" screen. The keyboard opens it when the free trial of dictation is
 * over, and Settings opens it any time. Paying happens in the phone's browser (this app has no
 * internet permission); the buyer then pastes the unlock key here, and it is checked on the phone.
 * "Maybe later" (and Back) just close it.
 */
class UnlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(20)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun text(id: Int, size: Float = 16f) = TextView(this).apply {
            setText(id)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setPadding(0, dp(6), 0, dp(6))
        }
        column.addView(text(R.string.unlock_title, 22f))
        column.addView(text(R.string.unlock_body))
        if (DictationAccess.current(this) == DictationAccess.State.Unlocked) {
            column.addView(text(R.string.unlock_done))
        }
        addLink(column, R.string.unlock_buy, BuildConfig.SK_STRIPE_LINK)
        addLink(column, R.string.unlock_pay_crypto, BuildConfig.SK_CRYPTO_LINK)
        // "Maybe later" always closes this screen and nothing else: no counting, no reminder, no penalty.
        column.addView(Button(this).apply {
            setText(R.string.unlock_later)
            gravity = Gravity.CENTER
            setOnClickListener { finish() }
        })
        column.addView(text(R.string.unlock_paste_label))
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            hint = "SK1-…"
            isSingleLine = false
        }
        column.addView(field)
        val result = TextView(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }
        column.addView(Button(this).apply {
            setText(R.string.unlock_button)
            setOnClickListener {
                if (DictationAccess.unlock(this@UnlockActivity, field.text.toString())) {
                    result.setText(R.string.unlock_done)
                    field.setText("")
                    Toast.makeText(this@UnlockActivity, R.string.unlock_done, Toast.LENGTH_LONG).show()
                } else {
                    result.setText(R.string.unlock_bad_key)
                }
            }
        })
        column.addView(result)
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun addLink(column: LinearLayout, label: Int, url: String) {
        if (!url.startsWith("https://")) return // not set up in this build
        column.addView(Button(this).apply {
            setText(label)
            gravity = Gravity.CENTER
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this@UnlockActivity, R.string.unlock_no_browser, Toast.LENGTH_LONG).show()
                }
            }
        })
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
