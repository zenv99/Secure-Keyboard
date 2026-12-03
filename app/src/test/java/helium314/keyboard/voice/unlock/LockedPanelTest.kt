// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.StallGuardRunner
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the locked keyboard shows, and what the buttons do. Keys are from the throwaway test seed. */
@RunWith(StallGuardRunner::class)
class LockedPanelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val testPublicKey = UnlockKey.decode("A6EHv_POEL4dcN0Y50vAmWfk1jCbpQ1fHdyGZBJVMbg")!!
    private val goodKey = "SK1-U0tEMTpvcmRlci0x.nHkc9CWn5P4pIjBZwyB41u0tbI-Q59ruTtkHkx6y0VyhaZOZIYlc7OfXZBSBtDKwgHxwQ7raQMMybhX--m90Cg"

    @After fun cleanUp() { DictationAccess.prefs(context).edit().clear().commit() }

    private fun walk(v: View): List<View> =
        if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { walk(v.getChildAt(it)) } else listOf(v)

    private fun texts(v: View) = walk(v).filterIsInstance<TextView>().map { it.text.toString() }
    private fun button(v: View, label: String) = walk(v).filterIsInstance<Button>().first { it.text.toString() == label }

    private fun panel(switched: () -> Unit = {}, unlocked: () -> Unit = {}) =
        LockedPanel(context, switched, unlocked, testPublicKey, "https://buy.stripe.com/x")

    private fun copy(text: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("k", text))
    }

    @Test fun withNoKeyThePanelShowsTheStoryAndEveryControl() {
        val shown = texts(panel())
        assertTrue(shown.any { it.contains("harder than we ever imagined") && it.contains("$2.99") })
        assertTrue(shown.any { it.contains("nothing ever leaves your phone") })
        assertTrue(shown.any { it.contains("Thank you for supporting us") })
        for (label in listOf("Unlock for $2.99, one time", "Paste key", "Open unlock screen", "Settings and privacy", "Switch keyboard"))
            assertTrue(shown.isNotEmpty() && walk(panel()).filterIsInstance<Button>().any { it.text.toString() == label }, label)
        assertFalse(shown.any { it.contains("trial", ignoreCase = true) || it.contains("Typing is always free") })
    }

    @Test fun pastingAValidKeyUnlocksAndHandsTheKeysBack() {
        var unlocked = 0
        val p = panel(unlocked = { unlocked++ })
        copy("  $goodKey ")
        button(p, "Paste key").performClick()
        assertTrue(DictationAccess.isUnlocked(context))
        assertTrue(texts(p).any { it.contains("unlocked for good") })
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(1, unlocked)
    }

    @Test fun aTamperedKeyIsRejectedAndNothingIsStored() {
        var unlocked = 0
        val p = panel(unlocked = { unlocked++ })
        copy(goodKey.dropLast(2) + (if (goodKey.endsWith("Cg")) "Cw" else "Cg"))
        button(p, "Paste key").performClick()
        assertFalse(DictationAccess.isUnlocked(context))
        assertTrue(texts(p).any { it.contains("not valid") })
        copy("")
        button(p, "Paste key").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(0, unlocked)
    }

    @Test fun theSwitchKeyboardControlSwitches() {
        var switched = 0
        button(panel(switched = { switched++ }), "Switch keyboard").performClick()
        assertEquals(1, switched)
    }

    @Test fun buyOpensTheCheckoutInTheBrowser() {
        button(panel(), "Unlock for $2.99, one time").performClick()
        val intent = shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals("https://buy.stripe.com/x", intent.data.toString())
    }

    @Test fun syncAddsThePanelOnlyWhileLockedAndNeverTouchesTheKeys() {
        val root = FrameLayout(context)
        val keys = View(context)
        root.addView(keys)
        LockedPanel.sync(root, locked = true) {}
        assertNotNull(root.findViewWithTag(LockedPanel.TAG))
        assertEquals(2, root.childCount)
        LockedPanel.sync(root, locked = true) {}
        assertEquals(2, root.childCount, "added once")
        LockedPanel.sync(root, locked = false) {}
        assertNull(root.findViewWithTag(LockedPanel.TAG))
        assertEquals(1, root.childCount)
        assertEquals(keys, root.getChildAt(0), "the keys are the same view, untouched")
    }
}
