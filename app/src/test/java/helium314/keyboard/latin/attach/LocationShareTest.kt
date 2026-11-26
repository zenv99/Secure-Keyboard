// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.attach

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocationShareTest {
    @Test fun manifestDoesNotRequestLocation() {
        val text = File("src/main/AndroidManifest.xml").readText()
        assertFalse(text.contains("android.permission.INTERNET"))
        assertTrue(text.contains("""android:name="android.permission.ACCESS_COARSE_LOCATION" tools:node="remove""""))
        assertTrue(text.contains("""android:name="android.permission.ACCESS_FINE_LOCATION" tools:node="remove""""))
        assertTrue(text.contains("""android:name="android.permission.ACCESS_BACKGROUND_LOCATION" tools:node="remove""""))
        assertFalse(text.contains("LocationTrampolineActivity"))
        assertFalse(text.contains("android.permission.RECEIVE_BOOT_COMPLETED"))
    }
}
