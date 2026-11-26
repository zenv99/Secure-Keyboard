// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.content.ComponentName
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Setup used to trap the user. v1.0.9 had no Up arrow, Finished closed the app,
 * and system back from the first steps left the app so the next launch opened
 * the wizard again. Up and system back now reach main settings, and Finished
 * does too.
 */
class SetupNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    // Read the title from the build under test. The debug build has its own app name.
    private val settingsTitle = instrumentation.targetContext.getString(helium314.keyboard.latin.R.string.ime_settings)
    private val ime = "${instrumentation.targetContext.packageName}/helium314.keyboard.latin.LatinIME"

    @After fun restoreKeyboard() {
        device.executeShellCommand("ime enable $ime")
        device.executeShellCommand("ime set $ime")
        device.pressHome()
    }

    @Test fun upAndBackLeaveSetupForMainSettingsAndTheAppCanExit() {
        leaveWizardWithUp()
        leaveWizardWithSystemBack()
        leaveASettingsScreenWithUpAndBack()
        finishSetupLandsOnMainSettings()
        relaunchDoesNotReturnToTheWizard()
    }

    private fun leaveWizardWithUp() {
        launch(forceWelcome = true)
        waitDesc("setup-checklist")
        clickDesc("Previous")
        waitText(settingsTitle)
        assertNull("Up reopened the wizard", device.findObject(By.desc("setup-checklist")))
        device.pressBack()
        assertLeftTheApp()
    }

    private fun leaveWizardWithSystemBack() {
        launch(forceWelcome = true)
        waitDesc("setup-checklist")
        device.pressBack()
        waitText(settingsTitle)
        assertNull("system back reopened the wizard", device.findObject(By.desc("setup-checklist")))
    }

    private fun leaveASettingsScreenWithUpAndBack() {
        clickText("Preferences")
        waitText("Show key hints")
        clickDesc("Previous")
        waitText(settingsTitle)
        assertNull(device.findObject(By.text("Show key hints")))
        clickText("Preferences")
        waitText("Show key hints")
        device.pressBack()
        waitText(settingsTitle)
        assertNull("system back left Preferences", device.findObject(By.text("Show key hints")))
        assertNull("system back opened the wizard", device.findObject(By.desc("setup-checklist")))
        device.pressBack()
        assertLeftTheApp()
    }

    private fun finishSetupLandsOnMainSettings() {
        launch(forceWelcome = true)
        waitDesc("setup-checklist")
        device.executeShellCommand("ime enable $ime")
        device.executeShellCommand("ime set $ime")
        // Finish and Configure sit at the bottom of a scrolling page, below the top bar.
        var button: androidx.test.uiautomator.UiObject2? = null
        for (attempt in 0 until 6) {
            button = device.findObject(By.desc("setup-finish")) ?: device.findObject(By.desc("setup-configure"))
            if (button != null) break
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                device.displayWidth / 2, device.displayHeight / 4, 20)
            Thread.sleep(500)
        }
        (button ?: throw AssertionError("missing setup-finish and setup-configure after scrolling")).click()
        waitText(settingsTitle)
        assertNull("setup completed on a dead end", device.findObject(By.desc("setup-checklist")))
        device.pressBack()
        assertLeftTheApp()
    }

    private fun relaunchDoesNotReturnToTheWizard() {
        device.executeShellCommand("ime enable $ime")
        device.executeShellCommand("ime set $ime")
        launch(forceWelcome = false)
        waitText(settingsTitle)
        assertNull("a configured launch opened the wizard", device.findObject(By.desc("setup-checklist")))
        device.pressBack()
        assertLeftTheApp()
    }

    private fun launch(forceWelcome: Boolean) {
        val context = instrumentation.targetContext
        val intent = Intent().apply {
            component = ComponentName(context, "helium314.keyboard.settings.SettingsActivity")
            putExtra("force_welcome", forceWelcome)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        instrumentation.startActivitySync(intent)
    }

    private fun clickDesc(desc: String) {
        waitDesc(desc).click()
    }

    private fun clickText(text: String) {
        waitText(text).click()
    }

    private fun waitDesc(desc: String) =
        device.wait(Until.findObject(By.desc(desc)), 20_000)
            ?: throw AssertionError("missing content description $desc")

    private fun waitText(text: String) =
        device.wait(Until.findObject(By.text(text)), 20_000)
            ?: throw AssertionError("missing text $text")

    private fun assertLeftTheApp() {
        device.wait(Until.gone(By.text(settingsTitle)), 5_000)
        assertNull(device.findObject(By.text(settingsTitle)))
        assertNull(device.findObject(By.desc("setup-checklist")))
        assertNotNull(device)
    }
}
