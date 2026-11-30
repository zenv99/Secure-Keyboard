// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.R
import helium314.keyboard.settings.ReleasesLink

/**
 * One gentle screen: what the unlock is for, one button to pay in the browser, and a place to
 * paste a key. It opens only when the user picks a downloaded language or taps the unlock row,
 * never while typing, and Back simply closes it.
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
        val done = text(R.string.unlock_done)
        if (DictationAccess.isUnlocked(this)) {
            column.addView(done)
            setContentView(ScrollView(this).apply { addView(column) })
            return
        }
        column.addView(text(R.string.unlock_body))
        column.addView(Button(this).apply {
            setText(R.string.unlock_buy)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            minHeight = dp(56)
            setOnClickListener { ReleasesLink.open(this@UnlockActivity, checkoutLink()) }
        })
        // "I have a key": the paste field shows only when asked for.
        val keyArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        column.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.unlock_have_key)
            setOnClickListener { keyArea.visibility = View.VISIBLE; visibility = View.GONE }
        })
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            hint = "SK1-…"
            isSingleLine = false
        }
        val result = TextView(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }
        keyArea.addView(text(R.string.unlock_paste_label))
        keyArea.addView(field)
        keyArea.addView(Button(this).apply {
            setText(R.string.unlock_button)
            setOnClickListener {
                if (DictationAccess.unlock(this@UnlockActivity, field.text.toString())) {
                    result.setText(R.string.unlock_done)
                    field.setText("")
                } else {
                    result.setText(R.string.unlock_bad_key)
                }
            }
        })
        keyArea.addView(result)
        column.addView(keyArea)
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        /** The checkout page, or the releases page when this build has none. */
        fun checkoutLink(): String = BuildConfig.SK_STRIPE_LINK.takeIf { it.startsWith("https://") } ?: ReleasesLink.URL
    }
}
