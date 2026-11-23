// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.content.ComponentName
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until

/**
 * The emulator sometimes leaves Gboard bound and a "isn't responding" dialog on top.
 * showSoftInput is then ignored ("view is not served") and the voice key never appears.
 */
object SmokeDevice {
    fun openKeyboard(device: UiDevice, field: String? = null, timeoutMs: Long = 45_000, waitForKey: Boolean = true) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        KeyboardTestActivity.instance?.finish()
        val intent = Intent().apply {
            component = ComponentName(context.packageName, KeyboardTestActivity::class.java.name)
            if (field != null) putExtra(KeyboardTestActivity.EXTRA_FIELD, field)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        instrumentation.startActivitySync(intent)
        if (!waitForKey) return
        val pkg = context.packageName
        val end = System.currentTimeMillis() + timeoutMs
        var ticks = 0
        while (System.currentTimeMillis() < end) {
            if (ticks % 3 == 0) clearBlockers(device, pkg)
            device.findObject(By.desc("smoke-field"))?.click()
            if (device.wait(Until.findObject(By.res(pkg, "sk_voice_key")), 1200) != null) return
            ticks++
        }
        throw AssertionError("keyboard did not open${field?.let { " for $it" } ?: ""}")
    }

    private fun clearBlockers(device: UiDevice, pkg: String) {
        for (label in listOf("Wait", "Close app", "OK")) {
            try {
                device.findObject(By.text(label))?.let { if (it.isClickable) it.click() }
            } catch (_: StaleObjectException) {
                // The dialog went away between the lookup and the click.
            }
        }
        device.executeShellCommand("ime enable $pkg/helium314.keyboard.latin.LatinIME")
        device.executeShellCommand("ime set $pkg/helium314.keyboard.latin.LatinIME")
        device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
    }
}
