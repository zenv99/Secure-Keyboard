// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View.MeasureSpec
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.StallGuardRunner
import helium314.keyboard.latin.LatinIME
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Holding space turns the keyboard into a trackpad. Only the key labels may go: nothing is
 * painted over the whole keyboard (that was the white sheet seen while dragging).
 */
@RunWith(StallGuardRunner::class)
@Config(shadows = [ShadowInputMethodService::class])
class TrackpadSurfaceTest {

    /** Draws straight to this canvas (hardware path) and records what covers the whole view. */
    private class RecordingCanvas(bitmap: Bitmap, private val w: Int, private val h: Int) : Canvas(bitmap) {
        var fullCovers = 0
        var texts = 0
        override fun isHardwareAccelerated() = true
        private fun covers(l: Float, t: Float, r: Float, b: Float) =
            (r - l) >= w * 0.9f && (b - t) >= h * 0.9f
        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            if (covers(left, top, right, bottom)) fullCovers++
            super.drawRect(left, top, right, bottom, paint)
        }
        override fun drawRect(rect: RectF, paint: Paint) {
            if (covers(rect.left, rect.top, rect.right, rect.bottom)) fullCovers++
            super.drawRect(rect, paint)
        }
        override fun drawPaint(paint: Paint) { fullCovers++; super.drawPaint(paint) }
        override fun drawColor(color: Int) { fullCovers++; super.drawColor(color) }
        override fun drawText(text: String, x: Float, y: Float, paint: Paint) { texts++; super.drawText(text, x, y, paint) }
        override fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: Paint) {
            texts++; super.drawText(text, index, count, x, y, paint)
        }
        override fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
            texts++; super.drawText(text, start, end, x, y, paint)
        }
        override fun drawText(text: String, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
            texts++; super.drawText(text, start, end, x, y, paint)
        }
        override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
            if (bitmap.width >= w * 0.9f && bitmap.height >= h * 0.9f) fullCovers++
            super.drawBitmap(bitmap, left, top, paint)
        }
    }

    private fun keyboardView(): MainKeyboardView {
        val latinIME = Robolectric.setupService(LatinIME::class.java)
        val switcher = KeyboardSwitcher.getInstance()
        switcher.onCreateInputView(latinIME, true)
        switcher.reloadMainKeyboard()
        val view = switcher.mainKeyboardView!!
        view.measure(
            MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(700, MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 1080, 700)
        return view
    }

    private fun render(view: MainKeyboardView): RecordingCanvas {
        val canvas = RecordingCanvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888), view.width, view.height)
        view.draw(canvas)
        return canvas
    }

    @Test fun dragPaintsNothingOverTheWholeKeyboard() {
        ShadowInputMethodService.reset()
        val view = keyboardView()
        val normal = render(view)
        view.setTrackpadHighlight(true)
        val dragging = render(view)
        assertTrue(view.isTrackpadHighlightShown)
        assertEquals(normal.fullCovers, dragging.fullCovers, "the trackpad must not change the keyboard background")
        assertTrue(normal.texts > 0, "labels are drawn normally")
        assertEquals(0, dragging.texts, "labels are hidden while dragging")
        view.setTrackpadHighlight(false)
        val after = render(view)
        assertEquals(normal.fullCovers, after.fullCovers)
        assertEquals(normal.texts, after.texts)
    }
}
