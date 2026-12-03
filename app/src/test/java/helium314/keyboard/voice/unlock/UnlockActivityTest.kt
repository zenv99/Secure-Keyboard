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

    @Test fun theScreenTellsTheStoryTheTrialAndKeepsRestoreVisible() {
        val shown = texts(show())
        assertTrue(shown.any { it.contains("harder than we ever imagined") && it.contains("$2.99") && it.contains("No subscription, ever") })
        assertTrue(shown.any { it.contains("Thank you for supporting us.") })
        assertTrue(shown.any { it.startsWith("Your free trial starts with your first dictation") })
        assertTrue(shown.any { it.contains("Typing is always free") })
        assertTrue(shown.contains("Unlock dictation for $2.99, one time"))
        assertTrue(shown.contains("Not now"))
        assertTrue(shown.contains("Paste from clipboard"), "restore stays one paste away")
        assertTrue(shown.contains("Unlock"))
    }

    @Test fun trialCountdownIsHonest() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        repeat(5) { DictationAccess.recordDictation(ctx, payments = true) }
        assertTrue(texts(show()).contains("Free trial: 15 of 20 dictations and 7 days left."))
        repeat(15) { DictationAccess.recordDictation(ctx, payments = true) }
        assertTrue(texts(show()).any { it.startsWith("Your free trial has ended") })
    }

    @Test fun anUnlockedPhoneSeesOnlyTheThanks() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        DictationAccess.prefs(ctx).edit().putBoolean("unlocked", true).commit()
        val views = show()
        assertTrue(texts(views).any { it.startsWith("Dictation is unlocked for good. Thank you") })
        assertFalse(views.any { it is Button })
    }
}
