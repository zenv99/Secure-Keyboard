// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.latin.R
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(StallGuardRunner::class)
class ReleasesLinkTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun opensTheReleasesPageInTheBrowser() {
        assertTrue(ReleasesLink.open(app))
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://github.com/zenv99/Secure-Keyboard/releases", started.dataString)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(null, started.component, "an implicit intent, so the system picks the browser")
    }

    @Test fun noBrowserShowsAToast() {
        shadowOf(app).checkActivities(true)
        assertFalse(ReleasesLink.open(app))
        assertEquals(app.getString(R.string.check_for_updates_no_browser), ShadowToast.getTextOfLatestToast())
    }
}
