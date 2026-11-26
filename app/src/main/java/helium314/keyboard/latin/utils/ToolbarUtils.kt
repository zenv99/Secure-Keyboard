// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.Context
import android.content.SharedPreferences
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.view.forEach
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ToolbarKey.*
import java.util.EnumMap
import java.util.Locale

/** Start edge of the suggestion strip, then the next key. Not stored in preferences. */
enum class StripStartKey { PLUS, EMOJI }

/**
 * Plus is the expand key already in the strip layout. Emoji is inserted immediately
 * after it, so a right-to-left layout keeps plus on the start edge and emoji beside it.
 * A custom pinned-key list is a different preference and is not rewritten for this order.
 */
fun suggestionStripStartOrder(): List<StripStartKey> = listOf(StripStartKey.PLUS, StripStartKey.EMOJI)

/** Same inset as a letter key: half the horizontal gap, so plus lines up with q and the mic with p. */
fun letterRowEdgeInsetPx(widthPx: Int, horizontalGapFraction: Float): Int =
    (widthPx * horizontalGapFraction / 2f).toInt()

/**
 * Margin between the plus and emoji buttons. The plus circle and the emoji glyph
 * do not fill those buttons (about 9.9dp of leftover at the drawn edges), so the
 * margin is negative and the icons land about 7pt apart without overlapping.
 */
fun stripIconGapPx(density: Float): Int {
    val sevenPt = 7f / 0.955f * density
    val buttonChrome = 9.9f * density
    return kotlin.math.round(sevenPt - buttonChrome).toInt()
}

/** Emoji beside the plus: fixed size, no share of the spare strip width. */
fun packedStripKeyLayout(sizePx: Int) = LinearLayout.LayoutParams(sizePx, LinearLayout.LayoutParams.MATCH_PARENT).apply {
    weight = 0f
    marginStart = 0
    marginEnd = 0
}

fun createToolbarKey(context: Context, key: ToolbarKey): ImageButton {
    val button = ImageButton(context, null, R.attr.suggestionWordStyle)
    button.scaleType = ImageView.ScaleType.CENTER
    button.tag = key
    button.contentDescription = key.name.lowercase().getStringResourceOrName("", context)
    setToolbarButtonActivatedState(button)
    button.setImageDrawable(KeyboardIconsSet.instance.getNewDrawable(key.name, context))
    return button
}

fun setToolbarButtonsActivatedStateOnPrefChange(buttonsGroup: ViewGroup, key: String?) {
    // settings need to be updated when buttons change
    if (key != Settings.PREF_AUTO_CORRECTION
        && key != Settings.PREF_ALWAYS_INCOGNITO_MODE
        && key != GestureDataGatheringSettings.PREF_BACKGROUND_GATHERING_ENABLED
        && key != GestureDataGatheringSettings.PREF_BACKGROUND_DISABLED_BEFORE_TIME_MILLIS
        && key?.startsWith(Settings.PREF_ONE_HANDED_MODE_PREFIX) == false)
        return

    // A coroutine here outlives the test and deadlocks Robolectric's looper on the next class.
    buttonsGroup.postDelayed({
        buttonsGroup.forEach { if (it is ImageButton) setToolbarButtonActivatedState(it) }
    }, 10)
}

private fun setToolbarButtonActivatedState(button: ImageButton) {
    button.isActivated = when (button.tag) {
        INCOGNITO -> button.context.prefs().getBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, Defaults.PREF_ALWAYS_INCOGNITO_MODE)
        ONE_HANDED -> Settings.getValues().mOneHandedModeEnabled
        SPLIT -> Settings.getValues().mIsSplitKeyboardEnabled
        AUTOCORRECT -> Settings.getValues().mAutoCorrectionEnabledPerUserSettings
        BACKGROUND_GATHERING -> useBackgroundGathering
        else -> true
    }
}

fun getCodeForToolbarKey(key: ToolbarKey) = Settings.getInstance().getCustomToolbarKeyCode(key) ?: when (key) {
    VOICE -> KeyCode.VOICE_INPUT
    CLIPBOARD -> KeyCode.CLIPBOARD
    NUMPAD -> KeyCode.NUMPAD
    DPAD -> KeyCode.DPAD
    UNDO -> KeyCode.UNDO
    REDO -> KeyCode.REDO
    SETTINGS -> KeyCode.SETTINGS
    SELECT_ALL -> KeyCode.CLIPBOARD_SELECT_ALL
    SELECT_WORD -> KeyCode.CLIPBOARD_SELECT_WORD
    COPY -> KeyCode.CLIPBOARD_COPY
    CUT -> KeyCode.CLIPBOARD_CUT
    PASTE -> KeyCode.CLIPBOARD_PASTE
    ONE_HANDED -> KeyCode.TOGGLE_ONE_HANDED_MODE
    INCOGNITO -> KeyCode.TOGGLE_INCOGNITO_MODE
    AUTOCORRECT -> KeyCode.TOGGLE_AUTOCORRECT
    CLEAR_CLIPBOARD -> KeyCode.CLIPBOARD_CLEAR_HISTORY
    CLOSE_HISTORY -> KeyCode.CLIPBOARD
    EMOJI -> KeyCode.EMOJI
    TEXT_REPLACEMENT -> KeyCode.TEXT_REPLACEMENT
    LANGUAGE -> KeyCode.LANGUAGE_SWITCH
    PHOTO -> KeyCode.ATTACH_PHOTO
    CAMERA -> KeyCode.ATTACH_CAMERA
    DOCUMENT -> KeyCode.ATTACH_DOCUMENT
    CONTACT -> KeyCode.ATTACH_CONTACT
    LOCATION -> KeyCode.ATTACH_LOCATION
    AUTOFILL -> KeyCode.AUTOFILL
    LEFT -> KeyCode.ARROW_LEFT
    RIGHT -> KeyCode.ARROW_RIGHT
    UP -> KeyCode.ARROW_UP
    DOWN -> KeyCode.ARROW_DOWN
    WORD_LEFT -> KeyCode.WORD_LEFT
    WORD_RIGHT -> KeyCode.WORD_RIGHT
    PAGE_UP -> KeyCode.PAGE_UP
    PAGE_DOWN -> KeyCode.PAGE_DOWN
    FULL_LEFT -> KeyCode.MOVE_START_OF_LINE
    FULL_RIGHT -> KeyCode.MOVE_END_OF_LINE
    PAGE_START -> KeyCode.MOVE_START_OF_PAGE
    PAGE_END -> KeyCode.MOVE_END_OF_PAGE
    SPLIT -> KeyCode.SPLIT_LAYOUT
    FLOATING -> KeyCode.TOGGLE_FLOATING_WINDOW
    BACKGROUND_GATHERING -> KeyCode.BACKGROUND_GATHERING
}

fun getCodeForToolbarKeyLongClick(key: ToolbarKey) = Settings.getInstance().getCustomToolbarLongpressCode(key) ?: when (key) {
    CLIPBOARD -> KeyCode.CLIPBOARD_PASTE
    UNDO -> KeyCode.REDO
    REDO -> KeyCode.UNDO
    SELECT_ALL -> KeyCode.CLIPBOARD_SELECT_WORD
    SELECT_WORD -> KeyCode.CLIPBOARD_SELECT_ALL
    COPY -> KeyCode.CLIPBOARD_CUT
    PASTE -> KeyCode.CLIPBOARD
    LEFT -> KeyCode.KEY_REPEAT
    RIGHT -> KeyCode.KEY_REPEAT
    UP -> KeyCode.KEY_REPEAT
    DOWN -> KeyCode.KEY_REPEAT
    WORD_LEFT -> KeyCode.KEY_REPEAT
    WORD_RIGHT -> KeyCode.KEY_REPEAT
    PAGE_UP -> KeyCode.MOVE_START_OF_PAGE
    PAGE_DOWN -> KeyCode.MOVE_END_OF_PAGE
    BACKGROUND_GATHERING -> KeyCode.BACKGROUND_GATHERING_TEMP_OFF
    else -> KeyCode.UNSPECIFIED
}

// names need to be aligned with resources strings (using lowercase of key.name)
enum class ToolbarKey {
    VOICE, CLIPBOARD, NUMPAD, DPAD, UNDO, REDO, SETTINGS, SELECT_ALL, SELECT_WORD, COPY, CUT, PASTE, ONE_HANDED, FLOATING, SPLIT,
    INCOGNITO, AUTOCORRECT, CLEAR_CLIPBOARD, CLOSE_HISTORY, EMOJI, LEFT, RIGHT, UP, DOWN, WORD_LEFT, WORD_RIGHT,
    PAGE_UP, PAGE_DOWN, FULL_LEFT, FULL_RIGHT, PAGE_START, PAGE_END, BACKGROUND_GATHERING, TEXT_REPLACEMENT, LANGUAGE,
    PHOTO, CAMERA, LOCATION, DOCUMENT, CONTACT, AUTOFILL
}

enum class ToolbarMode {
    EXPANDABLE, TOOLBAR_KEYS, SUGGESTION_STRIP, HIDDEN,
}

val toolbarKeyStrings = entries.associateWithTo(EnumMap(ToolbarKey::class.java)) { it.toString().lowercase(Locale.US) }

/** What the (+) button opens. Short, and in the order used on an iOS keyboard. */
val standardPlusMenu = listOf(
    PHOTO, CAMERA, CONTACT, DOCUMENT, AUTOFILL, EMOJI, CLIPBOARD, TEXT_REPLACEMENT, SETTINGS,
)

/** The plus row before Autofill was added. An unmodified copy of this gains Autofill. */
fun plusMenuBeforeAutofill() = listOf(
    PHOTO, CAMERA, LOCATION, CONTACT, DOCUMENT, EMOJI, CLIPBOARD, TEXT_REPLACEMENT, SETTINGS,
)

/** The old (+) row: cursor arrows and select-word, which is not the iOS set. */
fun legacyPlusMenu() = listOf(SETTINGS, CLIPBOARD, EMOJI, UNDO, REDO, SELECT_WORD, COPY, PASTE, LEFT, RIGHT)

fun isLegacyPlusMenu(keys: List<ToolbarKey>) = keys == legacyPlusMenu()

val defaultToolbarPref by lazy {
    val enabled = standardPlusMenu.toSet()
    val others = entries.filterNot { it in enabled || it == CLOSE_HISTORY || it == BACKGROUND_GATHERING || it == LOCATION }
    standardPlusMenu.joinToString(Separators.ENTRY) { it.name + Separators.KV + true } + Separators.ENTRY +
            others.joinToString(Separators.ENTRY) { it.name + Separators.KV + false }
}

fun enabledToolbarKeys(serialized: String): List<ToolbarKey> =
    serialized.split(Separators.ENTRY).mapNotNull {
        val split = it.split(Separators.KV)
        if (split.last() == "true" && split.first() != ToolbarKey.BACKGROUND_GATHERING.name) {
            try {
                ToolbarKey.valueOf(split.first())
            } catch (_: IllegalArgumentException) {
                null
            }
        } else null
    }

val defaultPinnedToolbarPref = entries.filterNot { it == CLOSE_HISTORY || it == BACKGROUND_GATHERING || it == LOCATION }.joinToString(Separators.ENTRY) {
    it.name + Separators.KV + (it == VOICE)
}

val defaultClipboardToolbarPref by lazy {
    val default = listOf(CLEAR_CLIPBOARD, UP, DOWN, LEFT, RIGHT, UNDO, CUT, COPY, PASTE, SELECT_WORD, CLOSE_HISTORY)
    val others = entries.filterNot { it in default || it == BACKGROUND_GATHERING || it == LOCATION }
    default.joinToString(Separators.ENTRY) { it.name + Separators.KV + true } + Separators.ENTRY +
            others.joinToString(Separators.ENTRY) { it.name + Separators.KV + false }
}

/** add missing keys, typically because a new key has been added */
fun previousPlusMenu() = listOf(
    EMOJI, CLIPBOARD, TEXT_REPLACEMENT, SETTINGS, LANGUAGE, ONE_HANDED, UNDO, REDO, SELECT_ALL, COPY, PASTE,
)

/** The attach row before Location was inserted between Camera and Document. */
fun plusMenuBeforeLocation() = listOf(
    PHOTO, CAMERA, DOCUMENT, CONTACT, EMOJI, CLIPBOARD, TEXT_REPLACEMENT, SETTINGS,
)

/** HeliBoard's original enabled row. Credit: HeliBoard ToolbarUtils defaultToolbarPref. */
fun heliBoardDefaultPlusMenu() = listOf(
    SETTINGS, VOICE, CLIPBOARD, UNDO, REDO, SELECT_WORD, COPY, PASTE, LEFT, RIGHT,
)

/** Location is not a keyboard feature. Turn the key off wherever a saved menu still has it. */
fun stripLocationFromToolbar(prefs: SharedPreferences) {
    for (pref in listOf(
        Settings.PREF_TOOLBAR_KEYS,
        Settings.PREF_PINNED_TOOLBAR_KEYS,
        Settings.PREF_CLIPBOARD_TOOLBAR_KEYS,
    )) {
        val value = prefs.getString(pref, null) ?: continue
        val off = ToolbarKey.LOCATION.name + Separators.KV + false
        val stripped = value.split(Separators.ENTRY).joinToString(Separators.ENTRY) {
            if (it.substringBefore(Separators.KV) == ToolbarKey.LOCATION.name) off else it
        }
        if (stripped != value) prefs.edit { putString(pref, stripped) }
    }
}

/** An unmodified current plus row gains Autofill. A custom or reordered row is left alone. */
fun ensureAutofillOnUnmodifiedPlusMenu(prefs: SharedPreferences) {
    if (!prefs.contains(Settings.PREF_TOOLBAR_KEYS)) return
    if (getEnabledToolbarKeys(prefs) != plusMenuBeforeAutofill()) return
    prefs.edit { putString(Settings.PREF_TOOLBAR_KEYS, defaultToolbarPref) }
}

/**
 * One-time menu replacement. Only an unmodified built-in default is replaced.
 * A customized or reordered menu is not one of these lists, so it is left alone.
 */
fun migrateKnownPlusMenu(prefs: SharedPreferences) {
    if (!prefs.contains(Settings.PREF_TOOLBAR_KEYS)) return
    val enabled = getEnabledToolbarKeys(prefs)
    val knownOld = enabled == legacyPlusMenu()
        || enabled == previousPlusMenu()
        || enabled == plusMenuBeforeLocation()
        || enabled == heliBoardDefaultPlusMenu()
    if (knownOld)
        prefs.edit { putString(Settings.PREF_TOOLBAR_KEYS, defaultToolbarPref) }
}

/** Add keys that did not exist yet, as disabled, and drop keys that were removed. Never replaces a saved menu. */
fun upgradeToolbarPrefs(prefs: SharedPreferences) {
    upgradeToolbarPref(prefs, Settings.PREF_TOOLBAR_KEYS, defaultToolbarPref)
    upgradeToolbarPref(prefs, Settings.PREF_PINNED_TOOLBAR_KEYS, defaultPinnedToolbarPref)
    upgradeToolbarPref(prefs, Settings.PREF_CLIPBOARD_TOOLBAR_KEYS, defaultClipboardToolbarPref)
}

private fun upgradeToolbarPref(prefs: SharedPreferences, pref: String, default: String) {
    if (!prefs.contains(pref)) return
    val list = prefs.getString(pref, default)!!.split(Separators.ENTRY).toMutableList()
    val splitDefault = defaultToolbarPref.split(Separators.ENTRY)
    splitDefault.forEach { entry ->
        val keyWithSeparator = entry.substringBefore(Separators.KV) + Separators.KV
        if (list.none { it.startsWith(keyWithSeparator) })
            list.add("${keyWithSeparator}false")
    }
    // likely not needed, but better prepare for possibility of key removal
    list.removeAll {
        try {
            ToolbarKey.valueOf(it.substringBefore(Separators.KV))
            false
        } catch (_: IllegalArgumentException) {
            true
        }
    }
    prefs.edit { putString(pref, list.joinToString(Separators.ENTRY)) }
}

fun getEnabledToolbarKeys(prefs: SharedPreferences) = getEnabledToolbarKeys(prefs, Settings.PREF_TOOLBAR_KEYS, defaultToolbarPref)

fun getPinnedToolbarKeys(prefs: SharedPreferences) = getEnabledToolbarKeys(prefs, Settings.PREF_PINNED_TOOLBAR_KEYS, defaultPinnedToolbarPref)

fun getEnabledClipboardToolbarKeys(prefs: SharedPreferences) = getEnabledToolbarKeys(prefs, Settings.PREF_CLIPBOARD_TOOLBAR_KEYS, defaultClipboardToolbarPref)

fun addPinnedKey(prefs: SharedPreferences, key: ToolbarKey) {
    // remove the existing version of this key and add the enabled one after the last currently enabled key
    val string = prefs.getString(Settings.PREF_PINNED_TOOLBAR_KEYS, defaultPinnedToolbarPref)!!
    val keys = string.split(Separators.ENTRY).toMutableList()
    keys.removeAll { it.startsWith(key.name + Separators.KV) }
    val lastEnabledIndex = keys.indexOfLast { it.endsWith("true") }
    keys.add(lastEnabledIndex + 1, key.name + Separators.KV + "true")
    prefs.edit { putString(Settings.PREF_PINNED_TOOLBAR_KEYS, keys.joinToString(Separators.ENTRY)) }
}

fun removePinnedKey(prefs: SharedPreferences, key: ToolbarKey) {
    // just set it to disabled
    val string = prefs.getString(Settings.PREF_PINNED_TOOLBAR_KEYS, defaultPinnedToolbarPref)!!
    val result = string.split(Separators.ENTRY).joinToString(Separators.ENTRY) {
        if (it.startsWith(key.name + Separators.KV))
            key.name + Separators.KV + "false"
        else it
    }
    prefs.edit { putString(Settings.PREF_PINNED_TOOLBAR_KEYS, result) }
}

private fun getEnabledToolbarKeys(prefs: SharedPreferences, pref: String, default: String): List<ToolbarKey> =
    enabledToolbarKeys(prefs.getString(pref, default)!!)

fun writeCustomKeyCodes(prefs: SharedPreferences, codes: EnumMap<ToolbarKey, Pair<Int?, Int?>>) {
    val string = codes.mapNotNull { entry -> entry.value?.let { "${entry.key.name},${it.first},${it.second}" } }.joinToString(";")
    prefs.edit { putString(Settings.PREF_TOOLBAR_CUSTOM_KEY_CODES, string) }
}

fun readCustomKeyCodes(prefs: SharedPreferences): EnumMap<ToolbarKey, Pair<Int?, Int?>> {
    val map = EnumMap<ToolbarKey, Pair<Int?, Int?>>(ToolbarKey::class.java)
    prefs.getString(Settings.PREF_TOOLBAR_CUSTOM_KEY_CODES, Defaults.PREF_TOOLBAR_CUSTOM_KEY_CODES)!!
        .split(";").forEach {
            runCatching {
                val s = it.split(",")
                map[ToolbarKey.valueOf(s[0])] = s[1].toIntOrNull() to s[2].toIntOrNull()
            }
        }
    return map
}

fun getCustomKeyCode(key: ToolbarKey, prefs: SharedPreferences): Int? {
    if (customToolbarKeyCodes == null)
        customToolbarKeyCodes = readCustomKeyCodes(prefs)
    return customToolbarKeyCodes!![key]?.first
}

fun getCustomLongpressKeyCode(key: ToolbarKey, prefs: SharedPreferences): Int? {
    if (customToolbarKeyCodes == null)
        customToolbarKeyCodes = readCustomKeyCodes(prefs)
    return customToolbarKeyCodes!![key]?.second
}

fun clearCustomToolbarKeyCodes() {
    customToolbarKeyCodes = null
}

fun onClickToolbarKey(view: View, onCodeInput: (Int) -> Unit) {
    AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
    val code = getCodeForToolbarKey(view.tag as ToolbarKey)
    if (code != KeyCode.UNSPECIFIED) {
        onCodeInput(code)
    }
}

fun onLongClickToolbarKey(view: View, onCodeInput: (Int, Boolean) -> Unit) {
    AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_LONG_PRESS)
    val longClickCode = getCodeForToolbarKeyLongClick(view.tag as ToolbarKey)
    if (longClickCode == KeyCode.KEY_REPEAT) {
        onClickToolbarKey(view) { onCodeInput(it, false) }
        repeatToolbarKey(view) { onClickToolbarKey(view) { onCodeInput(it, true) } }
    } else if (longClickCode != KeyCode.UNSPECIFIED) {
        onCodeInput(longClickCode, false)
    }
}

private fun repeatToolbarKey(view: View, onClick: (view: View) -> Unit) {
    view.handler.postDelayed({
        if (view.isPressed) {
            onClick(view)
            repeatToolbarKey(view, onClick)
        }
    }, view.resources.getInteger(R.integer.config_key_repeat_interval).toLong())
}

private var customToolbarKeyCodes: EnumMap<ToolbarKey, Pair<Int?, Int?>>? = null
