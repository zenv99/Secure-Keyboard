// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import helium314.keyboard.voice.unlock.DictationAccess
import helium314.keyboard.voice.unlock.LockedPanel
import helium314.keyboard.voice.unlock.UnlockKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The locked panel on a real device: it lays out inside a keyboard-sized box with every control
 * reachable, rejects a tampered key and accepts a valid one. Keys come from the throwaway test seed.
 */
class LockedPanelDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val testPublicKey = UnlockKey.decode("A6EHv_POEL4dcN0Y50vAmWfk1jCbpQ1fHdyGZBJVMbg")!!
    private val goodKey = "SK1-U0tEMTpvcmRlci0x.nHkc9CWn5P4pIjBZwyB41u0tbI-Q59ruTtkHkx6y0VyhaZOZIYlc7OfXZBSBtDKwgHxwQ7raQMMybhX--m90Cg"

    @After fun clean() { DictationAccess.prefs(context).edit().remove(DictationAccess.KEY_UNLOCKED).commit() }

    private fun walk(v: View): List<View> =
        if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { walk(v.getChildAt(it)) } else listOf(v)

    private fun build(onSwitch: () -> Unit = {}, onUnlocked: () -> Unit = {}): LockedPanel {
        lateinit var panel: LockedPanel
        instrumentation.runOnMainSync {
            panel = LockedPanel(context, onSwitch, onUnlocked, testPublicKey, "https://buy.stripe.com/x")
            val w = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
            val h = View.MeasureSpec.makeMeasureSpec(760, View.MeasureSpec.EXACTLY)
            panel.measure(w, h)
            panel.layout(0, 0, 1080, 760)
        }
        return panel
    }

    @Test fun theLockedPanelShowsEveryControlInsideAKeyboardSizedBox() {
        val panel = build()
        val labels = walk(panel).filterIsInstance<Button>().associateBy { it.text.toString() }
        for (label in listOf("Unlock for \$2.99, one time", "Paste key", "Open unlock screen", "Settings and privacy", "Switch keyboard")) {
            val b = labels[label] ?: throw AssertionError("missing button $label in ${labels.keys}")
            assertTrue("$label has a size", b.width > 0 && b.height > 0)
        }
        val text = walk(panel).filterIsInstance<TextView>().joinToString("\n") { it.text }
        assertTrue(text, text.contains("nothing ever leaves your phone"))
        assertFalse(text, text.contains("trial", ignoreCase = true))
    }

    @Test fun aTamperedKeyIsRejectedAndAValidOneUnlocks() {
        var unlocked = 0
        val panel = build(onUnlocked = { unlocked++ })
        var ok = true
        instrumentation.runOnMainSync {
            ok = panel.tryKey(goodKey.dropLast(2) + (if (goodKey.endsWith("Cg")) "Cw" else "Cg"))
        }
        assertFalse(ok)
        assertFalse(DictationAccess.isUnlocked(context))
        instrumentation.runOnMainSync { ok = panel.tryKey(goodKey) }
        assertTrue(ok)
        assertTrue(DictationAccess.isUnlocked(context))
        Thread.sleep(LockedPanel.THANKS_MS + 800)
        assertEquals(1, unlocked)
    }

    @Test fun theSwitchKeyboardControlIsWired() {
        var switched = 0
        val panel = build(onSwitch = { switched++ })
        instrumentation.runOnMainSync {
            walk(panel).filterIsInstance<Button>().first { it.text.toString() == "Switch keyboard" }.performClick()
        }
        assertEquals(1, switched)
    }
}
