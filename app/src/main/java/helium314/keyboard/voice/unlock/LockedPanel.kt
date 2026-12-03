// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import helium314.keyboard.latin.R
import helium314.keyboard.settings.ReleasesLink
import helium314.keyboard.settings.SettingsActivity

/**
 * What the keyboard shows instead of the keys until the one-time unlock is paid for. It sits on top
 * of the whole input view (strip and keys), takes every touch, and offers: the story, the buy button
 * (browser), "Paste key" (clipboard, no typing), the unlock screen, Settings and privacy (so the data
 * wipe stays reachable) and a switch-keyboard control so nobody is ever stuck.
 *
 * It disappears by itself, with no change to any key, as soon as a valid key is stored.
 */
class LockedPanel(
    context: Context,
    private val onSwitchKeyboard: () -> Unit,
    private val onUnlocked: () -> Unit,
    private val publicKey: ByteArray? = DictationAccess.publicKey(),
    private val checkoutLink: String = UnlockActivity.checkoutLink(),
) : FrameLayout(context) {
    private val result: TextView
    private val buttons = mutableListOf<Button>()
    private var finishing = false
    private val unlockListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == DictationAccess.KEY_UNLOCKED && !finishing && DictationAccess.isUnlocked(context)) post { onUnlocked() }
    }

    init {
        tag = TAG
        isClickable = true // absorbs every touch so nothing reaches the keys underneath
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        setBackgroundColor(BACKGROUND)
        val pad = dp(12)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(8), pad, dp(8))
        }
        fun label(value: CharSequence, size: Float, bold: Boolean = false) = TextView(context).apply {
            text = value
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(2))
        }
        fun button(id: Int, primary: Boolean, action: (Button) -> Unit) = Button(context).apply {
            setText(id)
            setAllCaps(false)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (primary) 16f else 14f)
            setTextColor(if (primary) Color.WHITE else TEXT)
            minHeight = dp(44)
            minimumHeight = dp(44)
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (primary) ACCENT else BUTTON)
            }
            setOnClickListener { action(this) }
            buttons += this
        }
        fun row(vararg views: View) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            views.forEachIndexed { i, v ->
                addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) leftMargin = dp(8)
                })
            }
        }
        column.addView(label(context.getString(R.string.unlock_title), 17f, bold = true))
        column.addView(label(context.getString(R.string.unlock_story), 13f))
        column.addView(button(R.string.unlock_buy, primary = true) { ReleasesLink.open(context, checkoutLink) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        column.addView(row(
            button(R.string.unlock_paste_key, primary = false) { pasteKey() },
            button(R.string.unlock_open_screen, primary = false) { openUnlockScreen() },
        ), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        column.addView(row(
            button(R.string.unlock_panel_settings, primary = false) { openSettings() },
            button(R.string.unlock_panel_switch, primary = false) { onSwitchKeyboard() },
        ), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        result = label(context.getString(R.string.unlock_thanks_line), 13f).apply { gravity = Gravity.START }
        column.addView(result)
        addView(ScrollView(context).apply { addView(column) },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        DictationAccess.prefs(context).registerOnSharedPreferenceChangeListener(unlockListener)
        // Unlocked in the unlock screen while the keyboard was hidden.
        if (DictationAccess.isUnlocked(context) && !finishing) post { onUnlocked() }
    }

    override fun onDetachedFromWindow() {
        DictationAccess.prefs(context).unregisterOnSharedPreferenceChangeListener(unlockListener)
        super.onDetachedFromWindow()
    }

    /** Reads the clipboard (no typing) and unlocks when it holds a valid key. */
    fun pasteKey(): Boolean {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val pasted = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        return tryKey(pasted)
    }

    fun tryKey(text: String): Boolean {
        if (text.isBlank() || !DictationAccess.unlock(context, text, publicKey)) {
            result.setText(if (text.isBlank()) R.string.unlock_no_key_on_clipboard else R.string.unlock_bad_key)
            return false
        }
        finishing = true
        result.setText(R.string.unlock_success)
        buttons.forEach { it.isEnabled = false }
        // a Handler, not View.postDelayed: that one waits for the view to be attached
        Handler(Looper.getMainLooper()).postDelayed({ onUnlocked() }, THANKS_MS)
        return true
    }

    private fun openUnlockScreen() = launch(Intent(context, UnlockActivity::class.java))

    private fun openSettings() = launch(Intent(context, SettingsActivity::class.java))

    private fun launch(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: RuntimeException) {
            // nothing sensible to show over a locked panel; the other buttons still work
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        const val TAG = "sk_locked_panel"
        const val THANKS_MS = 1600L
        private val BACKGROUND = Color.parseColor("#FF18222E")
        private val BUTTON = Color.parseColor("#FF2B3A4D")
        private val ACCENT = Color.parseColor("#FF2F7DF6")
        private val TEXT = Color.parseColor("#FFEAF0F7")

        /** Adds or removes the panel so it matches the unlock state. Never touches the keys. */
        fun sync(root: ViewGroup, locked: Boolean, onSwitchKeyboard: () -> Unit) {
            val existing = root.findViewWithTag<View>(TAG)
            if (!locked) {
                if (existing != null) root.removeView(existing)
                return
            }
            if (existing != null) return
            lateinit var panel: LockedPanel
            panel = LockedPanel(root.context, onSwitchKeyboard, onUnlocked = { root.removeView(panel) })
            root.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }
}
