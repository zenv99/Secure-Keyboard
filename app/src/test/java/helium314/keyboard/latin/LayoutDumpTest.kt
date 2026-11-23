// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View.MeasureSpec
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * dumpsys input_method calls [LatinIME.dump]. That text is key geometry only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodService::class])
class LayoutDumpTest {
    private val allowed = Regex(
        "SK_LAYOUT begin|SK_LAYOUT end|height=0|" +
            "view x=-?\\d+ y=-?\\d+ w=\\d+ h=\\d+|" +
            "key code=-?\\d+ x=-?\\d+ y=-?\\d+ w=\\d+ h=\\d+|" +
            "voice x=-?\\d+ y=-?\\d+ w=\\d+ h=\\d+"
    )

    @Test fun dumpIsKeyGeometryAndNothingTyped() {
        ShadowLog.stream = System.out
        val latinIME = Robolectric.setupService(LatinIME::class.java)
        val switcher = KeyboardSwitcher.getInstance()
        switcher.onCreateInputView(latinIME, true)
        switcher.reloadMainKeyboard()
        val view = switcher.mainKeyboardView!!
        view.measure(
            MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(700, MeasureSpec.EXACTLY),
        )
        view.layout(0, 1600, 1080, 2300)

        val field = "secretfieldtextzz"
        val composing = "secretcomposingzz"
        val clip = "secretclipboardzz"
        val history = "secrethistoryzz"
        ShadowInputMethodService.text = field
        ShadowInputMethodService.selectionStart = field.length
        ShadowInputMethodService.selectionEnd = field.length
        for (ch in composing) {
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(ch.code))
        }
        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(' '.code))
        for (ch in history) {
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(ch.code))
        }
        val clipboard = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("clip", clip))

        val writer = StringWriter()
        latinIME.dump(java.io.FileDescriptor.out, PrintWriter(writer), emptyArray())
        val dumped = writer.toString()
        assertFalse(field in dumped, dumped)
        assertFalse(composing in dumped, dumped)
        assertFalse(clip in dumped, dumped)
        assertFalse(history in dumped, dumped)
        for (line in dumped.lines().filter { it.isNotBlank() }) {
            assertTrue(allowed.matches(line), line)
        }
        assertTrue(dumped.contains("view x="), dumped)
        assertTrue(Regex("key code=97 x=-?\\d+ y=-?\\d+ w=[1-9]\\d* h=[1-9]\\d*").containsMatchIn(dumped), dumped)
    }
}
