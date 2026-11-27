// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.app.Activity
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import helium314.keyboard.latin.R

/**
 * Opened by the big key once the free trial is over. An input method cannot show the Google Play
 * purchase sheet, so this activity does. It first asks Google Play for an earlier purchase
 * (restore after a reinstall), then offers the one-time purchase. Google Play is the only way
 * to pay in this build.
 */
class UnlockActivity : Activity(), PlayBilling.Listener {
    private lateinit var billing: PlayBilling
    private lateinit var status: TextView
    private lateinit var buy: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(24)
            setPadding(pad, pad, pad, pad)
        }
        column.addView(text(getString(R.string.unlock_title), 22f))
        val trial = DictationAccess.current(this)
        column.addView(text(when (trial) {
            is DictationAccess.State.Trial -> getString(R.string.unlock_trial_left, trial.usesLeft, trial.daysLeft)
            DictationAccess.State.TrialOver -> getString(R.string.unlock_trial_over)
            DictationAccess.State.Unlocked -> getString(R.string.unlock_done)
        }, 16f))
        column.addView(text(getString(R.string.unlock_pitch), 16f))
        buy = Button(this).apply {
            setText(R.string.unlock_buy_loading)
            isEnabled = false
            gravity = Gravity.CENTER
            setOnClickListener { billing.buy(this@UnlockActivity) }
        }
        column.addView(buy)
        column.addView(Button(this).apply {
            setText(R.string.unlock_restore)
            setOnClickListener {
                status.setText(R.string.unlock_checking)
                billing.restore()
            }
        })
        status = text("", 16f)
        column.addView(status)
        setContentView(ScrollView(this).apply { addView(column) })

        billing = PlayBilling(this, this)
        if (DictationAccess.isPending(this)) status.setText(R.string.unlock_pending)
        else status.setText(R.string.unlock_checking)
        billing.restore()
        billing.loadProduct()
    }

    override fun onDestroy() {
        billing.end()
        super.onDestroy()
    }

    override fun onPrice(formattedPrice: String) {
        buy.text = getString(R.string.unlock_buy, formattedPrice)
        buy.isEnabled = !DictationAccess.isUnlocked(this)
    }

    override fun onOwned(restored: Boolean) {
        val message = if (restored) R.string.unlock_restored else R.string.unlock_done
        status.setText(message)
        buy.isEnabled = false
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onPending() {
        status.setText(R.string.unlock_pending)
    }

    override fun onNotOwned() {
        status.text = ""
    }

    override fun onCancelled() {
        status.setText(R.string.unlock_cancelled)
    }

    override fun onError(message: String) {
        status.text = message
    }

    private fun text(value: String, sizeSp: Float) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
