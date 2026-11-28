// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.Manifest
import android.app.Application
import org.junit.runner.RunWith
import helium314.keyboard.StallGuardRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(StallGuardRunner::class)
class PushToTalkRestartTest {
    @Test fun threePressesInARowEachCount() {
        @Suppress("DEPRECATION")
        val app = RuntimeEnvironment.getApplication() as Application
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val controller = PushToTalkController(app, {})
        repeat(3) {
            assertTrue(controller.onPress())
            controller.onRelease()
        }
        assertEquals(3, controller.pressesForTest)
    }

    @Test fun aPressAfterTheFieldWouldBeClearedStillCounts() {
        @Suppress("DEPRECATION")
        val app = RuntimeEnvironment.getApplication() as Application
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val controller = PushToTalkController(app, {})
        assertTrue(controller.onPress())
        controller.onRelease()
        assertTrue(controller.onPress())
        controller.onRelease()
        assertEquals(2, controller.pressesForTest)
    }

    @Test fun twoHoldsInARowBothTypeEvenWhenTheFirstReplyComesAfterTheSecondPress() {
        // Zen (Nov 28): two dictations of "testing" in a row; the first worked, the second was lost.
        @Suppress("DEPRECATION")
        val app = RuntimeEnvironment.getApplication() as Application
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val typed = ArrayList<String>()
        val finished = ArrayList<Boolean>()
        val controller = PushToTalkController(app, { typed.add(it) }, { finished.add(it) })
        val first = controller.openSessionForTest()
        controller.releaseForTest()
        val second = controller.openSessionForTest() // pressed again before the first reply arrived
        controller.deliverForTest("testing", true, first)
        controller.deliverForTest("testing", true, second) // right behind it, inside the 400 ms retry window
        assertEquals(listOf("testing", "testing"), typed)
        assertEquals(listOf(true), finished) // only the newest hold closes the session
    }

    @Test fun inOrderRepliesStillTypeOnceEach() {
        @Suppress("DEPRECATION")
        val app = RuntimeEnvironment.getApplication() as Application
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val typed = ArrayList<String>()
        val controller = PushToTalkController(app, { typed.add(it) })
        val first = controller.openSessionForTest()
        controller.deliverForTest("testing", false, first)
        controller.deliverForTest("testing", false, first) // a messenger retry: one copy
        controller.deliverForTest("", true, first)
        val second = controller.openSessionForTest()
        controller.deliverForTest("testing", true, second)
        assertEquals(listOf("testing", "testing"), typed)
    }

    @Test fun aStrayReplyAfterTheSessionClosedIsStillDropped() {
        @Suppress("DEPRECATION")
        val app = RuntimeEnvironment.getApplication() as Application
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val typed = ArrayList<String>()
        val controller = PushToTalkController(app, { typed.add(it) })
        val session = controller.openSessionForTest()
        controller.deliverForTest("hello", true, session)
        controller.deliverForTest("hello again", true, session) // the session is closed
        assertEquals(listOf("hello"), typed)
    }
}
