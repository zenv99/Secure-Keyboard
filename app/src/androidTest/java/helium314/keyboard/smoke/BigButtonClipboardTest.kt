// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import helium314.keyboard.latin.LatinIME
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A long clip and the clipboard history must not push, shrink, or cover the big button.
 */
class BigButtonClipboardTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    @After fun close() {
        device.setOrientationNatural()
        device.pressBack()
        KeyboardTestActivity.instance?.finish()
    }

    @Test fun longClipAndHistoryKeepTheButtonOnScreen() {
        open()
        val ime = LatinIME.instanceForTest ?: throw AssertionError("keyboard service was not created")
        val clip = "copied ".repeat(80)
        instrumentation.runOnMainSync { ime.showLongClipChipForTest(clip) }
        Thread.sleep(400)
        assertButton(ime, "portrait clip chip")

        instrumentation.runOnMainSync { ime.showClipboardHistoryForTest() }
        Thread.sleep(500)
        assertButton(ime, "portrait clipboard history")

        device.setOrientationLandscape()
        // Rotation can hide the keyboard. v1.0.7 does not show it again until the field is tapped.
        open()
        val landscape = LatinIME.instanceForTest ?: throw AssertionError("keyboard was not created after rotation")
        instrumentation.runOnMainSync { landscape.showLongClipChipForTest(clip) }
        Thread.sleep(400)
        assertButton(landscape, "landscape clip chip")
        instrumentation.runOnMainSync { landscape.showClipboardHistoryForTest() }
        Thread.sleep(500)
        assertButton(landscape, "landscape clipboard history")

        device.setOrientationNatural()
        open()
        val portrait = LatinIME.instanceForTest ?: throw AssertionError("keyboard was not created after returning to portrait")
        instrumentation.runOnMainSync { portrait.setOneHandedForTest(true) }
        Thread.sleep(500)
        instrumentation.runOnMainSync { portrait.showLongClipChipForTest(clip) }
        Thread.sleep(400)
        assertButton(portrait, "one-handed clip chip")
        instrumentation.runOnMainSync { portrait.showClipboardHistoryForTest() }
        Thread.sleep(500)
        assertButton(portrait, "one-handed clipboard history")
        instrumentation.runOnMainSync { portrait.setOneHandedForTest(false) }
    }

    private fun assertButton(ime: LatinIME, label: String) {
        var ok = false
        var detail = ""
        val end = System.currentTimeMillis() + 4000
        while (System.currentTimeMillis() < end && !ok) {
        instrumentation.runOnMainSync {
            val key = ime.window?.window?.decorView?.findViewById<android.view.View>(helium314.keyboard.latin.R.id.sk_voice_key)
            if (key == null || !key.isShown || key.width < 40 || key.height < 20) {
                detail = "missing or shrunk key=${key?.width}x${key?.height} shown=${key?.isShown}"
                return@runOnMainSync
            }
            val visible = Rect()
            if (!key.getGlobalVisibleRect(visible)) {
                detail = "not on screen"
                return@runOnMainSync
            }
            val screen = Rect(0, 0, device.displayWidth, device.displayHeight)
            val fully = visible.width() >= (key.width * 0.95f).toInt()
                && visible.height() >= (key.height * 0.95f).toInt()
                && screen.contains(visible)
            detail = "visible=$visible screen=$screen key=${key.width}x${key.height}"
            ok = fully
        }
            if (!ok) Thread.sleep(200)
        }
        assertTrue("$label $detail", ok)
    }

    private fun open() {
        SmokeDevice.openKeyboard(device, KeyboardTestActivity.FIELD_WHATSAPP)
    }
}
