// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import helium314.keyboard.StallGuardRunner
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(StallGuardRunner::class)
class UnlockActivityTest {
    private fun show(): List<View> {
        val activity = Robolectric.buildActivity(UnlockActivity::class.java).setup().get()
        fun walk(v: View): List<View> = if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { walk(v.getChildAt(it)) } else listOf(v)
        return walk(activity.window.decorView)
    }

    private fun texts(views: List<View>) = views.filter { it is TextView }.map { (it as TextView).text.toString() }

    @After fun cleanUp() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        DictationAccess.prefs(ctx).edit().clear().commit()
    }

    @Test fun theScreenTellsTheStoryAndKeepsRestoreVisible() {
        val shown = texts(show())
        assertTrue(shown.any { it.contains("harder than we ever imagined") && it.contains("$2.99") && it.contains("unlocks everything for good") })
        assertTrue(shown.any { it.contains("nothing ever leaves your phone") })
        assertTrue(shown.any { it.contains("Thank you for supporting us.") })
        assertTrue(shown.contains("Unlock for $2.99, one time"))
        assertTrue(shown.contains("Not now"))
        assertTrue(shown.contains("Paste from clipboard"), "restore stays one paste away")
        assertTrue(shown.contains("Unlock"))
        assertFalse(shown.any { it.contains("trial", ignoreCase = true) || it.contains("Typing is always free") || it.contains("free for") })
    }

    @Test fun anUnlockedPhoneSeesOnlyTheThanks() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        DictationAccess.prefs(ctx).edit().putBoolean("unlocked", true).commit()
        val views = show()
        assertTrue(texts(views).any { it.startsWith("Secure Keyboard is unlocked for good. Thank you") })
        assertFalse(views.any { it is Button })
    }
}
