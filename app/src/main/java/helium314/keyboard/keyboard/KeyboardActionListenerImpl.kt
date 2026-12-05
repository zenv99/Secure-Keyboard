// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.content.res.Resources
import android.text.InputType
import android.util.SparseArray
import android.view.Choreographer
import android.view.KeyEvent
import android.view.inputmethod.InputMethodSubtype
import androidx.core.util.forEach
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import helium314.keyboard.compat.CompatBreakIterator
import helium314.keyboard.event.Event
import helium314.keyboard.event.HangulEventDecoder
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.event.HardwareEventDecoder
import helium314.keyboard.event.HardwareKeyboardEventDecoder
import helium314.keyboard.keyboard.internal.LayoutDirective
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.EmojiAltPhysicalKeyDetector
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.InputPointers
import helium314.keyboard.latin.common.WordBreakIterator
import helium314.keyboard.latin.common.combiningRange
import helium314.keyboard.latin.common.stepsToCharCount
import helium314.keyboard.latin.inputlogic.InputLogic
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.BackgroundGatheringCache
import helium314.keyboard.latin.utils.RecapitalizeMode
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.prefs
import kotlin.math.abs

class KeyboardActionListenerImpl(private val latinIME: LatinIME, private val inputLogic: InputLogic) : KeyboardActionListener {

    private val connection = inputLogic.mConnection
    private val emojiAltPhysicalKeyDetector by lazy { EmojiAltPhysicalKeyDetector(latinIME.resources) }

    // We expect to have only one decoder in almost all cases, hence the default capacity of 1.
    // If it turns out we need several, it will get grown seamlessly.
    private val hardwareEventDecoders: SparseArray<HardwareEventDecoder> = SparseArray(1)

    private val keyboardSwitcher = KeyboardSwitcher.getInstance()
    private val settings = Settings.getInstance()
    private val audioAndHapticFeedbackManager = AudioAndHapticFeedbackManager.getInstance()

    // language slide state
    private var initialSubtype: InputMethodSubtype? = null
    private var subtypeSwitchCount = 0

    override fun onPressKey(primaryCode: Int, repeatCount: Int, pointerCount: Int, hapticEvent: HapticEvent) {
        metaOnPressKey(primaryCode)
        if (primaryCode == KeyCode.VOICE_INPUT && repeatCount == 0) latinIME.onPushToTalkPress()
        keyboardSwitcher.onPressKey(primaryCode, pointerCount, latinIME.currentAutoCapsState, latinIME.currentRecapitalizeState)
        // we need to use LatinIME for handling of key-down audio and haptics
        latinIME.hapticAndAudioFeedback(primaryCode, repeatCount, hapticEvent)
    }

    override fun onLongPressKey(primaryCode: Int) {
        metaOnLongPressKey(primaryCode)
        performHapticFeedback(HapticEvent.KEY_LONG_PRESS)
    }

    override fun onReleaseKey(primaryCode: Int, withSliding: Boolean) {
        metaOnReleaseKey(primaryCode)
        if (primaryCode == KeyCode.VOICE_INPUT) latinIME.onPushToTalkRelease()
        keyboardSwitcher.onReleaseKey(primaryCode, withSliding, latinIME.currentAutoCapsState, latinIME.currentRecapitalizeState)
    }

    override fun onKeyUp(keyCode: Int, keyEvent: KeyEvent): Boolean {
        emojiAltPhysicalKeyDetector.onKeyUp(keyEvent)
        if (!settings.current.mEnableHardwareKeyboard)
            return false

        val keyIdentifier = keyEvent.deviceId.toLong() shl 32 + keyEvent.keyCode
        return inputLogic.mCurrentlyPressedHardwareKeys.remove(keyIdentifier)
    }

    override fun onKeyDown(keyCode: Int, keyEvent: KeyEvent): Boolean {
        emojiAltPhysicalKeyDetector.onKeyDown(keyEvent)
        if (!settings.current.mEnableHardwareKeyboard)
            return false

        val event: Event
        if (settings.current.mLocale.language == "ko") { // todo: this does not appear to be the right place
            val subtype = keyboardSwitcher.keyboard?.mId?.subtype ?: RichInputMethodManager.getInstance().currentSubtype
            event = HangulEventDecoder.decodeHardwareKeyEvent(subtype, keyEvent) {
                getHardwareKeyEventDecoder(keyEvent.deviceId).decodeHardwareKey(keyEvent)
            }
        } else {
            event = getHardwareKeyEventDecoder(keyEvent.deviceId).decodeHardwareKey(keyEvent)
        }

        if (event.isHandled) {
            inputLogic.onCodeInput(
                settings.current, event,
                keyboardSwitcher.keyboardCapsMode, // TODO: this is not necessarily correct for a hardware keyboard right now
                latinIME.mHandler
            )
            return true
        }
        return false
    }

    override fun onCodeInput(primaryCode: Int, x: Int, y: Int, isKeyRepeat: Boolean) {
        when (primaryCode) {
            KeyCode.TOGGLE_AUTOCORRECT -> return settings.toggleAutoCorrect()
            KeyCode.TOGGLE_INCOGNITO_MODE -> {
                settings.toggleAlwaysIncognitoMode()
                BackgroundGatheringCache.clear()
                latinIME.setGestureDataGatheringMode(latinIME.currentInputEditorInfo, false)
                return
            }
            KeyCode.BACKGROUND_GATHERING, KeyCode.BACKGROUND_GATHERING_TEMP_OFF -> {
                BackgroundGatheringCache.clear()
                return
            }
        }
        if (Settings.getValues().mIsLocked && KeyCode.isIsBlockedWhenLocked(primaryCode))
            return
        val mkv = keyboardSwitcher.mainKeyboardView

        // checking if the character is a combining accent
        val event = if (primaryCode in combiningRange) { // todo: should this be done later, maybe in inputLogic?
            Event.createSoftwareDeadEvent(primaryCode, 0, metaState,
                mkv?.getKeyX(x) ?: Constants.NOT_A_COORDINATE, mkv?.getKeyY(y) ?: Constants.NOT_A_COORDINATE, null)
        } else {
            // todo:
            //  setting meta shift should only be done for arrow and similar cursor movement keys
            //  should only be enabled once it works more reliably (currently depends on app for some reason)
//            if (mkv.keyboard?.mId?.isAlphabetShiftedManually == true)
//                Event.createSoftwareKeypressEvent(primaryCode, metaState or KeyEvent.META_SHIFT_ON, mkv.getKeyX(x), mkv.getKeyY(y), isKeyRepeat)
//            else Event.createSoftwareKeypressEvent(primaryCode, metaState, mkv.getKeyX(x), mkv.getKeyY(y), isKeyRepeat)
            Event.createSoftwareKeypressEvent(primaryCode, metaState,
                mkv?.getKeyX(x) ?: Constants.NOT_A_COORDINATE, mkv?.getKeyY(y) ?: Constants.NOT_A_COORDINATE, isKeyRepeat)
        }
        latinIME.onEvent(event)
        metaAfterCodeInput(primaryCode)
    }

    override fun onTextInput(text: String?) = latinIME.onTextInput(text)

    override fun onContent(content: InputContentInfoCompat) {
        val editorInfo = latinIME.currentInputEditorInfo
        val editorMimeTypes = EditorInfoCompat.getContentMimeTypes(editorInfo)
        if (editorMimeTypes.any { content.description.hasMimeType(it) }) {
            connection.commitContent(content, editorInfo)
        } else if (editorMimeTypes.isEmpty()) { // make the fallback optional?
            latinIME.clipboardHistoryManager.pasteWithoutChangingClips(content)
        }
    }

    override fun onStartBatchInput() = latinIME.onStartBatchInput()

    override fun onUpdateBatchInput(batchPointers: InputPointers?) = latinIME.onUpdateBatchInput(batchPointers)

    override fun onEndBatchInput(batchPointers: InputPointers?) = latinIME.onEndBatchInput(batchPointers)

    override fun onCancelBatchInput() = latinIME.onCancelBatchInput()

    // User released a finger outside any key
    override fun onCancelInput() { latinIME.onPushToTalkRelease() }

    override fun onFinishSlidingInput() =
        keyboardSwitcher.onFinishSlidingInput(latinIME.currentAutoCapsState, latinIME.currentRecapitalizeState)

    override fun onCustomRequest(request: KeyboardActionListener.CustomAction) = when (request) {
        KeyboardActionListener.CustomAction.SHOW_INPUT_METHOD_PICKER -> latinIME.showInputPickerDialog()
        KeyboardActionListener.CustomAction.TOUCHPAD_ON -> {
            beginTrackpad()
            true
        }
        KeyboardActionListener.CustomAction.TOUCHPAD_OFF -> {
            endTrackpad()
            true
        }
        KeyboardActionListener.CustomAction.PERFORM_HAPTIC -> {
            performHapticFeedback(HapticEvent.KEY_LONG_PRESS)
            true
        }
    }

    override fun onHorizontalSpaceSwipe(steps: Int): Boolean = when (Settings.getValues().mSpaceSwipeHorizontal) {
        KeyboardActionListener.SwipeAction.MOVE_CURSOR -> onMoveCursorHorizontally(steps)
        KeyboardActionListener.SwipeAction.SWITCH_LANGUAGE -> onLanguageSlide(steps)
        KeyboardActionListener.SwipeAction.TOGGLE_NUMPAD -> {
            toggleLayout(LayoutDirective.Utility.NUMPAD, latinIME.currentAutoCapsState, latinIME.currentRecapitalizeState)
            true
        }
        KeyboardActionListener.SwipeAction.TOGGLE_DPAD -> {
            toggleLayout(LayoutDirective.Utility.DPAD, latinIME.currentAutoCapsState, latinIME.currentRecapitalizeState)
            true
        }
        else -> false
    }

    override fun onVerticalSpaceSwipe(steps: Int): Boolean = when (Settings.getValues().mSpaceSwipeVertical) {
        KeyboardActionListener.SwipeAction.MOVE_CURSOR -> onMoveCursorVertically(steps)
        KeyboardActionListener.SwipeAction.SWITCH_LANGUAGE -> onLanguageSlide(steps)
        KeyboardActionListener.SwipeAction.TOGGLE_NUMPAD -> {
            toggleLayout(LayoutDirective.Utility.NUMPAD, latinIME.currentAutoCapsState, latinIME.currentRecapitalizeState)
            true
        }
        KeyboardActionListener.SwipeAction.TOGGLE_DPAD -> {
            toggleLayout(LayoutDirective.Utility.DPAD, latinIME.currentAutoCapsState, latinIME.currentRecapitalizeState)
            true
        }
        KeyboardActionListener.SwipeAction.HIDE_KEYBOARD -> {
            latinIME.requestHideSelf(0)
            true
        }
        KeyboardActionListener.SwipeAction.TOUCHPAD_MODE -> {
            // Activate touchpad mode - the actual cursor movement will be handled in PointerTracker

            // Activation and ensure enough room for navigation.
            val requiredSteps = 3

            if (abs(steps) >= requiredSteps) {
                TouchpadHandler.setTouchpadModeActive(true)
                true
            } else {
                false
            }
        }
        else -> false
    }

    override fun onEndSpaceSwipe() {
        initialSubtype = null
        subtypeSwitchCount = 0
    }

    override fun toggleLayout(layout: LayoutDirective.Utility, autoCapsFlags: Int, recapitalizeMode: RecapitalizeMode?) {
        keyboardSwitcher.toggleLayout(layout, autoCapsFlags, recapitalizeMode)
    }

    override fun onLongPressAlphaSymbolForNumpad() {
        keyboardSwitcher.onLongPressAlphaSymbolForNumpad()
    }

    override fun onMoveDeletePointer(steps: Int) {
        inputLogic.finishInput()
        val end = connection.expectedSelectionEnd
        val actualSteps = actualSteps(steps)
        val start = connection.expectedSelectionStart + actualSteps
        if (start > end) return
        gestureMoveBackHaptics()
        connection.setSelection(start, end)
    }

    private fun actualSteps(steps: Int): Int {
        val isSwipeWords = settings.current.mDeleteSwipe == 2
        val multiplier = if (isSwipeWords) 50 else 4 // arbitrary but hopefully high enough numbers
        val text = if (steps > 0) connection.getSelectedText(0) ?: return steps
        else connection.getTextBeforeCursor(-steps * multiplier, 0) ?: return steps

        // iterator could be customizable, but should be used consistently if reasonably possible
        val iterator = if (isSwipeWords) WordBreakIterator.getForSpacingAndPunctuations(settings.current.mSpacingAndPunctuations)
        else CompatBreakIterator.graphemeInstance
        return stepsToCharCount(text, steps, iterator)
    }

    override fun onUpWithDeletePointerActive() {
        if (!connection.hasSelection()) return
        inputLogic.finishInput()
        onCodeInput(KeyCode.DELETE, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
    }

    override fun resetMetaState() {
        metaState = 0
    }

    private fun onLanguageSlide(steps: Int): Boolean {
        if (abs(steps) < settings.current.mLanguageSwipeDistance) return false
        val subtypes = SubtypeSettings.getEnabledSubtypes(true)
        if (subtypes.size <= 1) { // only allow if we have more than one subtype
            return false
        }
        // decide next or previous dependent on up or down
        val current = RichInputMethodManager.getInstance().currentSubtype.rawSubtype
        var wantedIndex = subtypes.indexOf(current) + if (steps > 0) 1 else -1
        wantedIndex %= subtypes.size
        if (wantedIndex < 0) {
            wantedIndex += subtypes.size
        }
        val newSubtype = subtypes[wantedIndex]

        // do not switch if we would switch to the initial subtype after cycling all other subtypes
        if (initialSubtype == null) initialSubtype = current
        if (initialSubtype == newSubtype) {
            if ((subtypeSwitchCount > 0 && steps > 0) || (subtypeSwitchCount < 0 && steps < 0)) {
                return true
            }
        }
        if (steps > 0) subtypeSwitchCount++ else subtypeSwitchCount--

        keyboardSwitcher.switchToSubtype(newSubtype)
        return true
    }

    private val trackpadMotion = TrackpadMotion()
    private var trackpadFramePosted = false
    /**
     * WebView, Flutter, and React Native often report selection -1 or ignore setSelection
     * (an out-of-range index jumps to the end of the text). Arrow keys are the fallback
     * FlorisBoard and AOSP use when the connection cannot be trusted.
     */
    private var trackpadActive = false
    private var trackpadArrows = false
    // The field around the caret, read once when the drag starts. Every step of the drag is measured
    // in this text, the same way in both directions. Reading the field again during the drag saw a
    // busy app's old caret, so a right drag ran past the end of the text and then jumped back.
    private var trackpadText: String? = null
    private var trackpadBase = 0 // field offset of trackpadText[0]
    // Absolute drag: the caret is always the drag-start index plus the total grapheme steps,
    // clamped to the snapshot. Selection updates from the app never feed back into it.
    private var trackpadOrigin = 0 // index in trackpadText where the drag (or last line move) started
    private var trackpadSteps = 0 // total horizontal grapheme steps since trackpadOrigin
    private var trackpadIndex = 0 // index in trackpadText the caret was last set to
    private var trackpadStepsBefore = 0 // graphemes left of trackpadOrigin
    private var trackpadStepsAfter = 0 // graphemes right of trackpadOrigin
    private val trackpadFrame = Choreographer.FrameCallback {
        trackpadFramePosted = false
        holdTrackpadHighlight()
        val steps = trackpadMotion.consume(System.nanoTime())
        applyTrackpadSteps(steps)
    }

    // Apps blink the caret from 500 ms after its last move. A held finger would see it blink, so the
    // caret is re-set in place CARET_HOLD_MS after its last move or re-set while the finger is down.
    // Checked every CARET_TICK_MS, so the caret is never left alone for 500 ms.
    private var trackpadLastMoveMs = 0L
    private var trackpadArrowsSent = 0
    private val caretHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val holdCaret = object : Runnable {
        override fun run() {
            if (!trackpadActive) return
            val now = android.os.SystemClock.uptimeMillis()
            if (holdCaretWhileDragging && now - trackpadLastMoveMs >= CARET_HOLD_MS) {
                holdCaretSolid()
                trackpadLastMoveMs = now
            }
            caretHandler.postDelayed(this, CARET_TICK_MS)
        }
    }

    private fun holdCaretSolid() {
        val snapshot = trackpadText
        if (snapshot != null) {
            // The neighbour is a whole grapheme away, inside the text read at the start of the drag.
            val iterator = CompatBreakIterator.graphemeInstance
            iterator.text = snapshot
            val neighbor = if (trackpadIndex > 0) iterator.preceding(trackpadIndex)
                else if (trackpadIndex < snapshot.length) iterator.following(trackpadIndex) else -1
            if (neighbor < 0 || neighbor == trackpadIndex) return
            connection.holdCaretSolid(trackpadBase + trackpadIndex, trackpadBase + neighbor)
            traceForTest?.add("hold caret=${trackpadBase + trackpadIndex}")
            return
        }
        val caret = connection.expectedSelectionStart
        if (caret < 0 || caret != connection.expectedSelectionEnd) return
        val neighbor = if (caret > 0) caret - 1 else if (arrowRoom(true, 1) > 0) 1 else return
        connection.holdCaretSolid(caret, neighbor)
        traceForTest?.add("hold caret=$caret")
    }

    /** A keyboard reload mid-drag must not bring the key labels back. */
    private fun holdTrackpadHighlight() {
        if (!trackpadActive) return
        val view = keyboardSwitcher.mainKeyboardView ?: return
        if (!view.isTrackpadHighlightShown) view.setTrackpadHighlight(true)
    }

    private fun beginTrackpad() {
        // finishInput forgets the cached caret, so remember it first and read the field back after.
        // Without this every drag fell back to arrow keys, and each right step looked like the
        // app moving the caret, which reset input and reopened the word under it.
        val selStart = connection.expectedSelectionStart
        val selEnd = connection.expectedSelectionEnd
        // Leave any half-typed word as the user typed it.
        inputLogic.finishInput()
        if (selStart >= 0 && selEnd >= 0) connection.resetCachesUponCursorMoveAndReturnSuccess(selStart, selEnd, false)
        val variation = settings.current.mInputAttributes.mInputType and InputType.TYPE_MASK_VARIATION
        val web = variation == InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        val before = connection.getTextBeforeCursor(1, 0)
        val selectionLost = connection.expectedSelectionStart < 0 || connection.expectedSelectionEnd < 0
        trackpadArrows = web || before == null || selectionLost
        trackpadText = null
        val caret = connection.expectedSelectionStart
        if (!trackpadArrows && caret == connection.expectedSelectionEnd) {
            val textBefore = connection.getTextBeforeCursor(TRACKPAD_WINDOW, 0)?.toString()
            val textAfter = connection.getTextAfterCursor(TRACKPAD_WINDOW, 0)?.toString()
            if (textBefore != null && textAfter != null && caret >= textBefore.length) {
                trackpadText = textBefore + textAfter
                trackpadBase = caret - textBefore.length
                setTrackpadOrigin(textBefore.length)
            }
        }
        inputLogic.setTrackpadOwnsCaret(trackpadText != null)
        traceForTest?.add("begin caret=$caret end=${connection.expectedSelectionEnd} arrows=$trackpadArrows web=$web " +
            "snapshot=${trackpadText?.length} base=$trackpadBase origin=$trackpadOrigin after=$trackpadStepsAfter")
        trackpadActive = true
        inputLogic.setTrackpadDragging(true)
        trackpadMotion.reset()
        trackpadMotion.configure(
            Resources.getSystem().displayMetrics.density,
            settings.current.mTouchpadSensitivity
        )
        // Blank the keys and keep that surface up until the finger lifts.
        keyboardSwitcher.mainKeyboardView?.setTrackpadHighlight(true)
        trackpadLastMoveMs = android.os.SystemClock.uptimeMillis()
        caretHandler.removeCallbacks(holdCaret)
        caretHandler.postDelayed(holdCaret, CARET_TICK_MS)
    }

    private fun endTrackpad() {
        caretHandler.removeCallbacks(holdCaret)
        if (trackpadFramePosted) {
            Choreographer.getInstance().removeFrameCallback(trackpadFrame)
            trackpadFramePosted = false
            applyTrackpadSteps(trackpadMotion.consume(System.nanoTime()))
        }
        keyboardSwitcher.mainKeyboardView?.setTrackpadHighlight(false)
        // Arrow-key moves do not update the cached selection. Setting it from that cache
        // is what jumped the caret to the end of the field.
        if (!trackpadArrows) {
            val end = connection.expectedSelectionStart
            if (end >= 0) connection.setSelection(end, end)
        }
        trackpadArrows = false
        trackpadText = null
        trackpadActive = false
        inputLogic.setTrackpadOwnsCaret(false)
        inputLogic.setTrackpadDragging(false)
        inputLogic.restartSuggestionsOnWordTouchedByCursor(settings.current)
    }

    override fun onTouchpadDelta(dxPx: Float, dyPx: Float, eventNs: Long) {
        if (!trackpadActive) return
        holdTrackpadHighlight()
        trackpadMotion.offer(dxPx, dyPx, eventNs)
        if (!trackpadFramePosted) {
            trackpadFramePosted = true
            Choreographer.getInstance().postFrameCallback(trackpadFrame)
        }
    }

    private fun applyTrackpadSteps(steps: TrackpadSteps) {
        if (steps.graphemes == 0 && steps.lines == 0) return
        val caretBefore = Triple(trackpadIndex, connection.expectedSelectionStart, trackpadArrowsSent)
        moveTrackpadCaret(steps)
        if (Triple(trackpadIndex, connection.expectedSelectionStart, trackpadArrowsSent) != caretBefore)
            trackpadLastMoveMs = android.os.SystemClock.uptimeMillis()
    }

    private fun moveTrackpadCaret(steps: TrackpadSteps) {
        traceForTest?.add("steps g=${steps.graphemes} l=${steps.lines} arrows=$trackpadArrows index=$trackpadIndex " +
            "expected=${connection.expectedSelectionStart}")
        // Vertical movement is a visual line. Wrapped text has no newline, so DPAD_UP/DOWN
        // is the move every editor already clamps at the top and bottom.
        if (steps.lines != 0) {
            if (!moveLinesByText(steps.lines)) {
                // No text that way means no line that way. An arrow there leaves the field: Compose
                // apps (X, Messages) move focus to the next view and the keyboard closes.
                if (arrowRoom(steps.lines > 0, 1) > 0) {
                    val vertical = if (steps.lines < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                    repeat(abs(steps.lines)) { tapKey(vertical) }
                    useTrackpadArrows()
                }
            }
        }
        if (steps.graphemes != 0) moveGraphemes(steps.graphemes)
    }

    /** A newline in the field is a line. Arrow keys stay for wrapped text, which has no newline. */
    private fun moveLinesByText(lines: Int): Boolean {
        if (trackpadArrows) return false
        val start = connection.expectedSelectionStart
        if (start < 0) return false
        val snapshot = trackpadText
        if (snapshot != null) {
            val before = snapshot.substring(0, trackpadIndex)
            val after = snapshot.substring(trackpadIndex)
            if (!before.contains('\n') && !after.contains('\n')) return false
            val doc = TrackpadDocument(before, after)
            doc.move(0, lines)
            val index = doc.charOffset().coerceIn(0, snapshot.length)
            setTrackpadOrigin(index)
            return connection.moveCursorTo(trackpadBase + index)
        }
        val before = connection.getTextBeforeCursor(4000, 0)?.toString() ?: return false
        val after = connection.getTextAfterCursor(4000, 0)?.toString() ?: return false
        if (!before.contains('\n') && !after.contains('\n')) return false
        val doc = TrackpadDocument(before, after)
        doc.move(0, lines)
        return connection.moveCursorTo(doc.charOffset())
    }

    private fun moveGraphemes(delta: Int) {
        if (trackpadArrows || !moveGraphemesBySelection(delta)) {
            useTrackpadArrows()
            val horizontal = if (delta < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            // Never an arrow past the end of the text: the app would move focus out of the field.
            repeat(arrowRoom(delta > 0, abs(delta))) { tapKey(horizontal) }
        }
    }

    /**
     * Move by graphemes using only text the connection just returned, and never past that text.
     * An index outside the buffer is what made a left drag jump to the end of the field.
     * @return false when arrow keys should be used instead.
     */
    private fun moveGraphemesBySelection(delta: Int): Boolean {
        val snapshot = trackpadText
        if (snapshot != null) {
            // Same rule both ways: origin plus total travel, never the app's last reported caret.
            trackpadSteps = (trackpadSteps + delta).coerceIn(-trackpadStepsBefore, trackpadStepsAfter)
            val iterator = CompatBreakIterator.graphemeInstance
            val target = (trackpadOrigin + when {
                trackpadSteps < 0 -> stepsToCharCount(snapshot.substring(0, trackpadOrigin), trackpadSteps, iterator)
                trackpadSteps > 0 -> stepsToCharCount(snapshot.substring(trackpadOrigin), trackpadSteps, iterator)
                else -> 0
            }).coerceIn(0, snapshot.length)
            if (target == trackpadIndex) return true
            trackpadIndex = target
            return connection.moveCursorTo(trackpadBase + target)
        }
        val start = connection.expectedSelectionStart
        val end = connection.expectedSelectionEnd
        if (start < 0 || end < 0) return false
        if (start != end) {
            val collapse = if (delta < 0) minOf(start, end) else maxOf(start, end)
            return connection.moveCursorTo(collapse)
        }
        val iterator = CompatBreakIterator.graphemeInstance
        if (delta < 0) {
            val before = connection.getTextBeforeCursor(abs(delta) * 4 + 8, 0)?.toString() ?: return false
            if (before.isEmpty()) return true
            val move = -stepsToCharCount(before, delta, iterator)
            if (move <= 0) return true
            val clamped = clampedSelection(start, -move, before.length, 0)
            if (clamped == start) return true
            return connection.moveCursorTo(clamped)
        }
        val after = connection.getTextAfterCursor(delta * 4 + 8, 0)?.toString() ?: return false
        if (after.isEmpty()) return true
        val move = stepsToCharCount(after, delta, iterator)
        if (move <= 0) return true
        val clamped = clampedSelection(start, move, 0, after.length)
        if (clamped == start) return true
        return connection.moveCursorTo(clamped)
    }

    private fun setTrackpadOrigin(index: Int) {
        val snapshot = trackpadText ?: return
        val iterator = CompatBreakIterator.graphemeInstance
        trackpadOrigin = index
        trackpadIndex = index
        trackpadSteps = 0
        trackpadStepsBefore = countGraphemes(snapshot.substring(0, index), iterator)
        trackpadStepsAfter = countGraphemes(snapshot.substring(index), iterator)
    }

    private fun countGraphemes(text: String, iterator: CompatBreakIterator): Int {
        if (text.isEmpty()) return 0
        iterator.text = text
        var count = 0
        var pos = iterator.first()
        while (pos < text.length) {
            val next = iterator.following(pos)
            if (next <= pos) break
            count++
            pos = next
        }
        return count
    }

    /** Arrow keys from here on: the app's selection updates are the only caret we know. */
    private fun useTrackpadArrows() {
        trackpadArrows = true
        trackpadText = null
        inputLogic.setTrackpadOwnsCaret(false)
    }

    /**
     * How many of [wanted] arrow presses still land inside the text, read from the editor.
     * An app that returns no text at all gets every press, as before.
     */
    private fun arrowRoom(forward: Boolean, wanted: Int): Int {
        val window = wanted * 4 + 8
        val text = (if (forward) connection.getTextAfterCursor(window, 0)
            else connection.readEditorTextBeforeCursor(window))?.toString() ?: return wanted
        if (text.isEmpty()) return 0
        return minOf(wanted, countGraphemes(text, CompatBreakIterator.graphemeInstance))
    }

    /**
     * Arrow keys typed by the keyboard, marked as soft-keyboard keys that keep touch mode, like
     * every other key the keyboard sends. Without these flags an app treats them as a hardware
     * d-pad: it leaves touch mode and, at the edge of the text, moves focus away and hides us.
     */
    private fun tapKey(keyCode: Int) {
        trackpadArrowsSent++
        val now = android.os.SystemClock.uptimeMillis()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            connection.sendKeyEvent(KeyEvent(now, now, action, keyCode, 0, 0,
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags))
        }
    }

    override fun onTouchpadMove(stepsX: Int, stepsY: Int): Boolean {
        var moved = false
        val clampedX = clampToLine(stepsX)
        if (clampedX != 0) moved = onMoveCursorHorizontally(clampedX)
        if (stepsY != 0) {
            val code = if (stepsY < 0) KeyCode.ARROW_UP else KeyCode.ARROW_DOWN
            repeat(abs(stepsY)) { onCodeInput(code, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false) }
            moved = true
        }
        return moved
    }

    /**
     * While dragging the cursor, stop at the start / end of the current line instead of wrapping to the neighbouring
     * line, so going up or down keeps the cursor in the same column (like iOS). Only real line breaks can be seen here.
     */
    private fun clampToLine(steps: Int): Int {
        if (steps == 0) return 0
        val rtl = RichInputMethodManager.getInstance().currentSubtype.isRtlSubtype
        val goesBack = (steps < 0) != rtl // true if the cursor moves towards the start of the text
        if (goesBack) {
            val before = connection.getTextBeforeCursor(64, 0) ?: return steps
            val nl = before.lastIndexOf('\n')
            if (nl < 0) return steps
            val available = before.length - 1 - nl
            val n = minOf(abs(steps), available)
            return if (steps < 0) -n else n
        } else {
            val after = connection.getTextAfterCursor(64, 0) ?: return steps
            val nl = after.indexOf('\n')
            if (nl < 0) return steps
            val n = minOf(abs(steps), nl)
            return if (steps < 0) -n else n
        }
    }

    private fun onMoveCursorVertically(steps: Int): Boolean {
        if (steps == 0) return false
        val code = if (steps < 0) {
            gestureMoveBackHaptics()
            KeyCode.ARROW_UP
        } else {
            gestureMoveForwardHaptics()
            KeyCode.ARROW_DOWN
        }
        onCodeInput(code, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
        return true
    }

    private fun onMoveCursorHorizontally(rawSteps: Int): Boolean {
        if (rawSteps == 0) return false
        // for RTL languages we want to invert pointer movement
        val rtl = RichInputMethodManager.getInstance().currentSubtype.isRtlSubtype
        val steps = if (rtl) -rawSteps else rawSteps
        val moveSteps: Int
        if (steps < 0) {
            val text = connection.getTextBeforeCursor(-steps * 4, 0) ?: return false
            moveSteps = stepsToCharCount(text, steps, CompatBreakIterator.graphemeInstance)
            if (moveSteps == 0) {
                // some apps don't return any text via input connection, and the cursor can't be moved
                // we fall back to virtually pressing the left/right key one or more times instead
                repeat(-steps) {
                    onCodeInput(if (rtl) KeyCode.ARROW_RIGHT else KeyCode.ARROW_LEFT, Constants.NOT_A_COORDINATE,
                        Constants.NOT_A_COORDINATE, false)
                }
                if (text.isNotEmpty()) {
                    gestureMoveBackHaptics()
                }
                return true
            }
            gestureMoveBackHaptics()
        } else {
            val text = connection.getTextAfterCursor(steps * 4, 0) ?: return false
            moveSteps = stepsToCharCount(text, steps, CompatBreakIterator.graphemeInstance)
            if (moveSteps == 0) {
                // some apps don't return any text via input connection, and the cursor can't be moved
                // we fall back to virtually pressing the left/right key one or more times instead
                repeat(steps) {
                    onCodeInput(if (rtl) KeyCode.ARROW_LEFT else KeyCode.ARROW_RIGHT, Constants.NOT_A_COORDINATE,
                        Constants.NOT_A_COORDINATE, false)
                }
                if (text.isNotEmpty()) {
                    gestureMoveForwardHaptics(true)
                }
                return true
            }
            gestureMoveForwardHaptics(text.isNotEmpty())
        }
        inputLogic.setExpectCursorMove()

        // the shortcut below causes issues due to horrible handling of text fields by Firefox and forks
        // issues:
        //  * setSelection "will cause the editor to call onUpdateSelection", see: https://developer.android.com/reference/android/view/inputmethod/InputConnection#setSelection(int,%20int)
        //     but Firefox is simply not doing this within the same word... WTF?
        //     https://github.com/HeliBorg/HeliBoard/issues/1139#issuecomment-2588169384
        //  * inputType is NOT of variant InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT (variant appears to always be 0)
        //     -> this is "fixed" now using AppWorkarounds.adjustInputType
        val variation = InputType.TYPE_MASK_VARIATION and Settings.getValues().mInputAttributes.mInputType
        if (variation != InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
                && inputLogic.moveCursorByAndReturnIfInsideComposingWord(moveSteps)) {
            // no need to finish input and restart suggestions if we're still in the word
            // this is a noticeable performance improvement when moving through long words
            val newPosition = connection.expectedSelectionStart + moveSteps
            connection.setSelection(newPosition, newPosition)
            return true
        }

        inputLogic.finishInput()
        val newPosition = connection.expectedSelectionStart + moveSteps
        connection.setSelection(newPosition, newPosition)
        inputLogic.restartSuggestionsOnWordTouchedByCursor(settings.current)
        return true
    }

    private fun gestureMoveBackHaptics() {
        if (connection.canDeleteCharacters()) {
            performHapticFeedback(HapticEvent.GESTURE_MOVE)
        }
    }

    // hasTextAfterCursor is used because text before the cursor is cached, going through the InputConnection can be slow
    private fun gestureMoveForwardHaptics(hasTextAfterCursor: Boolean? = null) {
        if (hasTextAfterCursor ?: connection.hasTextAfterCursor()) {
            performHapticFeedback(HapticEvent.GESTURE_MOVE)
        }
    }

    private fun performHapticFeedback(hapticEvent: HapticEvent) {
        audioAndHapticFeedbackManager.performHapticFeedback(keyboardSwitcher.visibleKeyboardView, hapticEvent)
    }

    private fun getHardwareKeyEventDecoder(deviceId: Int): HardwareEventDecoder {
        hardwareEventDecoders.get(deviceId)?.let { return it }

        // TODO: create the decoder according to the specification
        val newDecoder = HardwareKeyboardEventDecoder(deviceId)
        hardwareEventDecoders.put(deviceId, newDecoder)
        return newDecoder
    }

    // -------------------------- meta state handling -----------------------------

    // current state
    // press enables meta
    // release keeps meta enabled, unless there was a onCodeInput for a different key in between
    // onCodeInput ends the meta if it was enabled
    // long press on meta key also ends meta so popups are handled properly
    // sliding from a meta key to some other words too, though this was not intended (and there are no sliding key input graphics)

    // todo: move meta state tracking to KeyboardState? seems more suitable, also for handling sliding input
    //  but the issue is that meta state is used in Event to determine whether it's a functional Event (does not add a character)
    //  (and also it's in the hardware keyEvents which are handled by onKeyUp/Down, but that should be manageable)

    /** actual Android metaState like in KeyEvent */
    private var metaState = 0

    /** keeps track of the state of meta keys by (HeliBoard) KeyCodes */
    private val metaPressStates = SparseArray<MetaPressState>(4)

    // todo: lock and non-lock versions interact badly: when any of them is released, the meta state is removed
    //  this is not wanted, especially because the state of the other key is not affected (still looks pressed)
    private fun metaOnPressKey(primaryCode: Int) {
        val metaCode = primaryCode.toMetaState() ?: return
        if (primaryCode.isMetaLock()) {
            // if unset -> lock, otherwise set to UNSET_ON_RELEASE so it's unset on release
            if (metaPressStates[primaryCode] != MetaPressState.LOCKED) {
                metaPressStates[primaryCode] = MetaPressState.LOCKED
                keyboardSwitcher.mainKeyboardView?.updateLockState(primaryCode, true)
                metaState = metaState or metaCode
            } else {
                metaPressStates[primaryCode] = MetaPressState.UNSET_ON_RELEASE
            }
            return
        }
        if (metaPressStates[primaryCode] == MetaPressState.RELEASED_BUT_ACTIVE) {
            // meta key is pressed again without other input -> should be disabled on release
            metaPressStates[primaryCode] = MetaPressState.UNSET_ON_RELEASE
        } else {
            // otherwise just press it normally
            metaPressStates[primaryCode] = MetaPressState.PRESSED
        }
        metaState = metaState or metaCode
        // pressed graphics are set anyway, no need to lock it
    }

    // looks like this is not called if there are no popups
    private fun metaOnLongPressKey(primaryCode: Int) {
        if (metaPressStates[primaryCode] != MetaPressState.PRESSED) return
        // we long-pressed a meta key that has popups -> disable so the meta state is not used for the popup
        metaPressStates[primaryCode] = MetaPressState.UNSET
        keyboardSwitcher.mainKeyboardView?.updateLockState(primaryCode, false)
        val metaCode = primaryCode.toMetaState() ?: return
        metaState = metaState and metaCode.inv()
    }

    private fun metaOnReleaseKey(primaryCode: Int) {
        val metaCode = primaryCode.toMetaState() ?: return
        val metaPressState = metaPressStates[primaryCode]
        if (metaPressState == MetaPressState.UNSET_ON_RELEASE) {
            metaPressStates[primaryCode] = MetaPressState.UNSET
            metaState = metaState and metaCode.inv()
            keyboardSwitcher.mainKeyboardView?.updateLockState(primaryCode, false)
        } else if (metaPressState == MetaPressState.PRESSED) {
            metaPressStates[primaryCode] = MetaPressState.RELEASED_BUT_ACTIVE
            keyboardSwitcher.mainKeyboardView?.updateLockState(primaryCode, true)
        }
    }

    private fun metaAfterCodeInput(primaryCode: Int) {
        val metaCode = primaryCode.toMetaState()
        if (metaCode != null) {
            // meta key might be a popup key, we just toggle between set and unset
            val metaPressState = metaPressStates[primaryCode] ?: MetaPressState.UNSET
            if (metaPressState == MetaPressState.UNSET) {
                metaPressStates[primaryCode] = MetaPressState.SET
                metaState = metaState or metaCode
                keyboardSwitcher.mainKeyboardView?.updateLockState(primaryCode, true)
            } else if (metaPressState == MetaPressState.SET) {
                metaPressStates[primaryCode] = MetaPressState.UNSET
                metaState = metaState and metaCode.inv()
                keyboardSwitcher.mainKeyboardView?.updateLockState(primaryCode, false)
            }
        } else if (metaState != 0) {
            // non-meta key -> unset all set / released_but_active, and mark pressed as UNSET_ON_RELEASE
            metaPressStates.forEach { key, value ->
                if (value == MetaPressState.RELEASED_BUT_ACTIVE || value == MetaPressState.SET) {
                    metaPressStates[key] = MetaPressState.UNSET
                    keyboardSwitcher.mainKeyboardView?.updateLockState(key, false)
                    val metaCode = key.toMetaState() ?: return@forEach
                    metaState = metaState and metaCode.inv()
                } else if (value == MetaPressState.PRESSED) {
                    metaPressStates[key] = MetaPressState.UNSET_ON_RELEASE
                }
            }
        }
    }

    companion object {
        /** Characters read on each side of the caret when a trackpad drag starts. */
        private const val TRACKPAD_WINDOW = 4000
        private const val CARET_HOLD_MS = 300L
        private const val CARET_TICK_MS = 100L
        /** Device tests read what the trackpad did on each frame. Null outside tests. */
        @JvmField var traceForTest: MutableList<String>? = null
        /** Tests turn this off to measure the app's own blink. */
        @JvmField var holdCaretWhileDragging = true
        private enum class MetaPressState {
            UNSET, // default state, not active
            SET, // enabled without onPressKey (e.g. in popup)
            PRESSED, // key is pressed
            UNSET_ON_RELEASE, // key is pressed, but state will be unset on release
            RELEASED_BUT_ACTIVE, // key was released without UNSET_ON_RELEASE state, meta state is still set
            LOCKED, // key is locked and will be released only by pressing the same key again
        }

        private fun Int.toMetaState() = when (this) {
            KeyCode.CTRL, KeyCode.CTRL_LOCK -> KeyEvent.META_CTRL_ON
            KeyCode.CTRL_LEFT               -> KeyEvent.META_CTRL_LEFT_ON
            KeyCode.CTRL_RIGHT              -> KeyEvent.META_CTRL_RIGHT_ON
            KeyCode.ALT, KeyCode.ALT_LOCK   -> KeyEvent.META_ALT_ON
            KeyCode.ALT_LEFT                -> KeyEvent.META_ALT_LEFT_ON
            KeyCode.ALT_RIGHT               -> KeyEvent.META_ALT_RIGHT_ON
            KeyCode.FN, KeyCode.FN_LOCK     -> KeyEvent.META_FUNCTION_ON
            KeyCode.META, KeyCode.META_LOCK -> KeyEvent.META_META_ON
            KeyCode.META_LEFT               -> KeyEvent.META_META_LEFT_ON
            KeyCode.META_RIGHT              -> KeyEvent.META_META_RIGHT_ON
            else -> null
        }

        private fun Int.isMetaLock() = this == KeyCode.CTRL_LOCK || this == KeyCode.ALT_LOCK || this == KeyCode.FN_LOCK || this == KeyCode.META_LOCK
    }
}
