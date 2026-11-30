/*
 * Copyright (C) 2008 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.latin;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.Message;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.CompletionInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InlineSuggestion;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.view.inputmethod.InlineSuggestionsResponse;
import android.view.inputmethod.InputMethodSubtype;

import helium314.keyboard.accessibility.AccessibilityUtils;
import helium314.keyboard.compat.ConfigurationCompatKt;
import helium314.keyboard.compat.EditorInfoCompatUtils;
import helium314.keyboard.compat.ImeCompat;
import helium314.keyboard.event.HapticEvent;
import helium314.keyboard.keyboard.KeyboardActionListener;
import helium314.keyboard.keyboard.KeyboardActionListenerImpl;
import helium314.keyboard.keyboard.emoji.EmojiPalettesView;
import helium314.keyboard.keyboard.emoji.EmojiSearchActivity;
import helium314.keyboard.keyboard.emoji.EmojiSearchActivityKt;
import helium314.keyboard.keyboard.internal.KeyboardIconsSet;
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode;
import helium314.keyboard.event.Event;
import helium314.keyboard.event.InputTransaction;
import helium314.keyboard.keyboard.KeyboardId;
import helium314.keyboard.keyboard.KeyboardLayoutSet;
import helium314.keyboard.keyboard.KeyboardSwitcher;
import helium314.keyboard.keyboard.MainKeyboardView;
import helium314.keyboard.latin.common.ColorType;
import helium314.keyboard.latin.common.Constants;
import helium314.keyboard.latin.common.InputPointers;
import helium314.keyboard.latin.define.DebugFlags;
import helium314.keyboard.latin.dictionary.history.UserHistoryDictUtils;
import helium314.keyboard.latin.inputlogic.InputLogic;
import helium314.keyboard.latin.settings.Settings;
import helium314.keyboard.latin.settings.SettingsSubtype;
import helium314.keyboard.latin.settings.SettingsValues;
import helium314.keyboard.latin.suggestions.PunctuationSuggestions;
import helium314.keyboard.latin.suggestions.SuggestedWords;
import helium314.keyboard.latin.suggestions.SuggestedWordInfo;
import helium314.keyboard.latin.suggestions.SuggestionStripView;
import helium314.keyboard.latin.suggestions.SuggestionStripViewAccessor;
import helium314.keyboard.latin.touchinputconsumer.GestureConsumer;
import helium314.keyboard.latin.utils.ColorUtilKt;
import helium314.keyboard.latin.utils.GestureDataGatheringKt;
import helium314.keyboard.latin.utils.InlineAutofillKt;
import helium314.keyboard.latin.utils.InlineAutofillUtils;
import helium314.keyboard.latin.utils.InputMethodPickerKt;
import helium314.keyboard.latin.utils.JniUtils;
import helium314.keyboard.latin.utils.KtxKt;
import helium314.keyboard.latin.utils.LeakGuardHandlerWrapper;
import helium314.keyboard.latin.utils.Log;
import helium314.keyboard.latin.utils.BackgroundGatheringCache;
import helium314.keyboard.latin.utils.RecapitalizeMode;
import helium314.keyboard.latin.utils.StatsUtils;
import helium314.keyboard.latin.utils.StatsUtilsManager;
import helium314.keyboard.latin.utils.SubtypeLocaleUtils;
import helium314.keyboard.latin.utils.SubtypeSettings;
import helium314.keyboard.latin.utils.SystemLanguageButton;
import helium314.keyboard.latin.utils.SubtypeState;
import helium314.keyboard.latin.utils.ToolbarMode;
import helium314.keyboard.settings.SettingsActivity2;
import kotlin.Unit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

/**
 * Input method implementation for Qwerty'ish keyboard.
 */
public class LatinIME extends InputMethodService implements
        SuggestionStripView.Listener, SuggestionStripViewAccessor,
        DictionaryFacilitator.DictionaryInitializationListener {
    static final String TAG = LatinIME.class.getSimpleName();
    /** The signed autocorrect probe is on the main thread. Don't let old suggestion work pile up. */
    public static volatile boolean sFastProbe;
    /** Bumped when a new exact-word probe starts, so the previous chunk stops posting. */
    private int mNoiseGeneration;
    /** Gate 2 is measuring. Do not learn from the corpus, and do not flood the log. */
    public static volatile boolean sGate2;
    private static final boolean TRACE = false;

    private static final int PERIOD_FOR_AUDIO_AND_HAPTIC_FEEDBACK_IN_KEY_REPEAT = 2;
    private static final int PENDING_IMS_CALLBACK_DURATION_MILLIS = 800;
    static final long DELAY_WAIT_FOR_DICTIONARY_LOAD_MILLIS = TimeUnit.SECONDS.toMillis(2);
    static final long DELAY_DEALLOCATE_MEMORY_MILLIS = TimeUnit.SECONDS.toMillis(10);

    final Settings mSettings;
    public final KeyboardActionListener mKeyboardActionListener;
    public final helium314.keyboard.voice.PushToTalkController mPushToTalk;
    private int mOriginalNavBarColor = 0;
    private int mOriginalNavBarFlags = 0;

    // UIHandler is needed when creating InputLogic
    public final UIHandler mHandler = new UIHandler(this);
    private DictionaryFacilitator mDictionaryFacilitator = // non-final for active gesture data gathering, revert when data gathering phase is done (end of 2026 latest)
            DictionaryFacilitatorProvider.getDictionaryFacilitator(false);
    private final DictionaryFacilitator mOriginalDictionaryFacilitator = mDictionaryFacilitator;
    final InputLogic mInputLogic = new InputLogic(this, this, mDictionaryFacilitator);

    // TODO: Move these {@link View}s to {@link KeyboardSwitcher}.
    private SuggestionStripView mSuggestionStripView;

    private RichInputMethodManager mRichImm;
    final KeyboardSwitcher mKeyboardSwitcher;
    private final SubtypeState mSubtypeState = new SubtypeState((InputMethodSubtype subtype) -> { switchToSubtype(subtype); return Unit.INSTANCE; });
    private final StatsUtilsManager mStatsUtilsManager;
    // Working variable for {@link #startShowingInputView()} and
    // {@link #onEvaluateInputViewShown()}.
    private boolean mIsExecutingStartShowingInputView;

    // Used for re-initialize keyboard layout after onConfigurationChange.
    private Context mDisplayContext;

    private final StuffReceiver mReceiver = new StuffReceiver(this);
    private AlertDialog mOptionsDialog;

    private final boolean mIsHardwareAcceleratedDrawingEnabled;

    private GestureConsumer mGestureConsumer = GestureConsumer.NULL_GESTURE_CONSUMER;

    private final ClipboardHistoryManager mClipboardHistoryManager = new ClipboardHistoryManager(this);

    public static final class UIHandler extends LeakGuardHandlerWrapper<LatinIME> {
        private static final int MSG_UPDATE_SHIFT_STATE = 0;
        private static final int MSG_PENDING_IMS_CALLBACK = 1;
        private static final int MSG_UPDATE_SUGGESTION_STRIP = 2;
        private static final int MSG_SHOW_GESTURE_PREVIEW_AND_SET_SUGGESTIONS = 3;
        private static final int MSG_RESUME_SUGGESTIONS = 4;
        private static final int MSG_REOPEN_DICTIONARIES = 5;
        private static final int MSG_UPDATE_TAIL_BATCH_INPUT_COMPLETED = 6;
        private static final int MSG_RESET_CACHES = 7;
        private static final int MSG_WAIT_FOR_DICTIONARY_LOAD = 8;
        private static final int MSG_DEALLOCATE_MEMORY = 9;
        private static final int MSG_SWITCH_LANGUAGE_AUTOMATICALLY = 10;
        // Update this when adding new messages
        private static final int MSG_LAST = MSG_SWITCH_LANGUAGE_AUTOMATICALLY;

        private static final int ARG1_NOT_GESTURE_INPUT = 0;
        private static final int ARG1_DISMISS_GESTURE_FLOATING_PREVIEW_TEXT = 1;
        private static final int ARG1_SHOW_GESTURE_FLOATING_PREVIEW_TEXT = 2;
        private static final int ARG2_UNUSED = 0;
        private static final int ARG1_TRUE = 1;

        private int mDelayInMillisecondsToUpdateSuggestions;
        private int mDelayInMillisecondsToUpdateShiftState;

        public UIHandler(@NonNull final LatinIME ownerInstance) {
            super(ownerInstance);
        }

        public void onCreate() {
            final LatinIME latinIme = getOwnerInstance();
            if (latinIme == null) {
                return;
            }
            final Resources res = latinIme.getResources();
            mDelayInMillisecondsToUpdateSuggestions = res.getInteger(
                    R.integer.config_delay_in_milliseconds_to_update_suggestions);
            mDelayInMillisecondsToUpdateShiftState = res.getInteger(
                    R.integer.config_delay_in_milliseconds_to_update_shift_state);
        }

        @Override
        public void handleMessage(@NonNull final Message msg) {
            final LatinIME latinIme = getOwnerInstance();
            if (latinIme == null) {
                return;
            }
            switch (msg.what) {
                case MSG_UPDATE_SUGGESTION_STRIP:
                    cancelUpdateSuggestionStrip();
                    latinIme.mInputLogic.performUpdateSuggestionStripSync(
                            latinIme.mSettings.getCurrent(), InputStyle.getEntries().get(msg.arg1));
                    break;
                case MSG_UPDATE_SHIFT_STATE:
                    latinIme.mKeyboardSwitcher.updateShiftState(latinIme.getCurrentAutoCapsState(),
                            latinIme.getCurrentRecapitalizeState());
                    break;
                case MSG_SHOW_GESTURE_PREVIEW_AND_SET_SUGGESTIONS:
                    if (msg.arg1 == ARG1_NOT_GESTURE_INPUT) {
                        final SuggestedWords suggestedWords = (SuggestedWords) msg.obj;
                        latinIme.setSuggestedWords(suggestedWords);
                    } else {
                        latinIme.showGesturePreviewAndSetSuggestions((SuggestedWords) msg.obj,
                                msg.arg1 == ARG1_DISMISS_GESTURE_FLOATING_PREVIEW_TEXT);
                    }
                    break;
                case MSG_RESUME_SUGGESTIONS:
                    latinIme.mInputLogic.restartSuggestionsOnWordTouchedByCursor(latinIme.mSettings.getCurrent());
                    break;
                case MSG_REOPEN_DICTIONARIES:
                    // We need to re-evaluate the currently composing word in case the script has
                    // changed.
                    postWaitForDictionaryLoad();
                    latinIme.resetDictionaryFacilitatorIfNecessary();
                    break;
                case MSG_UPDATE_TAIL_BATCH_INPUT_COMPLETED:
                    final SuggestedWords suggestedWords = (SuggestedWords) msg.obj;
                    latinIme.mInputLogic.onUpdateTailBatchInputCompleted(
                            latinIme.mSettings.getCurrent(),
                            suggestedWords, latinIme.mKeyboardSwitcher);
                    latinIme.onTailBatchInputResultShown(suggestedWords);
                    break;
                case MSG_RESET_CACHES:
                    final SettingsValues settingsValues = latinIme.mSettings.getCurrent();
                    if (latinIme.mInputLogic.retryResetCachesAndReturnSuccess(
                            msg.arg1 == ARG1_TRUE /* tryResumeSuggestions */,
                            msg.arg2 /* remainingTries */, this /* handler */)) {
                        // If we were able to reset the caches, then we can reload the keyboard.
                        // Otherwise, we'll do it when we can.
                        latinIme.mKeyboardSwitcher.reloadMainKeyboard();
                    }
                    break;
                case MSG_WAIT_FOR_DICTIONARY_LOAD:
                    Log.i(TAG, "Timeout waiting for dictionary load");
                    break;
                case MSG_DEALLOCATE_MEMORY:
                    latinIme.deallocateMemory();
                    break;
                case MSG_SWITCH_LANGUAGE_AUTOMATICALLY:
                    latinIme.switchToSubtype((InputMethodSubtype) msg.obj);
                    break;
            }
        }

        public void postUpdateSuggestionStrip(InputStyle inputStyle) {
            sendMessageDelayed(obtainMessage(MSG_UPDATE_SUGGESTION_STRIP, inputStyle.ordinal(),
                    0 /* ignored */), mDelayInMillisecondsToUpdateSuggestions);
        }

        public void postReopenDictionaries() {
            sendMessage(obtainMessage(MSG_REOPEN_DICTIONARIES));
        }

        public void postResumeSuggestions(final boolean shouldDelay) {
            final LatinIME latinIme = getOwnerInstance();
            if (latinIme == null) {
                return;
            }
            if (!latinIme.mSettings.getCurrent().needsToLookupSuggestions()) {
                return;
            }
            removeMessages(MSG_RESUME_SUGGESTIONS);
            final int message = MSG_RESUME_SUGGESTIONS;
            if (shouldDelay) {
                sendMessageDelayed(obtainMessage(message),
                        mDelayInMillisecondsToUpdateSuggestions);
            } else {
                sendMessage(obtainMessage(message));
            }
        }

        public void postResetCaches(final boolean tryResumeSuggestions, final int remainingTries) {
            removeMessages(MSG_RESET_CACHES);
            sendMessage(obtainMessage(MSG_RESET_CACHES, tryResumeSuggestions ? 1 : 0,
                    remainingTries, null));
        }

        public void postWaitForDictionaryLoad() {
            sendMessageDelayed(obtainMessage(MSG_WAIT_FOR_DICTIONARY_LOAD),
                    DELAY_WAIT_FOR_DICTIONARY_LOAD_MILLIS);
        }

        public void cancelWaitForDictionaryLoad() {
            removeMessages(MSG_WAIT_FOR_DICTIONARY_LOAD);
        }

        public boolean hasPendingWaitForDictionaryLoad() {
            return hasMessages(MSG_WAIT_FOR_DICTIONARY_LOAD);
        }

        public void cancelUpdateSuggestionStrip() {
            removeMessages(MSG_UPDATE_SUGGESTION_STRIP);
        }

        public void cancelResumeSuggestions() {
            removeMessages(MSG_RESUME_SUGGESTIONS);
        }

        public boolean hasPendingUpdateSuggestions() {
            return hasMessages(MSG_UPDATE_SUGGESTION_STRIP);
        }

        public boolean hasPendingResumeSuggestions() {
            return hasMessages(MSG_RESUME_SUGGESTIONS);
        }

        public boolean hasPendingReopenDictionaries() {
            return hasMessages(MSG_REOPEN_DICTIONARIES);
        }

        public void postUpdateShiftState() {
            removeMessages(MSG_UPDATE_SHIFT_STATE);
            sendMessageDelayed(obtainMessage(MSG_UPDATE_SHIFT_STATE),
                    mDelayInMillisecondsToUpdateShiftState);
        }

        public void postDeallocateMemory() {
            sendMessageDelayed(obtainMessage(MSG_DEALLOCATE_MEMORY),
                    DELAY_DEALLOCATE_MEMORY_MILLIS);
        }

        public void cancelDeallocateMemory() {
            removeMessages(MSG_DEALLOCATE_MEMORY);
        }

        public boolean hasPendingDeallocateMemory() {
            return hasMessages(MSG_DEALLOCATE_MEMORY);
        }

        public void removeAllMessages() {
            for (int i = 0; i <= MSG_LAST; ++i) {
                removeMessages(i);
            }
        }

        public void showGesturePreviewAndSetSuggestions(final SuggestedWords suggestedWords,
                                                        final boolean dismissGestureFloatingPreviewText) {
            removeMessages(MSG_SHOW_GESTURE_PREVIEW_AND_SET_SUGGESTIONS);
            final int arg1 = dismissGestureFloatingPreviewText
                    ? ARG1_DISMISS_GESTURE_FLOATING_PREVIEW_TEXT
                    : ARG1_SHOW_GESTURE_FLOATING_PREVIEW_TEXT;
            obtainMessage(MSG_SHOW_GESTURE_PREVIEW_AND_SET_SUGGESTIONS, arg1,
                    ARG2_UNUSED, suggestedWords).sendToTarget();
        }

        public void setSuggestions(final SuggestedWords suggestedWords) {
            removeMessages(MSG_SHOW_GESTURE_PREVIEW_AND_SET_SUGGESTIONS);
            obtainMessage(MSG_SHOW_GESTURE_PREVIEW_AND_SET_SUGGESTIONS,
                    ARG1_NOT_GESTURE_INPUT, ARG2_UNUSED, suggestedWords).sendToTarget();
        }

        public void showTailBatchInputResult(final SuggestedWords suggestedWords) {
            obtainMessage(MSG_UPDATE_TAIL_BATCH_INPUT_COMPLETED, suggestedWords).sendToTarget();
        }

        public void postSwitchLanguage(final InputMethodSubtype subtype) {
            obtainMessage(MSG_SWITCH_LANGUAGE_AUTOMATICALLY, subtype).sendToTarget();
        }

        // Working variables for the following methods.
        private boolean mIsOrientationChanging;
        private boolean mPendingSuccessiveImsCallback;
        private boolean mHasPendingStartInput;
        private boolean mHasPendingFinishInputView;
        private boolean mHasPendingFinishInput;
        private EditorInfo mAppliedEditorInfo;

        public void startOrientationChanging() {
            removeMessages(MSG_PENDING_IMS_CALLBACK);
            resetPendingImsCallback();
            mIsOrientationChanging = true;
            final LatinIME latinIme = getOwnerInstance();
            if (latinIme == null) {
                return;
            }
            if (latinIme.isInputViewShown()) {
                latinIme.mKeyboardSwitcher.saveKeyboardState();
            }
        }

        private void resetPendingImsCallback() {
            mHasPendingFinishInputView = false;
            mHasPendingFinishInput = false;
            mHasPendingStartInput = false;
        }

        private void executePendingImsCallback(final LatinIME latinIme, final EditorInfo editorInfo,
                                               boolean restarting) {
            if (mHasPendingFinishInputView) {
                latinIme.onFinishInputViewInternal(mHasPendingFinishInput);
            }
            if (mHasPendingFinishInput) {
                latinIme.onFinishInputInternal();
            }
            if (mHasPendingStartInput) {
                latinIme.onStartInputInternal(editorInfo, restarting);
            }
            resetPendingImsCallback();
        }

        public void onStartInput(final EditorInfo editorInfo, final boolean restarting) {
            if (hasMessages(MSG_PENDING_IMS_CALLBACK)) {
                // Typically this is the second onStartInput after orientation changed.
                mHasPendingStartInput = true;
            } else {
                if (mIsOrientationChanging && restarting) {
                    // This is the first onStartInput after orientation changed.
                    mIsOrientationChanging = false;
                    mPendingSuccessiveImsCallback = true;
                }
                final LatinIME latinIme = getOwnerInstance();
                if (latinIme != null) {
                    executePendingImsCallback(latinIme, editorInfo, restarting);
                    latinIme.onStartInputInternal(editorInfo, restarting);
                }
            }
        }

        public void onStartInputView(final EditorInfo editorInfo, final boolean restarting) {
            if (hasMessages(MSG_PENDING_IMS_CALLBACK)
                    && KeyboardId.Companion.equivalentEditorInfoForKeyboard(editorInfo, mAppliedEditorInfo)) {
                // Typically this is the second onStartInputView after orientation changed.
                resetPendingImsCallback();
            } else {
                if (mPendingSuccessiveImsCallback) {
                    // This is the first onStartInputView after orientation changed.
                    mPendingSuccessiveImsCallback = false;
                    resetPendingImsCallback();
                    sendMessageDelayed(obtainMessage(MSG_PENDING_IMS_CALLBACK),
                            PENDING_IMS_CALLBACK_DURATION_MILLIS);
                }
                final LatinIME latinIme = getOwnerInstance();
                if (latinIme != null) {
                    executePendingImsCallback(latinIme, editorInfo, restarting);
                    latinIme.onStartInputViewInternal(editorInfo, restarting);
                    mAppliedEditorInfo = editorInfo;
                }
                cancelDeallocateMemory();
            }
        }

        public void onFinishInputView(final boolean finishingInput) {
            if (hasMessages(MSG_PENDING_IMS_CALLBACK)) {
                // Typically this is the first onFinishInputView after orientation changed.
                mHasPendingFinishInputView = true;
            } else {
                final LatinIME latinIme = getOwnerInstance();
                if (latinIme != null) {
                    latinIme.onFinishInputViewInternal(finishingInput);
                    mAppliedEditorInfo = null;
                }
                if (!hasPendingDeallocateMemory()) {
                    postDeallocateMemory();
                }
            }
        }

        public void onFinishInput() {
            if (hasMessages(MSG_PENDING_IMS_CALLBACK)) {
                // Typically this is the first onFinishInput after orientation changed.
                mHasPendingFinishInput = true;
            } else {
                final LatinIME latinIme = getOwnerInstance();
                if (latinIme != null) {
                    executePendingImsCallback(latinIme, null, false);
                    latinIme.onFinishInputInternal();
                }
            }
        }
    }

    // Loading the native library eagerly to avoid unexpected UnsatisfiedLinkError at the initial
    // JNI call as much as possible.
    static {
        JniUtils.loadNativeLibrary();
    }

    public LatinIME() {
        super();
        mSettings = Settings.getInstance();
        mKeyboardSwitcher = KeyboardSwitcher.getInstance();
        mStatsUtilsManager = StatsUtilsManager.getInstance();
        mKeyboardActionListener = new KeyboardActionListenerImpl(this, mInputLogic);
        mPushToTalk = new helium314.keyboard.voice.PushToTalkController(this, text -> {
            onDictatedText(text);
            return kotlin.Unit.INSTANCE;
        }, produced -> {
            // Transcription finished. Leave the text in the field. Do not send and do not hide.
            // The old auto-send called performEditorAction here. WhatsApp treats that as sending
            // the message and closes the keyboard, which is what a press of this button was doing.
            onDictationSessionFinished(produced);
            return kotlin.Unit.INSTANCE;
        });
        mIsHardwareAcceleratedDrawingEnabled = this.enableHardwareAcceleration();
        Log.i(TAG, "Hardware accelerated drawing: " + mIsHardwareAcceleratedDrawingEnabled);
    }

    @Override
    public void onCreate() {
        helium314.keyboard.latin.glide.EmojiWords.init(this);
        mSettings.startListener();
        KeyboardIconsSet.Companion.getInstance().loadIcons(this);
        mRichImm = RichInputMethodManager.getInstance();
        AudioAndHapticFeedbackManager.init(this);
        AccessibilityUtils.init(this);
        mStatsUtilsManager.onCreate(this, mDictionaryFacilitator);
        mDisplayContext = KtxKt.getDisplayContext(this);
        KeyboardSwitcher.init(this);
        instanceForTest = this;
        super.onCreate();

        loadSettings();
        mClipboardHistoryManager.onCreate();
        mHandler.onCreate();
        mReceiver.register(this);

        StatsUtils.onCreate(mSettings.getCurrent(), mRichImm);
    }

    private void loadSettings() {
        final Locale locale = mRichImm.getCurrentSubtypeLocale();
        final EditorInfo editorInfo = getCurrentInputEditorInfo();
        final InputAttributes inputAttributes = new InputAttributes(
                editorInfo, isFullscreenMode(), getPackageName());
        mSettings.loadSettings(this, locale, inputAttributes);
        final SettingsValues currentSettingsValues = mSettings.getCurrent();
        AudioAndHapticFeedbackManager.getInstance().onSettingsChanged(currentSettingsValues);
        // This method is called on startup and language switch, before the new layout has
        // been displayed. Opening dictionaries never affects responsivity as dictionaries are
        // asynchronously loaded.
        if (!mHandler.hasPendingReopenDictionaries()) {
            resetDictionaryFacilitatorIfNecessary();
        }
        refreshPersonalizationDictionarySession(currentSettingsValues);
        mInputLogic.mSuggest.clearNextWordSuggestionsCache();
        mInputLogic.updateEmojiDictionary(locale);
        mStatsUtilsManager.onLoadSettings(this, currentSettingsValues);
    }

    private void refreshPersonalizationDictionarySession(SettingsValues currentSettingsValues) {
        if (!currentSettingsValues.mUsePersonalizedDicts) {
            // Remove user history dictionaries.
            UserHistoryDictUtils.removeAllUserHistoryDictionaries(this);
            mDictionaryFacilitator.clearUserHistoryDictionary(this);
        }
    }

    // Note that this method is called from a non-UI thread.
    @Override
    public void onUpdateMainDictionaryAvailability(final boolean isMainDictionaryAvailable) {
        final MainKeyboardView mainKeyboardView = mKeyboardSwitcher.getMainKeyboardView();
        if (mainKeyboardView != null) {
            mainKeyboardView.setMainDictionaryAvailability(isMainDictionaryAvailable);
        }
        if (mHandler.hasPendingWaitForDictionaryLoad()) {
            mHandler.cancelWaitForDictionaryLoad();
            mHandler.postResumeSuggestions(false /* shouldDelay */);
        }
    }

    void resetDictionaryFacilitatorIfNecessary() {
        final Locale subtypeSwitcherLocale = mRichImm.getCurrentSubtypeLocale();
        final Locale subtypeLocale;
        if (subtypeSwitcherLocale == null) {
            // This happens in very rare corner cases - for example, immediately after a switch
            // to LatinIME has been requested, about a frame later another switch happens. In this
            // case, we are about to go down but we still don't know it, however the system tells
            // us there is no current subtype.
            Log.e(TAG, "System is reporting no current subtype.");
            subtypeLocale = ConfigurationCompatKt.locale(getResources().getConfiguration());
        } else {
            subtypeLocale = subtypeSwitcherLocale;
        }
        final ArrayList<Locale> locales = new ArrayList<>();
        locales.add(subtypeLocale);
        locales.addAll(mSettings.getCurrent().mSecondaryLocales);
        if (mDictionaryFacilitator.usesSameSettings(
                locales,
                mSettings.getCurrent().mUseContactsDictionary,
                mSettings.getCurrent().mUseAppsDictionary,
                mSettings.getCurrent().mUsePersonalizedDicts
        )) {
            mHandler.cancelWaitForDictionaryLoad();
            return;
        }
        resetDictionaryFacilitator(subtypeLocale);
    }

    /**
     * Reset the facilitator by loading dictionaries for the given locale and
     * the current settings values.
     *
     * @param locale the locale
     */
    // TODO: make sure the current settings always have the right locales, and read from them.
    private void resetDictionaryFacilitator(@NonNull Locale locale) {
        SettingsValues settingsValues = mSettings.getCurrent();
        mReceiver.updateDictionaryObservers(this);
        try {
            mDictionaryFacilitator.resetDictionaries(this, locale,
                settingsValues.mUseContactsDictionary, settingsValues.mUseAppsDictionary,
                settingsValues.mUsePersonalizedDicts, false, "", this);
        } catch (Throwable e) {
            // this should not happen, but in case it does we at least want to show a keyboard
            Log.e(TAG, "Could not reset dictionary facilitator, please fix ASAP", e);
        }
        mInputLogic.mSuggest.setAutoCorrectionThreshold(settingsValues.mAutoCorrectionThreshold);
    }

    /**
     * Reset suggest by loading the main dictionary of the current locale.
     */
    void resetSuggestMainDict() {
        SettingsValues settingsValues = mSettings.getCurrent();
        mDictionaryFacilitator.resetDictionaries(this, mDictionaryFacilitator.getMainLocale(),
                settingsValues.mUseContactsDictionary, settingsValues.mUseAppsDictionary,
                settingsValues.mUsePersonalizedDicts, true, "", this);
        mKeyboardSwitcher.setThemeNeedsReload(); // necessary for emoji search
        EmojiPalettesView.closeDictionaryFacilitator();
        EmojiSearchActivity.Companion.closeDictionaryFacilitator();
    }

    // used for debug
    public String getLocaleAndConfidenceInfo() {
        return mDictionaryFacilitator.localesAndConfidences();
    }

    @Override
    public void onDestroy() {
        if (instanceForTest == this) instanceForTest = null;
        if (mPushToTalk != null) mPushToTalk.release();
        mClipboardHistoryManager.onDestroy();
        mDictionaryFacilitator.closeDictionaries();
        mSettings.onDestroy();
        mReceiver.unregisterAll(this);
        mStatsUtilsManager.onDestroy(this /* context */);
        super.onDestroy();
        mHandler.removeCallbacksAndMessages(null);
        deallocateMemory();
    }

    private boolean isImeSuppressedByHardwareKeyboard() {
        return !onEvaluateInputViewShown()
            && KeyboardSwitcher.isImeSuppressedByHardwareKeyboard(mSettings.getCurrent(), mKeyboardSwitcher.getKeyboardSwitchState());
    }

    @Override
    public void onConfigurationChanged(final Configuration conf) {
        SettingsValues settingsValues = mSettings.getCurrent();
        Log.i(TAG, "onConfigurationChanged");
        SubtypeSettings.INSTANCE.reloadSystemLocales(this);
        if (settingsValues.mDisplayOrientation != conf.orientation) {
            mHandler.startOrientationChanging();
            mInputLogic.onOrientationChange(mSettings.getCurrent());
        }
        if (settingsValues.mHasHardwareKeyboard != Settings.readHasHardwareKeyboard(conf)) {
            // If the state of having a hardware keyboard changed, then we want to reload the
            // settings to adjust for that.
            // TODO: we should probably do this unconditionally here, rather than only when we
            // have a change in hardware keyboard configuration.
            loadSettings();
            if (isImeSuppressedByHardwareKeyboard()) {
                // We call cleanupInternalStateForFinishInput() because it's the right thing to do;
                // however, it seems at the moment the framework is passing us a seemingly valid
                // but actually non-functional InputConnection object. So if this bug ever gets
                // fixed we'll be able to remove the composition, but until it is this code is
                // actually not doing much.
                cleanupInternalStateForFinishInput();
            }
        }
        // KeyboardSwitcher will check by itself if theme update is necessary
        mKeyboardSwitcher.updateKeyboardTheme(KtxKt.getDisplayContext(this));
        super.onConfigurationChanged(conf);
    }

    @Override
    public void onInitializeInterface() {
        mDisplayContext = KtxKt.getDisplayContext(this);
        Log.d(TAG, "onInitializeInterface");
        mKeyboardSwitcher.updateKeyboardTheme(mDisplayContext);
    }

    @Override
    public View onCreateInputView() {
        StatsUtils.onCreateInputView();
        return mKeyboardSwitcher.onCreateInputView(KtxKt.getDisplayContext(this), mIsHardwareAcceleratedDrawingEnabled);
    }

    @Override
    public void setInputView(final View view) {
        super.setInputView(view);
        // updateSoftInputWindowLayoutParameters needs to happen after setInputView
        mKeyboardSwitcher.updateSoftInputWindowLayoutParameters();
        updateSuggestionStripView(view);
    }

    public void updateSuggestionStripView(View view) {
        mSuggestionStripView = mSettings.getCurrent().mToolbarMode == ToolbarMode.HIDDEN || isEmojiSearch()
                               ? null
                               : view.findViewById(R.id.suggestion_strip_view);
        if (hasSuggestionStripView()) {
            mSuggestionStripView.setRtl(mRichImm.getCurrentSubtype().isRtlSubtype());
            mSuggestionStripView.setListener(this, view);
        }
    }

    @Override
    public void setCandidatesView(final View view) {
        // To ensure that CandidatesView will never be set.
    }

    @Override
    public void onStartInput(final EditorInfo editorInfo, final boolean restarting) {
        if (!restarting) mHeldInlineSuggestions = null;
        mHandler.onStartInput(editorInfo, restarting);
    }

    @Override
    public void onStartInputView(final EditorInfo editorInfo, final boolean restarting) {
        mHandler.onStartInputView(editorInfo, restarting);
        mStatsUtilsManager.onStartInputView();
        mPushToTalk.warmUp();
    }

    @Override
    public void onFinishInputView(final boolean finishingInput) {
        StatsUtils.onFinishInputView();
        mHandler.onFinishInputView(finishingInput);
        mStatsUtilsManager.onFinishInputView();
        mGestureConsumer = GestureConsumer.NULL_GESTURE_CONSUMER;
        BackgroundGatheringCache.saveOrClear(this);
    }

    @Override
    public void onFinishInput() {
        mHandler.onFinishInput();
        BackgroundGatheringCache.saveOrClear(this);
    }

    @Override
    public void onCurrentInputMethodSubtypeChanged(InputMethodSubtype subtype) {
        // Note that the calling sequence of onCreate() and onCurrentInputMethodSubtypeChanged()
        // is not guaranteed. It may even be called at the same time on a different thread.
        if (subtype.hashCode() == 0x7000000f) {
            // For some reason sometimes the system wants to set the dummy subtype, which messes with the currently enabled subtype.
            // Now that the dummy subtype has a fixed id, we can easily avoid enabling it.
            return;
        }
        InputMethodSubtype oldSubtype = mRichImm.getCurrentSubtype().getRawSubtype();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !mSwitchingFromKeyboard && !subtype.equals(oldSubtype)
                && (!isInputViewShown() || !SystemLanguageButton.INSTANCE.isRegistered(subtype))) {
            // Android 14+ re-sends its stored language when it binds the keyboard, and can pick a
            // default of its own. Only a pick of one of our languages made while the keyboard shows
            // (its switch button) changes ours; otherwise Android follows us.
            tellSystemTheCurrentLanguage(oldSubtype);
            return;
        }
        if (subtype.equals(oldSubtype)) {
            // onStartInput may be called more than once, resulting in duplicate subtype switches
            return;
        }

        if (DebugFlags.DEBUG_ENABLED)
            Log.d(TAG, "switching to subtype " + SettingsSubtype.Companion.toSettingsSubtype(subtype));
        mSubtypeState.onSubtypeChanged(oldSubtype, subtype);
        StatsUtils.onSubtypeChanged(oldSubtype, subtype);
        mRichImm.onSubtypeChanged(subtype);
        mInputLogic.onSubtypeChanged(SubtypeLocaleUtils.getCombiningRulesExtraValue(subtype),
                mSettings.getCurrent());
        loadKeyboard();
        if (hasSuggestionStripView()) {
            mSuggestionStripView.setRtl(mRichImm.getCurrentSubtype().isRtlSubtype());
        }
        mSettings.saveSubtypeForApp(mRichImm.getCurrentSubtype(), getCurrentInputEditorInfo().packageName);
    }

    /** alias to onCurrentInputMethodSubtypeChanged with a better name, as it's also used for internal switching */
    /** True while the keyboard itself switches language, so the Android-side checks do not apply. */
    private boolean mSwitchingFromKeyboard;

    public void switchToSubtype(InputMethodSubtype subtype) {
        mSwitchingFromKeyboard = true;
        try {
            onCurrentInputMethodSubtypeChanged(subtype);
        } finally {
            mSwitchingFromKeyboard = false;
        }
        tellSystemTheCurrentLanguage(subtype);
    }

    /**
     * Android 14+ knows our languages (see SystemLanguageButton). Keep its current one in step with
     * ours, so its switch button marks the right language and a restart does not switch back.
     */
    private void tellSystemTheCurrentLanguage(final InputMethodSubtype subtype) {
        if (subtype == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                || !SystemLanguageButton.INSTANCE.isRegistered(subtype)) return;
        try {
            final android.view.inputmethod.InputMethodInfo imi = mRichImm.getInputMethodInfoOfThisIme();
            if (imi != null) switchInputMethod(imi.getId(), subtype);
        } catch (Exception e) {
            Log.w(TAG, "could not tell the system the current language", e);
        }
    }

    private void onStartInputInternal(EditorInfo editorInfo, boolean restarting) {
        helium314.keyboard.latin.utils.TypedTextLog.onField(
                editorInfo == null ? null : editorInfo.packageName, getPackageName());
        super.onStartInput(editorInfo, restarting);

        RichInputMethodSubtype subtypeForApp = editorInfo == null
            ? null
            : mSettings.getSubtypeForApp(editorInfo.packageName);
        List<Locale> hintLocales = EditorInfoCompatUtils.getHintLocales(editorInfo);
        InputMethodSubtype subtypeForLocales = mSubtypeState.getSubtypeForLocales(mRichImm, hintLocales, subtypeForApp);
        if (DebugFlags.DEBUG_ENABLED)
            Log.d(TAG, "onStartInputInternal: hint locales " + hintLocales + ", found matching subtype: " + (subtypeForLocales != null));
        if (subtypeForLocales != null) {
            // found a better subtype using hint locales and saved-per-app subtype, that we should switch to.
            mHandler.postSwitchLanguage(subtypeForLocales);
        }
    }

    void onStartInputViewInternal(EditorInfo editorInfo, boolean restarting) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            final InputMethodSubtype ours = mRichImm.getCurrentSubtype().getRawSubtype();
            final InputMethodSubtype system = mRichImm.getInputMethodManager().getCurrentInputMethodSubtype();
            if (system == null || system.hashCode() != ours.hashCode()) tellSystemTheCurrentLanguage(ours);
        }
        super.onStartInputView(editorInfo, restarting);

        setGestureDataGatheringMode(editorInfo, restarting);

        mDictionaryFacilitator.onStartInput();
        // Switch to the null consumer to handle cases leading to early exit below, for which we
        // also wouldn't be consuming gesture data.
        mGestureConsumer = GestureConsumer.NULL_GESTURE_CONSUMER;
        mRichImm.refreshSubtypeCaches();

        // If we are starting input in a different text field from before, we'll have to reload
        // settings, so currentSettingsValues can't be final.
        SettingsValues currentSettingsValues = mSettings.getCurrent();
        boolean inputTypeChanged = !currentSettingsValues.isSameInputType(editorInfo);
        boolean isDifferentTextField = !restarting || inputTypeChanged;

        // we want to reload the settings before calling updateKeyboardTheme, because updateKeyboardTheme reads SettingsValues.mToolbarMode
        if (isDifferentTextField || !currentSettingsValues.hasSameOrientation(getResources().getConfiguration())) {
            loadSettings();
            if (hasSuggestionStripView())
                mSuggestionStripView.updateVoiceKey();
        }

        mKeyboardSwitcher.updateKeyboardTheme(mDisplayContext);
        MainKeyboardView mainKeyboardView = mKeyboardSwitcher.getMainKeyboardView();
        currentSettingsValues = mSettings.getCurrent(); // settingsValues may have been reloaded

        if (editorInfo == null) {
            Log.e(TAG, "Null EditorInfo in onStartInputView()");
            if (DebugFlags.DEBUG_ENABLED) {
                throw new NullPointerException("Null EditorInfo in onStartInputView()");
            }
            return;
        }
        Log.i(TAG, (restarting ? "Res" : "S") +"tarting input. Cursor position = " + editorInfo.initialSelStart + "," + editorInfo.initialSelEnd);
        if (DebugFlags.DEBUG_ENABLED) {
            EditorInfoCompatUtils.INSTANCE.debugLog(editorInfo, TAG);
        }

        // In landscape mode, this method gets called without the input view being created.
        if (mainKeyboardView == null) {
            mHandler.post(this::logKeyLayout);
            return;
        }

        // Update to a gesture consumer with the current editor and IME state.
        mGestureConsumer = GestureConsumer.newInstance(editorInfo, mInputLogic.getPrivateCommandPerformer(),
                mRichImm.getCurrentSubtypeLocale(), mKeyboardSwitcher.getKeyboard());

        // Forward this event to the accessibility utilities, if enabled.
        final AccessibilityUtils accessUtils = AccessibilityUtils.Companion.getInstance();
        if (accessUtils.isTouchExplorationEnabled()) {
            accessUtils.onStartInputViewInternal(mainKeyboardView, editorInfo, restarting);
        }

        StatsUtils.onStartInputView(editorInfo.inputType,
                Settings.getValues().mDisplayOrientation,
                !isDifferentTextField);

        // The EditorInfo might have a flag that affects fullscreen mode.
        // Note: This call should be done by InputMethodService?
        updateFullscreenMode();

        // ALERT: settings have not been reloaded and there is a chance they may be stale.
        // In the practice, if it is, we should have gotten onConfigurationChanged so it should
        // be fine, but this is horribly confusing and must be fixed AS SOON AS POSSIBLE.

        // In some cases the input connection has not been reset yet and we can't access it. In
        // this case we will need to call loadKeyboard() later, when it's accessible, so that we
        // can go into the correct mode, so we need to do some housekeeping here.
        boolean needToCallLoadKeyboardLater;
        if (!isImeSuppressedByHardwareKeyboard()) {
            // The app calling setText() has the effect of clearing the composing
            // span, so we should reset our state unconditionally, even if restarting is true.
            // We also tell the input logic about the combining rules for the current subtype, so
            // it can adjust its combiners if needed.
            mInputLogic.startInput(mRichImm.getCombiningRulesExtraValueOfCurrentSubtype(), currentSettingsValues);
            mInputLogic.mConnection.noteEditorInfo(editorInfo);
            mInputLogic.mConnection.monitorExtractedText();

            resetDictionaryFacilitatorIfNecessary();

            // TODO[IL]: Can the following be moved to InputLogic#startInput?
            if (!mInputLogic.mConnection.resetCachesUponCursorMoveAndReturnSuccess(
                    editorInfo.initialSelStart, editorInfo.initialSelEnd,
                    false /* shouldFinishComposition */)) {
                // Sometimes, while rotating, for some reason the framework tells the app we are not
                // connected to it and that means we can't refresh the cache. In this case, schedule
                // a refresh later.
                // We try resetting the caches up to 5 times before giving up.
                mHandler.postResetCaches(isDifferentTextField, 5 /* remainingTries */);
                // mLastSelection{Start,End} are reset later in this method, no need to do it here
                needToCallLoadKeyboardLater = true;
            } else {
                // When rotating, and when input is starting again in a field from where the focus
                // didn't move (the keyboard having been closed with the back key),
                // initialSelStart and initialSelEnd sometimes are lying. Make a best effort to
                // work around this bug.
                mInputLogic.mConnection.tryFixIncorrectCursorPosition();
                if (mInputLogic.mConnection.isCursorTouchingWord(currentSettingsValues.mSpacingAndPunctuations, true)) {
                    mHandler.postResumeSuggestions(true /* shouldDelay */);
                }
                needToCallLoadKeyboardLater = false;
            }
        } else {
            // If we have a hardware keyboard we don't need to call loadKeyboard later anyway.
            needToCallLoadKeyboardLater = false;
        }

        if (isDifferentTextField) {
            mainKeyboardView.closing();
            mInputLogic.mSuggest.setAutoCorrectionThreshold(currentSettingsValues.mAutoCorrectionThreshold);
            mKeyboardSwitcher.reloadMainKeyboard();
            if (needToCallLoadKeyboardLater) {
                // If we need to call loadKeyboard again later, we need to save its state now. The
                // later call will be done in #retryResetCaches.
                mKeyboardSwitcher.saveKeyboardState();
            }
        } else if (restarting) {
            // TODO: Come up with a more comprehensive way to reset the keyboard layout when
            // a keyboard layout set doesn't get reloaded in this method.
            mKeyboardSwitcher.resetKeyboardStateToAlphabet();
            // In apps like Talk, we come here when the text is sent and the field gets emptied and
            // we need to re-evaluate the shift state, but not the whole layout which would be
            // disruptive.
            // Space state must be updated before calling updateShiftState
            mKeyboardSwitcher.updateShiftState(getCurrentAutoCapsState(), getCurrentRecapitalizeState());
        }
        // Set neutral suggestions and show the toolbar if the "Auto show toolbar" setting is enabled.
        if (!mHandler.hasPendingResumeSuggestions()) {
            mHandler.cancelUpdateSuggestionStrip();
            setNeutralSuggestionStrip();
            if (hasSuggestionStripView() && currentSettingsValues.mAutoShowToolbar && !tryShowClipboardSuggestion()) {
                mSuggestionStripView.setToolbarVisibility(true);
            }
        }

        mainKeyboardView.setMainDictionaryAvailability(mDictionaryFacilitator.hasAtLeastOneInitializedMainDictionary());
        mainKeyboardView.setKeyPreviewPopupEnabled(currentSettingsValues.mKeyPreviewPopupOn);
        mainKeyboardView.setSlidingKeyInputPreviewEnabled(currentSettingsValues.mSlidingKeyInputPreviewEnabled);
        mainKeyboardView.setGestureHandlingEnabledByUser(
                currentSettingsValues.mGestureInputEnabled,
                currentSettingsValues.mGestureTrailEnabled,
                currentSettingsValues.mGestureFloatingPreviewTextEnabled);

        // Mic when a read says the field is empty. Any text, including a draft already there, is Send.
        updateVoiceKeyMode();
        if (hasSuggestionStripView()) mSuggestionStripView.ensureVoiceKeyShown();
        logAutocorrectState();
        if (!restarting) mProbeWord = null;
        scheduleProbe(editorInfo);
        mHandler.post(this::logKeyLayout);

        if (TRACE) Debug.startMethodTracing("/data/trace/latinime");
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        if (isInputViewShown()) {
            mKeyboardSwitcher.onWindowShown();
            setNavigationBarColor();
            workaroundForHuaweiStatusBarIssue();
        }
    }

    @Override
    public void onWindowHidden() {
        super.onWindowHidden();
        Log.i(TAG, "onWindowHidden");
        closeMainKeyboard();
        clearNavigationBarColor();
    }

    void onFinishInputInternal() {
        super.onFinishInput();
        Log.i(TAG, "onFinishInput");

        mDictionaryFacilitator.onFinishInput();
        closeMainKeyboard();
    }

    void onFinishInputViewInternal(final boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        Log.i(TAG, "onFinishInputView");
        cleanupInternalStateForFinishInput();
    }

    private void cleanupInternalStateForFinishInput() {
        confirmDictatedWords();
        // Remove pending messages related to update suggestions
        mHandler.cancelUpdateSuggestionStrip();
        // Should do the following in onFinishInputInternal but until JB MR2 it's not called :(
        mInputLogic.finishInput();
        mKeyboardActionListener.resetMetaState();
    }

    protected void deallocateMemory() {
        mKeyboardSwitcher.deallocateMemory();
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int composingSpanStart, int composingSpanEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, composingSpanStart, composingSpanEnd);
        mInputLogic.mConnection.noteSelection(newSelStart, newSelEnd);
        updateVoiceKeyMode();
        if (DebugFlags.DEBUG_ENABLED) {
            Log.i(TAG, "onUpdateSelection: oss=" + oldSelStart + ", ose=" + oldSelEnd
                    + ", nss=" + newSelStart + ", nse=" + newSelEnd
                    + ", cs=" + composingSpanStart + ", ce=" + composingSpanEnd);
        }

        // This call happens whether our view is displayed or not, but if it's not then we should
        // not attempt recorrection. This is true even with a hardware keyboard connected: if the
        // view is not displayed we have no means of showing suggestions anyway, and if it is then
        // we want to show suggestions anyway.
        SettingsValues settingsValues = mSettings.getCurrent();
        if (isInputViewShown()
                && mInputLogic.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd,
                composingSpanStart, composingSpanEnd, settingsValues)) {
            // we don't want to update a manually set shift state if selection changed towards one side
            // because this may end the manual shift, which is unwanted in case of shift + arrow keys for changing selection
            // todo: this is not fully implemented yet, and maybe should be behind a setting
            if (mKeyboardSwitcher.getKeyboard() != null && mKeyboardSwitcher.getKeyboard().mId.getElement().isAlphabetShiftedManually()
                && ((oldSelEnd == newSelEnd && oldSelStart != newSelStart) || (oldSelEnd != newSelEnd && oldSelStart == newSelStart)))
                return;
            mKeyboardSwitcher.updateShiftState(getCurrentAutoCapsState(), getCurrentRecapitalizeState());
        }
    }

    @Override
    public void onUpdateExtractedText(final int token, final android.view.inputmethod.ExtractedText text) {
        super.onUpdateExtractedText(token, text);
        if (text != null) mInputLogic.mConnection.noteExtractedText(text.text);
        updateVoiceKeyMode();
    }

    /**
     * This is called when the user has clicked on the extracted text view,
     * when running in fullscreen mode.  The default implementation hides
     * the suggestions view when this happens, but only if the extracted text
     * editor has a vertical scroll bar because its text doesn't fit.
     * Here we override the behavior due to the possibility that a re-correction could
     * cause the suggestions strip to disappear and re-appear.
     */
    @Override
    public void onExtractedTextClicked() {
        if (mSettings.getCurrent().needsToLookupSuggestions()) {
            return;
        }

        super.onExtractedTextClicked();
    }

    /**
     * This is called when the user has performed a cursor movement in the
     * extracted text view, when it is running in fullscreen mode.  The default
     * implementation hides the suggestions view when a vertical movement
     * happens, but only if the extracted text editor has a vertical scroll bar
     * because its text doesn't fit.
     * Here we override the behavior due to the possibility that a re-correction could
     * cause the suggestions strip to disappear and re-appear.
     */
    @Override
    public void onExtractedCursorMovement(final int dx, final int dy) {
        if (mSettings.getCurrent().needsToLookupSuggestions()) {
            return;
        }

        super.onExtractedCursorMovement(dx, dy);
    }

    /** Counts hideWindow so tests can assert dictation and send never dismiss the keyboard. */
    public static int hideWindowsForTest;

    /** The running service, so an instrumented chat field can see the real keyboard. */
    public static LatinIME instanceForTest;

    /** Suggestions currently in the strip, for the emulator emoji test. */
    public String joinedSuggestionsForTest() {
        final SuggestedWords words = mInputLogic.mSuggestedWords;
        final StringBuilder joined = new StringBuilder();
        for (int i = 0; i < words.size(); i++) {
            if (i > 0) joined.append('\n');
            joined.append(words.getWord(i));
        }
        return joined.toString();
    }

    /** Reloads the (+) row from preferences. The emulator test uses this after an old menu is upgraded. */
    public void reloadToolbarForTest() {
        if (mSuggestionStripView != null) mSuggestionStripView.rebuildToolbarKeys();
    }

    public java.util.List<String> toolbarLabelsForTest() {
        if (mSuggestionStripView == null) return java.util.Collections.emptyList();
        return mSuggestionStripView.toolbarLabels();
    }

    public void scrollToolbarForTest(int x) {
        if (mSuggestionStripView != null) mSuggestionStripView.scrollToolbarTo(x);
    }

    /** A very long clipboard chip, for the test that the big button stays on screen. */
    public void showLongClipChipForTest(CharSequence text) {
        if (mSuggestionStripView == null) return;
        final android.view.View view = getLayoutInflater().inflate(R.layout.clipboard_suggestion, null);
        final android.widget.TextView label = view.findViewById(R.id.clipboard_suggestion_text);
        label.setText(text);
        mSuggestionStripView.setExternalSuggestionView(view, false);
    }

    public void showClipboardHistoryForTest() {
        mKeyboardSwitcher.setClipboardKeyboard();
    }

    public void setOneHandedForTest(boolean enabled) {
        mKeyboardSwitcher.setOneHandedModeEnabled(enabled, true);
    }

    @Override
    public void hideWindow() {
        hideWindowsForTest++;
        Log.i(TAG, "hideWindow");
        if (hasSuggestionStripView() && mSettings.getCurrent().mToolbarMode == ToolbarMode.EXPANDABLE)
            mSuggestionStripView.setToolbarVisibility(false);
        mKeyboardSwitcher.onHideWindow();

        if (TRACE) Debug.stopMethodTracing();
        if (isShowingOptionDialog()) {
            mOptionsDialog.dismiss();
            mOptionsDialog = null;
        }
        super.hideWindow();
    }

    /** Counts hide requests so tests can assert dictation and send never dismiss the keyboard. */
    public static int hideRequestsForTest;

    @Override
    public void requestHideSelf(int flags) {
        hideRequestsForTest++;
        super.requestHideSelf(flags);
        Log.i(TAG, "requestHideSelf: " + flags);
    }

    @Override
    public void onSwipeDownOnToolbar() {
        requestHideSelf(0);
    }

    @Override
    public void onDisplayCompletions(final CompletionInfo[] applicationSpecifiedCompletions) {
        if (DebugFlags.DEBUG_ENABLED) {
            Log.i(TAG, "Received completions:");
            if (applicationSpecifiedCompletions != null) {
                for (int i = 0; i < applicationSpecifiedCompletions.length; i++) {
                    Log.i(TAG, "  #" + i + ": " + applicationSpecifiedCompletions[i]);
                }
            }
        }
        if (!mSettings.getCurrent().mInputAttributes.mApplicationSpecifiedCompletionOn) {
            return;
        }
        // If we have an update request in flight, we need to cancel it so it does not override
        // these completions.
        mHandler.cancelUpdateSuggestionStrip();
        if (applicationSpecifiedCompletions == null) {
            setNeutralSuggestionStrip();
            return;
        }

        SuggestedWords suggestedWords = SuggestedWords.getFromApplicationSpecifiedCompletions(applicationSpecifiedCompletions);
        // When in fullscreen mode, show completions generated by the application forcibly
        setSuggestedWords(suggestedWords);
    }

    @Override
    public void onComputeInsets(InputMethodService.Insets outInsets) {
        super.onComputeInsets(outInsets);
        mKeyboardSwitcher.updateInsets(outInsets);
    }

    public void startShowingInputView(final boolean needsToLoadKeyboard) {
        mIsExecutingStartShowingInputView = true;
        // showWindow(boolean) will eventually call back onEvaluateInputViewShown().
        showWindow(true);
        mIsExecutingStartShowingInputView = false;
        if (needsToLoadKeyboard) {
            loadKeyboard();
        }
    }

    public void stopShowingInputView() {
        showWindow(false);
    }

    @Override
    public boolean onShowInputRequested(int flags, boolean configChange) {
        if (isImeSuppressedByHardwareKeyboard()) {
            return true;
        }
        return super.onShowInputRequested(flags, configChange);
    }

    @Override
    public boolean onEvaluateInputViewShown() {
        if (mIsExecutingStartShowingInputView) {
            return true;
        }
        return super.onEvaluateInputViewShown();
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        if (isImeSuppressedByHardwareKeyboard() || mSettings.getCurrent().mIsFloatingKeyboard) {
            // If there is a hardware keyboard or we're floating, disable full screen mode.
            return false;
        }
        // Reread resource value here, because this method is called by the framework as needed.
        final boolean isFullscreenModeAllowed = Settings.readFullscreenModeAllowed(getResources());
        if (super.onEvaluateFullscreenMode() && isFullscreenModeAllowed) {
            // TODO: Remove this hack. Actually we should not really assume NO_EXTRACT_UI
            // implies NO_FULLSCREEN. However, the framework mistakenly does.  i.e. NO_EXTRACT_UI
            // without NO_FULLSCREEN doesn't work as expected. Because of this we need this
            // hack for now.  Let's get rid of this once the framework gets fixed.
            final EditorInfo ei = getCurrentInputEditorInfo();
            if (ei == null) return false;
            final boolean noExtractUi = (ei.imeOptions & EditorInfo.IME_FLAG_NO_EXTRACT_UI) != 0;
            final boolean noFullscreen = (ei.imeOptions & EditorInfo.IME_FLAG_NO_FULLSCREEN) != 0;
            if (noExtractUi || noFullscreen) return false;
            if (mSuggestionStripView == null) return false;
            final int usedHeight = mKeyboardSwitcher.getVisibleKeyboardView().getHeight() + mSuggestionStripView.getHeight();
            final int availableHeight = getResources().getDisplayMetrics().heightPixels;
            return usedHeight > availableHeight * 0.6; // if we have less than 40% available, use fullscreen mode
        }
        return false;
    }

    @Override
    public void updateFullscreenMode() {
        super.updateFullscreenMode();
        mKeyboardSwitcher.updateSoftInputWindowLayoutParameters();
    }

    @Override
    @RequiresApi(api = Build.VERSION_CODES.R)
    public InlineSuggestionsRequest onCreateInlineSuggestionsRequest(@NonNull Bundle uiExtras) {
        Log.d(TAG,"onCreateInlineSuggestionsRequest called");
        if (Settings.getValues().mSuggestionStripHiddenPerUserSettings) {
            return null;
        }

        return InlineAutofillUtils.createInlineSuggestionRequest(mDisplayContext);
    }

    /** Latest inline suggestions from the user's autofill service. Not drawn until Autofill is opened. */
    @Nullable
    private List<InlineSuggestion> mHeldInlineSuggestions;

    @Override
    @RequiresApi(api = Build.VERSION_CODES.R)
    public boolean onInlineSuggestionsResponse(@NonNull InlineSuggestionsResponse response) {
        Log.d(TAG,"onInlineSuggestionsResponse called");
        mHeldInlineSuggestions = response.getInlineSuggestions();
        if (hasSuggestionStripView()) mSuggestionStripView.ensureVoiceKeyShown();
        // The suggestion strip keeps word suggestions. Chips open from the plus menu.
        if (InlineAutofillKt.showInlineAutofillInStripByDefault()
                && mSuggestionStripView != null
                && mHeldInlineSuggestions != null
                && !mHeldInlineSuggestions.isEmpty()) {
            showHeldInlineSuggestions();
        }
        return true;
    }

    /** Plus-menu Autofill. Shows the held chips, or a short empty state. */
    public void showHeldInlineSuggestions() {
        if (mSuggestionStripView == null) return;
        final int held = mHeldInlineSuggestions == null ? 0 : mHeldInlineSuggestions.size();
        final String emptyMessage = InlineAutofillKt.inlineAutofillEmptyMessage(mDisplayContext, held);
        if (emptyMessage != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            final android.widget.TextView empty = new android.widget.TextView(mDisplayContext);
            empty.setText(emptyMessage != null ? emptyMessage : mDisplayContext.getString(R.string.autofill_none));
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setTextColor(Settings.getValues().mColors.get(ColorType.KEY_TEXT));
            mSuggestionStripView.setExternalSuggestionView(empty, true);
            return;
        }
        final View inlineSuggestionView = InlineAutofillUtils.createView(mHeldInlineSuggestions, mDisplayContext);
        mSuggestionStripView.setExternalSuggestionView(inlineSuggestionView, true);
    }

    public int getCurrentAutoCapsState() {
        return mInputLogic.getCurrentAutoCapsState(mSettings.getCurrent());
    }

    @Nullable
    public RecapitalizeMode getCurrentRecapitalizeState() {
        return mInputLogic.getCurrentRecapitalizeState();
    }

    public boolean showInputPickerDialog() {
        if (isShowingOptionDialog()) return false;
        View keyboardView = mKeyboardSwitcher.getMainKeyboardView();
        if (mRichImm.hasMultipleEnabledIMEsOrSubtypes(true) && keyboardView != null) {
            mOptionsDialog = InputMethodPickerKt.createInputMethodPickerDialog(this, mRichImm, keyboardView.getWindowToken());
            mOptionsDialog.show();
            return true;
        }
        return false;
    }

    private boolean isShowingOptionDialog() {
        return mOptionsDialog != null && mOptionsDialog.isShowing();
    }

    // called when language switch key is pressed (either the keyboard key, or long-press comma)
    public void switchToNextSubtype() {
        final boolean switchSubtype = mSettings.getCurrent().mLanguageSwitchKeyToOtherSubtypes;
        final boolean switchIme = mSettings.getCurrent().mLanguageSwitchKeyToOtherImes;

        // switch IME if wanted and possible
        if (switchIme && !switchSubtype && ImeCompat.INSTANCE.switchInputMethod(this))
            return;
        final boolean hasMoreThanOneSubtype = mRichImm.hasMultipleEnabledSubtypesInThisIme(true);
        // switch subtype if wanted, do nothing if no other subtype is available
        if (switchSubtype && !switchIme) {
            if (hasMoreThanOneSubtype)
                // switch to previous subtype if current one was used, otherwise cycle through list
                mSubtypeState.switchSubtype(mRichImm);
            return;
        }
        // language key set to switch both, or language key is not shown on keyboard -> switch both
        if (hasMoreThanOneSubtype && mSubtypeState.getCurrentSubtypeHasBeenUsed()) {
            mSubtypeState.switchSubtype(mRichImm);
            return;
        }
        if (ImeCompat.INSTANCE.shouldSwitchToOtherInputMethods(this)) {
            final InputMethodSubtype nextSubtype = mRichImm.getNextSubtypeInThisIme(false);
            if (nextSubtype != null) {
                switchToSubtype(nextSubtype);
                return;
            } else if (ImeCompat.INSTANCE.switchInputMethod(this)) {
                return;
            }
        }
        mSubtypeState.switchSubtype(mRichImm);
    }

    // Implementation of {@link SuggestionStripView.Listener}.
    @Override
    public void onCodeInput(final int codePoint, final int x, final int y, final boolean isKeyRepeat) {
        mKeyboardActionListener.onCodeInput(codePoint, x, y, isKeyRepeat);
    }

    // This method is public for testability of LatinIME, but also in the future it should
    // completely replace #onCodeInput.
    public void onEvent(@NonNull final Event event) {
        if (KeyCode.VOICE_INPUT == event.getKeyCode() && !mPushToTalkGesture) {
            mRichImm.switchToShortcutIme(this); // toolbar mic (a tap, not a hold) keeps the old behaviour
        }
        mPushToTalkGesture = false;
        InputTransaction completeInputTransaction =
                mInputLogic.onCodeInput(mSettings.getCurrent(), event, mKeyboardSwitcher.getKeyboardCapsMode(), mHandler);
        updateStateAfterInputTransaction(completeInputTransaction);
        updateVoiceKeyMode();
        mKeyboardSwitcher.onEvent(event, getCurrentAutoCapsState(), getCurrentRecapitalizeState());
    }

    /** True between a press of the hold-to-talk mic key and the resulting key event, so it is not treated as a tap. */
    private boolean mPushToTalkGesture = false;

    /** A hold-to-talk session is running: from the press until its last words are in. */
    private boolean mDictationRunning = false;
    /** The app emptied the box while that session was running: its late words are dropped. */
    private boolean mDropLateDictation = false;
    /** The finger is on the mic key right now. */
    private boolean mHoldDown = false;
    /** This hold has already put words into the box. */
    private boolean mDictatedThisHold = false;
    /** What this hold has typed so far, to catch a tail result that repeats its last words. */
    private String mHoldText = "";

    /**
     * Zen (Nov 28): after dictating he tapped Keyline's own send button, the message went, and
     * dictated words came back into the empty box. The last words of a hold can arrive after
     * the app has sent and cleared the box. They belonged to the message just sent, so they are
     * dropped instead of starting a new one.
     */
    public void onFieldClearedByApp() {
        // Only after the finger is up and this hold already typed words. A clear seen while the
        // hold is still down, or before any words came, is not a send, and dropping there lost
        // whole dictations (Zen, Nov 28: "missing dictation occasionally, completely").
        if (mDictationRunning && !mHoldDown && mDictatedThisHold) {
            mDropLateDictation = true;
            helium314.keyboard.voice.DictationLog.INSTANCE.add(this, "box cleared by the app, late words dropped");
        }
    }

    @androidx.annotation.VisibleForTesting
    void startDictationSessionForTest() {
        mDictationRunning = true;
        mDropLateDictation = false;
        mHoldDown = true;
        mDictatedThisHold = false;
        mHoldText = "";
    }

    @androidx.annotation.VisibleForTesting
    void releaseHoldForTest() {
        mHoldDown = false;
    }

    public void onPushToTalkPress() {
        mDictationRunning = true;
        mDropLateDictation = false;
        mHoldDown = true;
        mDictatedThisHold = false;
        mHoldText = "";
        mSendAfterDictation = false;
        mHandler.removeCallbacks(mSendAfterDictationTimeout);
        if (hasSuggestionStripView()) mSuggestionStripView.setVoiceKeyFinishing(false);
        mPushToTalk.onPress();
        mPushToTalkGesture = true; // even when only the permission screen opened, never fall back to another IME
    }

    @Override
    public void onSendKey() {
        // A short tap, and only a short tap, on the send face. A hold never gets here.
        // A confirmed-empty field is the mic, so this does not run. An unreadable field is Send,
        // and the plan below still must not leave a newline.
        if (mInputLogic.mConnection.fieldOccupancy() == RichInputConnection.FIELD_EMPTY) return;
        if (!bigKeyCanSend(getCurrentInputEditorInfo())) return;
        if (mDictationRunning && !mHoldDown) {
            // The last words are still coming. Wait for them, so the whole message goes out.
            mSendAfterDictation = true;
            mHandler.removeCallbacks(mSendAfterDictationTimeout);
            mHandler.postDelayed(mSendAfterDictationTimeout, SEND_AFTER_DICTATION_WAIT_MS);
            return;
        }
        performShortTapSend();
    }

    /**
     * Dictation ended. The text is already in the field. This does not perform an editor action
     * and does not call requestHideSelf or hideWindow, so WhatsApp keeps the keyboard up.
     */
    public static boolean lastDictationProducedForTest;

    public void onDictationSessionFinished(boolean produced) {
        mDictationRunning = false;
        lastDictationProducedForTest = produced;
        if (hasSuggestionStripView()) mSuggestionStripView.setVoiceKeyFinishing(false);
        updateVoiceKeyMode();
        if (mSendAfterDictation) {
            // Send was tapped while the last words were still coming: send now, with all of them.
            mSendAfterDictation = false;
            mHandler.removeCallbacks(mSendAfterDictationTimeout);
            mHandler.post(() -> {
                if (mInputLogic.mConnection.fieldOccupancy() == RichInputConnection.FIELD_EMPTY) return;
                if (!bigKeyCanSend(getCurrentInputEditorInfo())) return;
                performShortTapSend();
            });
        }
    }

    /** The big Send key was tapped while the last dictated words were still being decoded. */
    private boolean mSendAfterDictation = false;
    @androidx.annotation.VisibleForTesting
    static final long SEND_AFTER_DICTATION_WAIT_MS = 3000;
    /** Never wait forever: after this, send what is there; late words are then dropped. */
    private final Runnable mSendAfterDictationTimeout = () -> {
        if (!mSendAfterDictation) return;
        mSendAfterDictation = false;
        if (mInputLogic.mConnection.fieldOccupancy() == RichInputConnection.FIELD_EMPTY) return;
        if (!bigKeyCanSend(getCurrentInputEditorInfo())) return;
        performShortTapSend();
    };

    /** A short tap on Send. Does not call requestHideSelf or hideWindow. */
    private void performShortTapSend() {
        final android.view.inputmethod.EditorInfo ei = getCurrentInputEditorInfo();
        final android.view.inputmethod.InputConnection ic = getCurrentInputConnection();
        if (ei == null || ic == null) return;
        mInputLogic.commitComposingForAction();
        confirmDictatedWords();
        final boolean noEnter = (ei.imeOptions & android.view.inputmethod.EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        final boolean multiline = (ei.inputType & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
        final String pkg = android.os.Build.VERSION.SDK_INT >= 23 ? String.valueOf(ei.packageName) : "";
        android.util.Log.i("SecureKeyboard.Send",
                "imeOptions=0x" + Integer.toHexString(ei.imeOptions)
                        + " actionId=" + ei.actionId
                        + " inputType=0x" + Integer.toHexString(ei.inputType)
                        + " noEnter=" + noEnter
                        + " multiline=" + multiline
                        + " privateImeOptions=" + ei.privateImeOptions
                        + " route=" + helium314.keyboard.voice.DictationSendPolicy.INSTANCE.routeName(
                                ei.imeOptions, ei.inputType, ei.actionId, ei.actionLabel != null)
                        + " pkg=" + pkg);
        final java.util.List<helium314.keyboard.voice.DictationSendPolicy.SendStep> plan =
                helium314.keyboard.voice.DictationSendPolicy.INSTANCE.sendPlan(
                        ei.imeOptions, ei.inputType, ei.actionId, ei.actionLabel != null);
        helium314.keyboard.voice.DictationSendPolicy.INSTANCE.executeSendPlan(
                plan,
                ei.inputType,
                ei.imeOptions,
                () -> fieldSnapshot(ic),
                actionId -> ic.performEditorAction(actionId),
                (keyCode, meta) -> sendDownUp(ic, keyCode, meta),
                () -> ic.commitText("\n", 1),
                () -> {
                    ic.deleteSurroundingText(1, 0);
                    return kotlin.Unit.INSTANCE;
                },
                snapshot -> {
                    restoreField(ic, snapshot);
                    return kotlin.Unit.INSTANCE;
                });
        // Sent while the last words of a dictation are still being decoded: they belong to the
        // message just sent. Do not wait for the app to report the box as cleared; some never do.
        // The words are dropped only while the box is still empty (see onDictatedText).
        if (mDictationRunning && !mHoldDown && mDictatedThisHold) mDropLateDictation = true;
        updateVoiceKeyMode();
    }

    /** The whole field and the caret, or null when the editor will not say. The text itself is not logged. */
    private static String fieldSnapshot(final android.view.inputmethod.InputConnection ic) {
        final android.view.inputmethod.ExtractedTextRequest request = new android.view.inputmethod.ExtractedTextRequest();
        request.hintMaxChars = 100000;
        final android.view.inputmethod.ExtractedText extracted = ic.getExtractedText(request, 0);
        if (extracted != null && extracted.text != null && extracted.partialStartOffset < 0) {
            final String all = extracted.text.toString();
            int cursor = extracted.selectionStart;
            if (cursor < 0 || cursor > all.length()) cursor = all.length();
            return all.substring(0, cursor) + "\u0001" + all.substring(cursor);
        }
        final CharSequence before = ic.getTextBeforeCursor(10000, 0);
        final CharSequence after = ic.getTextAfterCursor(10000, 0);
        if (before == null && after == null) return null;
        return String.valueOf(before) + "\u0001" + String.valueOf(after);
    }

    /** Puts the field back to [snapshot] exactly, including the caret. A failed send must not leave newlines. */
    private static void restoreField(final android.view.inputmethod.InputConnection ic, final String snapshot) {
        final int split = snapshot.indexOf('\u0001');
        if (split < 0) return;
        final String before = snapshot.substring(0, split);
        final String after = snapshot.substring(split + 1);
        final String original = before + after;
        ic.finishComposingText();
        ic.beginBatchEdit();
        final android.view.inputmethod.ExtractedTextRequest request = new android.view.inputmethod.ExtractedTextRequest();
        request.hintMaxChars = 100000;
        final android.view.inputmethod.ExtractedText extracted = ic.getExtractedText(request, 0);
        if (extracted != null && extracted.text != null && extracted.partialStartOffset < 0) {
            ic.setSelection(0, extracted.text.length());
            ic.commitText(original, 1);
            final int cursor = Math.min(before.length(), original.length());
            ic.setSelection(cursor, cursor);
        } else {
            final CharSequence nowBefore = ic.getTextBeforeCursor(10000, 0);
            final CharSequence nowAfter = ic.getTextAfterCursor(10000, 0);
            if (nowBefore != null && nowAfter != null) {
                ic.deleteSurroundingText(nowBefore.length(), nowAfter.length());
                ic.commitText(original, 1);
                final int cursor = Math.min(before.length(), original.length());
                ic.setSelection(cursor, cursor);
            }
        }
        ic.endBatchEdit();
    }

    private static boolean sendDownUp(final android.view.inputmethod.InputConnection ic, final int keyCode, final int meta) {
        final long now = android.os.SystemClock.uptimeMillis();
        ic.sendKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0, meta));
        ic.sendKeyEvent(new android.view.KeyEvent(now, now + 1, android.view.KeyEvent.ACTION_UP, keyCode, 0, meta));
        return true;
    }

    private String mProbeWord;

    /** Types [word] through the composer and a space, so a test can bypass screen coordinates. */
    private void scheduleProbe(final EditorInfo editorInfo) {
        final String word = probeWord(editorInfo);
        if (word == null || word.isEmpty() || word.equals(mProbeWord)) return;
        mProbeWord = word;
        mHandler.post(() -> runProbeScript(word, 0));
    }

    private static String probeWord(final EditorInfo editorInfo) {
        if (editorInfo == null) return null;
        final String marker = "skprobe=";
        final String options = editorInfo.privateImeOptions;
        if (options != null) {
            final int at = options.indexOf(marker);
            if (at >= 0) {
                final int start = at + marker.length();
                int end = options.indexOf(',', start);
                if (end < 0) end = options.length();
                return options.substring(start, end);
            }
        }
        if (editorInfo.hintText != null) {
            final String hint = editorInfo.hintText.toString();
            final int at = hint.indexOf(marker);
            if (at >= 0) return hint.substring(at + marker.length());
        }
        return null;
    }

    private void typeProbe(final String word) {
        logAutocorrectState();
        android.util.Log.i("SecureKeyboard.Autocorrect", "probe=" + word);
        for (int i = 0; i < word.length(); ) {
            final int cp = word.codePointAt(i);
            onEvent(helium314.keyboard.event.Event.createEventForCodePointFromUnknownSource(cp));
            i += Character.charCount(cp);
        }
        onEvent(helium314.keyboard.event.Event.createEventForCodePointFromUnknownSource(' '));
    }

    /**
     * Types a word, or a script of words separated by '+'.
     * "sp" is space and "bs" is backspace. A plain word is typed and then a space.
     */
    private void runProbeScript(final String script, final int attempt) {
        if (script.startsWith("gate2")) {
            startGate2(attempt, script.contains("center"));
            return;
        }
        if (script.startsWith("noise+")) {
            runNoiseProbe(script, attempt);
            return;
        }
        if (script.indexOf('+') < 0) {
            injectProbeWord(script);
            return;
        }
        final helium314.keyboard.keyboard.Keyboard keyboard = mKeyboardSwitcher.getKeyboard();
        final helium314.keyboard.keyboard.MainKeyboardView probeView = mKeyboardSwitcher.getMainKeyboardView();
        // The field is restarted for each script. Typing before it is focused leaves the field empty.
        if (keyboard == null || probeView == null || probeView.getWidth() <= 0 || getCurrentInputConnection() == null) {
            if (attempt < 200) {
                mHandler.postDelayed(() -> runProbeScript(script, attempt + 1), 200);
            } else {
                android.util.Log.i("SecureKeyboard.Autocorrect", "probe keyboard not ready word=" + script);
            }
            return;
        }
        for (final String step : script.split("\\+")) {
            if (step.isEmpty()) continue;
            if ("sp".equals(step)) {
                typeProbeCode(helium314.keyboard.latin.common.Constants.CODE_SPACE);
            } else if ("bs".equals(step)) {
                typeProbeCode(helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode.DELETE);
            } else {
                for (int i = 0; i < step.length(); ) {
                    final int cp = step.codePointAt(i);
                    typeProbeCode(cp);
                    i += Character.charCount(cp);
                }
            }
        }
    }

    private void startGate2(final int attempt, final boolean centerOnly) {
        final helium314.keyboard.keyboard.Keyboard keyboard = mKeyboardSwitcher.getKeyboard();
        final helium314.keyboard.keyboard.MainKeyboardView view = mKeyboardSwitcher.getMainKeyboardView();
        // An empty sentence field opens shifted, so the letter keys are 'A' rather than 'a'.
        final boolean letters = keyboard != null && (keyboard.getKey('a') != null || keyboard.getKey('A') != null);
        if (keyboard == null || view == null || view.getWidth() <= 0 || !letters) {
            if (attempt == 0 || attempt % 10 == 0) {
                android.util.Log.i("SecureKeyboard.Gate2", "keyboard wait attempt=" + attempt
                        + " keyboard=" + (keyboard != null)
                        + " view=" + (view != null)
                        + " width=" + (view == null ? -1 : view.getWidth())
                        + " keyA=" + (keyboard != null && keyboard.getKey('a') != null)
                        + " keyShiftA=" + (keyboard != null && keyboard.getKey('A') != null));
            }
            // 200ms * 200 = 40s. The view is often still at width 0 when the probe is armed.
            if (attempt < 200) {
                mHandler.postDelayed(() -> startGate2(attempt + 1, centerOnly), 200);
            } else {
                android.util.Log.i("SecureKeyboard.Gate2", "result {\"error\":\"keyboard\"}");
            }
            return;
        }
        sGate2 = true;
        sFastProbe = true;
        helium314.keyboard.latin.gate.Gate2Session.start(new helium314.keyboard.latin.gate.Gate2Session.Host() {
            @Override public helium314.keyboard.keyboard.Keyboard keyboard() {
                return mKeyboardSwitcher.getKeyboard();
            }
            @Override public void post(Runnable run) { mHandler.post(run); }
            @Override public void postDelayed(Runnable run, long delayMs) { mHandler.postDelayed(run, delayMs); }
            @Override public long letter(int code, int x, int y) {
                final long started = android.os.SystemClock.elapsedRealtimeNanos();
                onEvent(helium314.keyboard.event.Event.createSoftwareKeypressEvent(code, 0, x, y, false));
                return android.os.SystemClock.elapsedRealtimeNanos() - started;
            }
            @Override public long space(int x, int y) {
                final long started = android.os.SystemClock.elapsedRealtimeNanos();
                mKeyboardActionListener.onCodeInput(
                        helium314.keyboard.latin.common.Constants.CODE_SPACE, x, y, false);
                return android.os.SystemClock.elapsedRealtimeNanos() - started;
            }
            @Override public String readField() {
                final android.view.inputmethod.InputConnection ic = getCurrentInputConnection();
                if (ic == null) return "";
                final CharSequence text = ic.getTextBeforeCursor(800, 0);
                return text == null ? "" : text.toString();
            }
            @Override public void clearField() {
                final android.view.inputmethod.InputConnection ic = getCurrentInputConnection();
                if (ic == null) return;
                ic.finishComposingText();
                ic.deleteSurroundingText(800, 800);
            }
            @Override public String vocabState() { return mDictionaryFacilitator.mainVocabState(); }
            @Override public int skipped() {
                return helium314.keyboard.latin.glide.GlideTyping.correctionsSkippedWhileLoading
                        + helium314.keyboard.latin.autocorrect.DictionaryBusy.skipped.get();
            }
            @Override public void resetSkipped() {
                helium314.keyboard.latin.glide.GlideTyping.correctionsSkippedWhileLoading = 0;
                helium314.keyboard.latin.autocorrect.DictionaryBusy.skipped.set(0);
            }
            @Override public int frequency(String word) { return mDictionaryFacilitator.mainFrequency(word); }
            @Override public java.io.InputStream openCorpus() {
                try {
                    return getAssets().open("gate2/corpus.tsv");
                } catch (final java.io.IOException failure) {
                    throw new RuntimeException(failure);
                }
            }
            @Override public void dropVocab() {
                helium314.keyboard.latin.glide.GlideTyping.dropCachedVocabulary();
            }
            @Override public void setIncognito(boolean on) {
                final android.content.SharedPreferences prefs =
                        helium314.keyboard.latin.utils.KtxKt.prefs(LatinIME.this);
                prefs.edit().putBoolean(helium314.keyboard.latin.settings.Settings.PREF_ALWAYS_INCOGNITO_MODE, on).commit();
                loadSettings();
            }
            @Override public void plantLearnedChoice(String typed, String chosen) {
                final java.io.File dir = getFilesDir();
                helium314.keyboard.latin.autocorrect.CorrectionChoices.reload(dir);
                helium314.keyboard.latin.autocorrect.CorrectionChoices.note(dir, typed, chosen);
                helium314.keyboard.latin.autocorrect.CorrectionChoices.note(dir, typed, chosen);
            }
            @Override public void clearLearnedChoice() {
                final java.io.File dir = getFilesDir();
                new java.io.File(dir, helium314.keyboard.latin.autocorrect.CorrectionChoices.FILE_NAME).delete();
                helium314.keyboard.latin.autocorrect.CorrectionChoices.reload(dir);
            }
            @Override public void refreshSuggestions() {
                mInputLogic.performUpdateSuggestionStripSync(mSettings.getCurrent(),
                        helium314.keyboard.latin.InputStyle.PREDICTION);
            }
            @Override public String topSuggestions() {
                final helium314.keyboard.latin.suggestions.SuggestedWords words = mInputLogic.mSuggestedWords;
                final StringBuilder out = new StringBuilder();
                final int n = Math.min(3, words.size());
                for (int i = 0; i < n; i++) {
                    if (i > 0) out.append('\t');
                    out.append(words.getWord(i));
                }
                return out.toString();
            }
            @Override public String readWords() {
                try {
                    final java.io.File file = new java.io.File(getFilesDir(), "gate2-words.tsv");
                    if (!file.isFile()) return "";
                    return new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                } catch (final java.io.IOException ignored) {
                    return "";
                }
            }
            @Override public void writeWords(String tsv) {
                try {
                    final java.io.File file = new java.io.File(getFilesDir(), "gate2-words.tsv");
                    try (java.io.FileWriter writer = new java.io.FileWriter(file, false)) {
                        writer.write(tsv);
                    }
                } catch (final java.io.IOException ignored) {
                    android.util.Log.i("SecureKeyboard.Gate2", "words write failed");
                }
            }
            @Override public void writeResult(String json) {
                sGate2 = false;
                sFastProbe = false;
                try {
                    final java.io.File file = new java.io.File(getFilesDir(), "gate2-result.json");
                    try (java.io.FileWriter writer = new java.io.FileWriter(file, false)) {
                        writer.write(json);
                    }
                } catch (final java.io.IOException ignored) {
                    android.util.Log.i("SecureKeyboard.Gate2", "write failed");
                }
            }
        }, centerOnly);
    }

    /**
     * Types [script] with each tap shifted by up to ±35% of that key's width.
     * "noise+thinking+200+42" repeats one word. "noise+words+1+42+the+of+..." types each word once.
     * The hit test is the real one, including the hidden next-letter bias.
     */
    private void runNoiseProbe(final String script, final int attempt) {
        final helium314.keyboard.keyboard.Keyboard keyboard = mKeyboardSwitcher.getKeyboard();
        final helium314.keyboard.keyboard.MainKeyboardView view = mKeyboardSwitcher.getMainKeyboardView();
        if (keyboard == null || view == null || view.getWidth() <= 0) {
            if (attempt < 25) {
                mHandler.postDelayed(() -> runNoiseProbe(script, attempt + 1), 200);
            } else {
                android.util.Log.i("SecureKeyboard.Autocorrect",
                        "NOISE label=unavailable trials=0 replaced=-1 sample=keyboard");
            }
            return;
        }
        final String[] parts = script.split("\\+");
        if (parts.length < 4) {
            android.util.Log.i("SecureKeyboard.Autocorrect",
                    "NOISE label=unavailable trials=0 replaced=-1 sample=script");
            return;
        }
        final String mode = parts[1];
        final int trials;
        final long seed;
        try {
            trials = Integer.parseInt(parts[2]);
            seed = Long.parseLong(parts[3]);
        } catch (final NumberFormatException bad) {
            android.util.Log.i("SecureKeyboard.Autocorrect",
                    "NOISE label=unavailable trials=0 replaced=-1 sample=number");
            return;
        }
        final boolean centerOnly = "exact".equals(mode);
        final java.util.ArrayList<String> words = new java.util.ArrayList<>();
        if ("thinking".equals(mode)) {
            words.add("thinking");
        } else {
            for (int i = 4; i < parts.length; i++) {
                if (!parts[i].isEmpty()) words.add(parts[i]);
            }
        }
        final helium314.keyboard.keyboard.Key space = keyboard.getKey(
                helium314.keyboard.latin.common.Constants.CODE_SPACE);
        final int sx = space == null ? 0 : space.getX() + space.getWidth() / 2;
        final int sy = space == null ? 0 : space.getY() + space.getHeight() / 2;
        sFastProbe = true;
        final int generation = ++mNoiseGeneration;
        android.util.Log.i("SecureKeyboard.Autocorrect",
                "NOISE start label=" + mode + " words=" + words.size());
        // One trial per main-thread turn. The whole chunk used to run inside one
        // message, so the system treated the keyboard as not responding and killed
        // it before the result line was written. A new chunk cancels the previous one.
        mHandler.post(new Runnable() {
            int wordIndex = 0;
            int trial = 0;
            int total = 0;
            int replaced = 0;
            final StringBuilder sample = new StringBuilder();

            @Override public void run() {
                if (generation != mNoiseGeneration) return;
                if (wordIndex >= words.size()) {
                    sFastProbe = false;
                    android.util.Log.i("SecureKeyboard.Autocorrect",
                            "NOISE label=" + mode + " trials=" + total + " replaced=" + replaced
                                    + " sample=" + sample);
                    return;
                }
                final String word = words.get(wordIndex);
                final int repeats = Math.max(1, trials);
                total++;
                android.util.Log.i("SecureKeyboard.Autocorrect",
                        "NOISE progress label=" + mode + " n=" + total + " word=" + word);
                mInputLogic.lastProbeCommit = null;
                final helium314.keyboard.keyboard.TapNoise.Stream noise =
                        new helium314.keyboard.keyboard.TapNoise.Stream(
                                helium314.keyboard.keyboard.TapNoise.INSTANCE.trialSeed(seed, word, trial));
                for (int i = 0; i < word.length(); ) {
                    final int cp = word.codePointAt(i);
                    final helium314.keyboard.keyboard.Key key = keyFor(keyboard, cp);
                    final int width = key == null ? keyboard.mMostCommonKeyWidth : key.getWidth();
                    final int[] off = centerOnly ? new int[] {0, 0} : noise.offset(Math.max(1, width));
                    final int x = (key == null ? 0 : key.getX() + key.getWidth() / 2) + off[0];
                    final int y = (key == null ? 0 : key.getY() + key.getHeight() / 2) + off[1];
                    final helium314.keyboard.keyboard.Key hit = key == null ? null : view.detectHitKey(x, y);
                    final int code = (hit != null && hit.getCode() > 0) ? hit.getCode() : cp;
                    onEvent(helium314.keyboard.event.Event.createSoftwareKeypressEvent(code, 0, x, y, false));
                    i += Character.charCount(cp);
                }
                mKeyboardActionListener.onCodeInput(
                        helium314.keyboard.latin.common.Constants.CODE_SPACE, sx, sy, false);
                final String commit = mInputLogic.lastProbeCommit == null
                        ? "" : mInputLogic.lastProbeCommit;
                final String got = commit.replaceAll("[^A-Za-z]", "").toLowerCase(java.util.Locale.ROOT);
                if (!got.equals(word.toLowerCase(java.util.Locale.ROOT))) {
                    replaced++;
                    if (sample.length() < 180) {
                        sample.append(word).append("->").append(got.isEmpty() ? "missing" : got).append(' ');
                    }
                }
                final android.view.inputmethod.InputConnection ic = getCurrentInputConnection();
                if (ic != null) ic.deleteSurroundingText(80, 0);
                trial++;
                if (trial >= repeats) {
                    trial = 0;
                    wordIndex++;
                }
                mHandler.post(this);
            }
        });
    }

    private void typeProbeCode(final int code) {
        final helium314.keyboard.keyboard.Keyboard keyboard = mKeyboardSwitcher.getKeyboard();
        final helium314.keyboard.keyboard.Key key = keyboard == null ? null : keyFor(keyboard, code);
        final int x = key == null ? helium314.keyboard.latin.common.Constants.NOT_A_COORDINATE : key.getX() + key.getWidth() / 2;
        final int y = key == null ? helium314.keyboard.latin.common.Constants.NOT_A_COORDINATE : key.getY() + key.getHeight() / 2;
        mKeyboardActionListener.onCodeInput(code, x, y, false);
    }

    /** Types [word] through the real key path, each letter at that key's center, then a space. */
    public void injectProbeWord(final String word) {
        injectProbeWord(word, 0);
    }

    private void injectProbeWord(final String word, final int attempt) {
        final helium314.keyboard.keyboard.Keyboard keyboard = mKeyboardSwitcher.getKeyboard();
        final helium314.keyboard.keyboard.MainKeyboardView view = mKeyboardSwitcher.getMainKeyboardView();
        if (keyboard == null || view == null) {
            if (attempt < 25) {
                mHandler.postDelayed(() -> injectProbeWord(word, attempt + 1), 200);
            } else {
                android.util.Log.i("SecureKeyboard.Autocorrect", "probe keyboard not ready word=" + word);
            }
            return;
        }
        logAutocorrectState();
        logKeyLayout();
        android.util.Log.i("SecureKeyboard.Autocorrect", "probe=" + word);
        for (int i = 0; i < word.length(); ) {
            final int cp = word.codePointAt(i);
            final helium314.keyboard.keyboard.Key key = keyFor(keyboard, cp);
            final int x = key == null ? helium314.keyboard.latin.common.Constants.NOT_A_COORDINATE : key.getX() + key.getWidth() / 2;
            final int y = key == null ? helium314.keyboard.latin.common.Constants.NOT_A_COORDINATE : key.getY() + key.getHeight() / 2;
            mKeyboardActionListener.onCodeInput(cp, x, y, false);
            i += Character.charCount(cp);
        }
        final helium314.keyboard.keyboard.Key space = keyboard.getKey(helium314.keyboard.latin.common.Constants.CODE_SPACE);
        final int sx = space == null ? 0 : space.getX() + space.getWidth() / 2;
        final int sy = space == null ? 0 : space.getY() + space.getHeight() / 2;
        mKeyboardActionListener.onCodeInput(helium314.keyboard.latin.common.Constants.CODE_SPACE, sx, sy, false);
    }

    private static helium314.keyboard.keyboard.Key keyFor(
            final helium314.keyboard.keyboard.Keyboard keyboard, final int codePoint) {
        final helium314.keyboard.keyboard.Key direct = keyboard.getKey(codePoint);
        if (direct != null) return direct;
        if (Character.isLetter(codePoint)) {
            final int other = Character.isUpperCase(codePoint)
                    ? Character.toLowerCase(codePoint) : Character.toUpperCase(codePoint);
            return keyboard.getKey(other);
        }
        return null;
    }

    /** Screen center of every letter, plus shift, space, delete, and the mic/Send key. */
    public void logKeyLayout() {
        logKeyLayout(0);
    }

    private void logKeyLayout(final int attempt) {
        final helium314.keyboard.keyboard.MainKeyboardView view = mKeyboardSwitcher.getMainKeyboardView();
        final helium314.keyboard.keyboard.Keyboard keyboard = view == null ? null : view.getKeyboard();
        if (view == null || keyboard == null || view.getWidth() <= 0) {
            if (view != null && attempt == 0) {
                view.addOnLayoutChangeListener(new android.view.View.OnLayoutChangeListener() {
                    @Override
                    public void onLayoutChange(android.view.View v, int left, int top, int right, int bottom,
                            int oldLeft, int oldTop, int oldRight, int oldBottom) {
                        if (v.getWidth() <= 0) return;
                        v.removeOnLayoutChangeListener(this);
                        logKeyLayout(0);
                    }
                });
            }
            if (attempt < 80) mHandler.postDelayed(() -> logKeyLayout(attempt + 1), 100);
            else android.util.Log.i("SecureKeyboard.Layout",
                    "key=none width=" + (view == null ? -1 : view.getWidth()));
            return;
        }
        if (layoutReport(view, keyboard) == null) return;
        android.util.Log.i("SecureKeyboard.Layout", "ready");
    }

    /**
     * Geometry only: the keyboard view's screen origin and each key as code, x, y, w, h.
     * Screen position is the view's location plus the key's position inside it.
     * No labels, and nothing the user typed.
     */
    private String layoutReport(final helium314.keyboard.keyboard.MainKeyboardView view,
            final helium314.keyboard.keyboard.Keyboard keyboard) {
        if (view.getWidth() <= 0 || view.getHeight() <= 0 || keyboard == null) return null;
        final StringBuilder report = new StringBuilder();
        final int[] origin = new int[2];
        try {
            view.getLocationOnScreen(origin);
        } catch (final Exception ignored) {
            origin[0] = 0;
            origin[1] = 0;
        }
        report.append("view x=").append(origin[0]).append(" y=").append(origin[1])
                .append(" w=").append(view.getWidth()).append(" h=").append(view.getHeight()).append('\n');
        for (final helium314.keyboard.keyboard.Key key : keyboard.getSortedKeys()) {
            report.append("key code=").append(key.getCode())
                    .append(" x=").append(origin[0] + key.getX())
                    .append(" y=").append(origin[1] + key.getY())
                    .append(" w=").append(key.getWidth())
                    .append(" h=").append(key.getHeight()).append('\n');
        }
        if (hasSuggestionStripView()) {
            final int[] voice = mSuggestionStripView.voiceKeyScreenRect();
            if (voice != null) {
                report.append("voice x=").append(voice[0]).append(" y=").append(voice[1])
                        .append(" w=").append(voice[2] - voice[0])
                        .append(" h=").append(voice[3] - voice[1]).append('\n');
            }
        }
        return report.toString();
    }

    @Override
    protected void dump(final java.io.FileDescriptor fd, final java.io.PrintWriter writer, final String[] args) {
        final helium314.keyboard.keyboard.MainKeyboardView view = mKeyboardSwitcher.getMainKeyboardView();
        if (view != null && view.getWidth() <= 0) view.post(() -> { view.requestLayout(); view.invalidate(); });
        final helium314.keyboard.keyboard.Keyboard keyboard = view == null ? null : view.getKeyboard();
        final String report = (view == null || keyboard == null) ? null : layoutReport(view, keyboard);
        writer.println("SK_LAYOUT begin");
        writer.print(report == null ? "height=0\n" : report);
        writer.println("SK_LAYOUT end");
    }

    private void logAutocorrectState() {
        final helium314.keyboard.latin.settings.SettingsValues values = mSettings.getCurrent();
        if (values == null) return;
        android.util.Log.i("SecureKeyboard.Autocorrect",
                "enabled=" + values.mAutoCorrectEnabled
                        + " autocap=" + values.mAutoCap
                        + " threshold=" + values.mAutoCorrectionThreshold);
        if (mDictionaryFacilitator instanceof helium314.keyboard.latin.DictionaryFacilitatorImpl) {
            ((helium314.keyboard.latin.DictionaryFacilitatorImpl) mDictionaryFacilitator)
                    .logMainDictionary("SecureKeyboard.Autocorrect");
        }
    }

    /** Observed by tests. Mic until a read shows real text. */
    public static boolean voiceKeyIsSendForTest;

    private int mVoiceProbeTries;
    private final Runnable mVoiceProbe = this::updateVoiceKeyMode;

    /** Mic until a read shows real text. Blank, zero-width, and a late read stay the mic. */
    private void updateVoiceKeyMode() {
        final int occupancy = mInputLogic.mConnection.fieldOccupancy();
        final boolean send = occupancy == RichInputConnection.FIELD_TEXT
                && bigKeyCanSend(getCurrentInputEditorInfo());
        voiceKeyIsSendForTest = send;
        if (hasSuggestionStripView()) mSuggestionStripView.setVoiceKeySendMode(send);
        android.util.Log.i("SecureKeyboard.Send", "face=" + (send ? "send" : "mic") + " occupancy=" + occupancy);
        // X reports the field a moment after the keyboard opens. Look again, then once more.
        final boolean unreadable = mInputLogic.mConnection.wasTextUnreadable();
        if (occupancy == RichInputConnection.FIELD_UNKNOWN && mVoiceProbeTries < 4) {
            mVoiceProbeTries++;
            mHandler.removeCallbacks(mVoiceProbe);
            mHandler.postDelayed(mVoiceProbe, 150);
        } else if (!unreadable) {
            mVoiceProbeTries = 0;
        }
    }

    /**
     * The big key stays the mic in a multiline box with no action where only the app's own
     * button sends: a mail body (Zoho Mail, Gmail and others), X compose, Shopee chat. See NoSendFields.
     */
    private boolean bigKeyCanSend(final android.view.inputmethod.EditorInfo ei) {
        if (ei == null) return true;
        final String pkg = ei.packageName == null ? null : ei.packageName.toString();
        if (pkg != null && pkg.equals(getPackageName())) return true;
        final String route = helium314.keyboard.voice.DictationSendPolicy.INSTANCE.routeName(
                ei.imeOptions, ei.inputType, ei.actionId, ei.actionLabel != null);
        return !helium314.keyboard.voice.NoSendFields.INSTANCE.blocked(
                null, pkg, route, ei.imeOptions, ei.inputType);
    }

    public void onPushToTalkRelease() {
        mHoldDown = false;
        if (mDictationRunning && hasSuggestionStripView()) mSuggestionStripView.setVoiceKeyFinishing(true);
        mPushToTalk.onRelease();
        mPushToTalkGesture = false; // also covers a slide off the key, which produces no key event
    }

    private helium314.keyboard.voice.DictationWordLearner mDictationWordLearner;

    private helium314.keyboard.voice.DictationWordLearner dictationWordLearner() {
        if (mDictationWordLearner == null)
            mDictationWordLearner = new helium314.keyboard.voice.DictationWordLearner(getFilesDir());
        return mDictationWordLearner;
    }

    /** Dictation words are learned only where typing is: not in incognito, password or no-learning fields. */
    private boolean dictationLearningAllowed() {
        final SettingsValues sv = mSettings.getCurrent();
        if (sv == null || sv.mIncognitoModeEnabled || !sv.mUsePersonalizedDicts) return false;
        // The personal dictation word list is English only.
        if (!"en".equals(helium314.keyboard.voice.DictationLanguage.getLastSessionLanguage())) return false;
        return !sv.mInputAttributes.mIsPasswordField && !sv.mInputAttributes.mNoLearning;
    }

    /**
     * Learn the words of the last dictated phrase if it is still in the field (not undone or
     * deleted). Called before the next dictation, before a send, and when the field closes.
     */
    /** Set by tests: the last "Hold Enter for ..." hint. */
    public static String enterHintForTest;

    /**
     * Enter was tapped in a one-line box (URL bar, search box, form field) where a new line
     * cannot go. Say how to run the box's action instead of doing nothing.
     */
    public void showEnterHoldHint(final int action) {
        final int res;
        switch (action) {
            case EditorInfo.IME_ACTION_GO: res = R.string.label_go_key; break;
            case EditorInfo.IME_ACTION_SEARCH: res = R.string.label_search_key; break;
            case EditorInfo.IME_ACTION_SEND: res = R.string.label_send_key; break;
            case EditorInfo.IME_ACTION_NEXT: res = R.string.label_next_key; break;
            case EditorInfo.IME_ACTION_DONE: res = R.string.label_done_key; break;
            case EditorInfo.IME_ACTION_PREVIOUS: res = R.string.label_previous_key; break;
            default: res = 0;
        }
        final EditorInfo info = getCurrentInputEditorInfo();
        final String name = res != 0 ? getString(res)
                : info != null && info.actionLabel != null ? info.actionLabel.toString() : getString(R.string.label_done_key);
        final String hint = getString(R.string.enter_hold_for_action, name);
        enterHintForTest = hint;
        android.util.Log.i("SecureKeyboard.Enter", "hint " + hint);
        android.widget.Toast.makeText(this, hint, android.widget.Toast.LENGTH_SHORT).show();
        final MainKeyboardView view = mKeyboardSwitcher.getMainKeyboardView();
        if (view != null) view.announceForAccessibility(hint);
    }

    public void confirmDictatedWords() {
        final helium314.keyboard.voice.DictationWordLearner learner = mDictationWordLearner;
        if (learner == null || !learner.getHasPending()) return;
        if (!dictationLearningAllowed()) {
            learner.drop();
            return;
        }
        final android.view.inputmethod.InputConnection ic = getCurrentInputConnection();
        try {
            learner.confirm(ic == null ? null : ic.getTextBeforeCursor(4000, 0));
        } catch (RuntimeException e) {
            learner.drop();
        }
    }

    private void noteDictatedForLearning(@NonNull final String inserted) {
        if (!dictationLearningAllowed()) return;
        final java.io.File dir = getFilesDir();
        final DictionaryFacilitator facilitator = mDictionaryFacilitator;
        dictationWordLearner().onCommitted(inserted, word ->
                facilitator != null && facilitator.isValidSpellingWord(word)
                        && !app.securekeyboard.asr.DictationVocabulary.INSTANCE.contains(dir, word));
    }

    /** Inserts text recognised on device by the push-to-talk service. */
    public void onDictatedText(@NonNull final String text) {
        confirmDictatedWords();
        final android.view.inputmethod.InputConnection ic = getCurrentInputConnection();
        String toInsert = helium314.keyboard.voice.SpokenPunctuation.INSTANCE.apply(text.trim());
        if (toInsert.isEmpty()) return;
        if (mDictationRunning && !mHoldDown && !mHoldText.isEmpty()) {
            // After release, the tail decode can repeat the sentence just typed. Keep only what is new.
            toInsert = app.securekeyboard.asr.DictationPipeline.INSTANCE.dropRepeatedTail(mHoldText, toInsert).trim();
            if (toInsert.isEmpty()) {
                helium314.keyboard.voice.DictationLog.INSTANCE.add(this, "tail repeated the last words, dropped");
                return;
            }
        }
        if (mDropLateDictation) {
            // The app sent and cleared the box (see onFieldClearedByApp). Drop the late words only
            // while the box is still empty; if anything is in it now, it was not a send.
            final CharSequence before = ic == null ? null : ic.getTextBeforeCursor(1, 0);
            final CharSequence after = ic == null ? null : ic.getTextAfterCursor(1, 0);
            final boolean empty = (before == null || before.length() == 0) && (after == null || after.length() == 0);
            if (empty) return;
            mDropLateDictation = false;
        }
        // A hold that was only "period" or "comma": the mark goes right after the last word.
        final boolean markOnly = ".,?!".indexOf(toInsert.charAt(0)) >= 0;
        if (ic == null) {
            android.widget.Toast.makeText(this, "No text field to type into", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        // Finish the word under the cursor first. commitText replaces an active composing span,
        // which would drop that word or, if a suggestion update lands mid-insert, part of the dictation.
        mInputLogic.commitComposingForDictation(mSettings.getCurrent());
        if (ic != null) {
            final CharSequence before = ic.getTextBeforeCursor(1, 0);
            if (markOnly) {
                if (before != null && before.length() == 1 && before.charAt(0) == ' ') ic.deleteSurroundingText(1, 0);
            } else if (toInsert.charAt(0) == '\n') {
                // A new line goes right after the last word.
            } else if (before != null && before.length() == 1 && !Character.isWhitespace(before.charAt(0)))
                toInsert = " " + toInsert;
        }
        onTextInput(toInsert);
        // onTextInput opens a composing span and queues a suggestion pass. Cancel both
        // before they can write the dictated words back after the app clears the field.
        mHandler.cancelUpdateSuggestionStrip();
        mHandler.cancelResumeSuggestions();
        mInputLogic.commitComposingKeepingText();
        if (!toInsert.trim().isEmpty()) {
            mInputLogic.mConnection.noteOwnInsert();
            noteDictatedForLearning(toInsert);
            mDictatedThisHold = true;
            mHoldText = (mHoldText + " " + toInsert.trim()).trim();
            if (mHoldText.length() > 600) mHoldText = mHoldText.substring(mHoldText.length() - 600);
        }
        updateVoiceKeyMode();
    }

    public void onTextInput(@Nullable String rawText) {
        if (rawText == null) return;
        // TODO: have the keyboard pass the correct key code when we need it.
        Event event = Event.createSoftwareTextEvent(rawText, KeyCode.MULTIPLE_CODE_POINTS, null);
        InputTransaction completeInputTransaction = mInputLogic.onTextInput(mSettings.getCurrent(),
            event, mKeyboardSwitcher.getKeyboardCapsMode(), mHandler);
        updateStateAfterInputTransaction(completeInputTransaction);
        updateVoiceKeyMode();
        mInputLogic.restartSuggestionsOnWordTouchedByCursor(mSettings.getCurrent());
        mKeyboardSwitcher.onEvent(event, getCurrentAutoCapsState(), getCurrentRecapitalizeState());
    }

    public void onStartBatchInput() {
        mInputLogic.onStartBatchInput(mSettings.getCurrent(), mKeyboardSwitcher, mHandler);
        mGestureConsumer.onGestureStarted(mRichImm.getCurrentSubtypeLocale(), mKeyboardSwitcher.getKeyboard());
    }

    public void onUpdateBatchInput(final InputPointers batchPointers) {
        mInputLogic.onUpdateBatchInput(batchPointers);
    }

    public void onEndBatchInput(final InputPointers batchPointers) {
        mInputLogic.onEndBatchInput(batchPointers);
        updateVoiceKeyMode();
        mGestureConsumer.onGestureCompleted(batchPointers);
    }

    public void onCancelBatchInput() {
        mInputLogic.onCancelBatchInput(mHandler);
        mGestureConsumer.onGestureCanceled();
    }

    /**
     * To be called after the InputLogic has gotten a chance to act on the suggested words by the
     * IME for the full gesture, possibly updating the TextView to reflect the first suggestion.
     * <p>
     * This method must be run on the UI Thread.
     * @param suggestedWords suggested words by the IME for the full gesture.
     */
    public void onTailBatchInputResultShown(final SuggestedWords suggestedWords) {
        mGestureConsumer.onImeSuggestionsProcessed(suggestedWords,
                mInputLogic.getComposingStart(), mInputLogic.getComposingLength(),
                mDictionaryFacilitator);
    }

    // This method must run on the UI Thread.
    private void showGesturePreviewAndSetSuggestions(@NonNull SuggestedWords suggestedWords, boolean dismissGestureFloatingPreviewText) {
        setSuggestions(suggestedWords);
        MainKeyboardView mainKeyboardView = mKeyboardSwitcher.getMainKeyboardView();
        if (mainKeyboardView != null)
            mainKeyboardView.showGestureFloatingPreviewText(suggestedWords, dismissGestureFloatingPreviewText);
    }

    public boolean hasSuggestionStripView() {
        return null != mSuggestionStripView;
    }

    private void setSuggestedWords(SuggestedWords suggestedWords) {
        SettingsValues currentSettingsValues = mSettings.getCurrent();
        mInputLogic.setSuggestedWords(suggestedWords);
        // TODO: Modify this when we support suggestions with hard keyboard
        if (!hasSuggestionStripView()) {
            return;
        }
        if (!onEvaluateInputViewShown()) {
            return;
        }

        boolean noSuggestionsFromDictionaries = suggestedWords.isEmpty()
                || suggestedWords instanceof PunctuationSuggestions
                || suggestedWords.getInputStyle() == InputStyle.APPLICATION_SPECIFIED;

        if (currentSettingsValues.mSuggestionsEnabled
                || currentSettingsValues.mInputAttributes.mApplicationSpecifiedCompletionOn
                // We should clear the contextual strip if there is no suggestion from dictionaries.
                || noSuggestionsFromDictionaries) {
            mSuggestionStripView.setSuggestions(suggestedWords,
                    mRichImm.getCurrentSubtype().isRtlSubtype());
            // Auto hide the toolbar if dictionary suggestions are available
            if (currentSettingsValues.mAutoHideToolbar && !noSuggestionsFromDictionaries) {
                mSuggestionStripView.setToolbarVisibility(false);
            }
        }
    }

    @Override
    public void setSuggestions(final SuggestedWords suggestedWords) {
        if (suggestedWords.isEmpty()) {
            // avoids showing clipboard suggestion when starting gesture typing
            // should be fine, as there will be another suggestion in a few ms
            // (but not a great style to avoid this visual glitch, maybe revert this commit and replace with sth better)
            if (suggestedWords.getInputStyle() != InputStyle.UPDATE_BATCH)
                setNeutralSuggestionStrip();
        } else {
            setSuggestedWords(suggestedWords);
        }
        // Cache the auto-correction in accessibility code so we can speak it if the user
        // touches a key that will insert it.
        AccessibilityUtils.Companion.getInstance().setAutoCorrection(suggestedWords);
    }

    @Override
    public void showSuggestionStrip() {
        if (hasSuggestionStripView()) {
            mSuggestionStripView.setToolbarVisibility(false);
        }
    }

    // Called from {@link SuggestionStripView} through the {@link SuggestionStripView#Listener}
    // interface
    @Override
    public void pickSuggestionManually(SuggestedWordInfo suggestionInfo) {
        InputTransaction completeInputTransaction = mInputLogic.onPickSuggestionManually(
                mSettings.getCurrent(), suggestionInfo, mKeyboardSwitcher.getKeyboardCapsMode(), mHandler);
        updateStateAfterInputTransaction(completeInputTransaction);
        updateVoiceKeyMode();
    }

    /**
     *  Checks if a recent clipboard suggestion is available. If available, it is set in suggestion strip.
     *  returns whether a clipboard suggestion has been set.
     */
    public boolean tryShowClipboardSuggestion() {
        if (!hasSuggestionStripView()) return false;
        View clipboardView = mClipboardHistoryManager.getClipboardSuggestionView(getCurrentInputEditorInfo(), mSuggestionStripView);
        if (clipboardView != null) {
            mSuggestionStripView.setExternalSuggestionView(clipboardView, false);
            return true;
        }
        return false;
    }

    // This will first try showing a clipboard suggestion. On success, the toolbar will be hidden
    // if the "Auto hide toolbar" is enabled. Otherwise, an empty suggestion strip (if prediction
    // is enabled) or punctuation suggestions (if it's disabled) will be set.
    // Then, the toolbar will be shown automatically if the relevant setting is enabled
    // and there is a selection of text or it's the start of a line.
    @Override
    public void setNeutralSuggestionStrip() {
        final SettingsValues currentSettings = mSettings.getCurrent();
        if (tryShowClipboardSuggestion()) {
            // clipboard suggestion has been set
            if (hasSuggestionStripView() && currentSettings.mAutoHideToolbar)
                mSuggestionStripView.setToolbarVisibility(false);
            return;
        }
        final SuggestedWords neutralSuggestions = currentSettings.mSuggestPunctuation
                ? currentSettings.mPunctuationSuggestions
                : SuggestedWords.getEmptyInstance();
        setSuggestedWords(neutralSuggestions);
        if (hasSuggestionStripView() && currentSettings.mAutoShowToolbar) {
            final int codePointBeforeCursor = mInputLogic.mConnection.getCodePointBeforeCursor();
            if (mInputLogic.mConnection.hasSelection()
                    || codePointBeforeCursor == Constants.NOT_A_CODE
                    || codePointBeforeCursor == Constants.CODE_ENTER) {
                mSuggestionStripView.setToolbarVisibility(true);
            }
        }
    }

    @Override
    public void removeSuggestion(final String word) {
        mDictionaryFacilitator.removeWord(word);
    }

    @Override
    public void removeExternalSuggestions() {
        setNeutralSuggestionStrip();
        mHandler.postResumeSuggestions(false);
    }

    private void loadKeyboard() {
        // Since we are switching languages, the most urgent thing is to let the keyboard graphics
        // update. LoadKeyboard does that, but we need to wait for buffer flip for it to be on
        // the screen. Anything we do right now will delay this, so wait until the next frame
        // before we do the rest, like reopening dictionaries and updating suggestions. So we
        // post a message.
        mHandler.postReopenDictionaries();
        loadSettings();
        if (mKeyboardSwitcher.getMainKeyboardView() != null) {
            // Reload keyboard because the current language has been changed.
            mKeyboardSwitcher.reloadMainKeyboard();
        }
    }

    /**
     * After an input transaction has been executed, some state must be updated. This includes
     * the shift state of the keyboard and suggestions. This method looks at the finished
     * inputTransaction to find out what is necessary and updates the state accordingly.
     * @param inputTransaction The transaction that has been executed.
     */
    private void updateStateAfterInputTransaction(final InputTransaction inputTransaction) {
        updateVoiceKeyMode();
        switch (inputTransaction.getRequiredShiftUpdate()) {
            case InputTransaction.SHIFT_UPDATE_LATER -> mHandler.postUpdateShiftState();
            case InputTransaction.SHIFT_UPDATE_NOW -> mKeyboardSwitcher
                    .updateShiftState(getCurrentAutoCapsState(), getCurrentRecapitalizeState());
            default -> {
            } // SHIFT_NO_UPDATE
        }
        if (inputTransaction.requiresUpdateSuggestions()) {
            InputStyle inputStyle;
            if (inputTransaction.getEvent().isSuggestionStripPress()) {
                // Suggestion strip press: no input.
                inputStyle = InputStyle.NONE;
            } else if (inputTransaction.getEvent().isGesture()) {
                inputStyle = InputStyle.TAIL_BATCH;
            } else {
                inputStyle = InputStyle.TYPING;
            }
            mHandler.postUpdateSuggestionStrip(inputStyle);
        }
        if (inputTransaction.didAffectContents()) {
            mSubtypeState.setCurrentSubtypeHasBeenUsed();
        }
    }

    public void hapticAndAudioFeedback(int code, int repeatCount, HapticEvent hapticEvent) {
        MainKeyboardView keyboardView = mKeyboardSwitcher.getMainKeyboardView();
        if (keyboardView != null && keyboardView.isInDraggingFinger()) {
            // No need to feedback while finger is dragging.
            return;
        }
        if (repeatCount > 0) {
            // No need to feedback when repeat delete/cursor keys will have no effect.
            switch (code) {
            case KeyCode.DELETE, KeyCode.ARROW_LEFT, KeyCode.ARROW_UP, KeyCode.WORD_LEFT, KeyCode.PAGE_UP:
                if (!mInputLogic.mConnection.canDeleteCharacters())
                    return;
                break;
            case KeyCode.ARROW_RIGHT, KeyCode.ARROW_DOWN, KeyCode.WORD_RIGHT, KeyCode.PAGE_DOWN:
                if (!mInputLogic.mConnection.hasTextAfterCursor())
                    return;
                break;
            }
            // TODO: Use event time that the last feedback has been generated instead of relying on a repeat count to thin out feedback.
            //  this should be handled in AudioAndHapticFeedbackManager
            if (repeatCount % PERIOD_FOR_AUDIO_AND_HAPTIC_FEEDBACK_IN_KEY_REPEAT == 0) {
                return;
            }
        }
        AudioAndHapticFeedbackManager feedbackManager = AudioAndHapticFeedbackManager.getInstance();
        feedbackManager.performHapticFeedback(keyboardView, hapticEvent);
        feedbackManager.performAudioFeedback(code, hapticEvent);
    }

    // Hooks for hardware keyboard
    @Override
    public boolean onKeyDown(final int keyCode, final KeyEvent keyEvent) {
        if (mKeyboardActionListener.onKeyDown(keyCode, keyEvent))
            return true;
        return super.onKeyDown(keyCode, keyEvent);
    }

    @Override
    public boolean onKeyUp(final int keyCode, final KeyEvent keyEvent) {
        if (mKeyboardActionListener.onKeyUp(keyCode, keyEvent))
            return true;
        return super.onKeyUp(keyCode, keyEvent);
    }

    // todo: onKeyDown and onKeyUp are the main events we are interested in. There are two more events
    //  related to handling of hardware key events that we may want to implement in the future:
    //  boolean onKeyLongPress(final int keyCode, final KeyEvent event);
    //  boolean onKeyMultiple(final int keyCode, final int count, final KeyEvent event);

    public ClipboardHistoryManager getClipboardHistoryManager() {
        return mClipboardHistoryManager;
    }

    public void launchSettings() {
        launchSettings(null);
    }

    /** Opens settings. [startDestination] is a [helium314.keyboard.settings.SettingsDestination] route, or null for the main screen. */
    public void launchSettings(@Nullable String startDestination) {
        mInputLogic.commitTyped(mSettings.getCurrent(), LastComposedWord.NOT_A_SEPARATOR);
        requestHideSelf(0);
        closeMainKeyboard();
        Intent intent = new Intent();
        intent.setClass(LatinIME.this, SettingsActivity2.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (startDestination != null)
            intent.putExtra(helium314.keyboard.settings.SettingsDestination.EXTRA_START, startDestination);
        startActivity(intent);
    }

    /** Opens the system picker for a plus-menu attachment. The activity is not exported. */
    public void launchAttach(final String mode) {
        helium314.keyboard.latin.attach.AttachBridge.INSTANCE.setListener(result -> {
            handleAttachResult(result);
            return kotlin.Unit.INSTANCE;
        });
        final android.content.Intent intent = new android.content.Intent(this, helium314.keyboard.latin.attach.AttachPickerActivity.class);
        intent.putExtra(helium314.keyboard.latin.attach.AttachPickerActivity.EXTRA_MODE, mode);
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION | android.content.Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        startActivity(intent);
    }

    /** Location is not offered. A leftover plus-menu key must not ask for a permission. */
    public void launchLocation() {
        if (mDisplayContext != null) {
            android.widget.Toast.makeText(mDisplayContext, R.string.location_unavailable, android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void handleAttachResult(final helium314.keyboard.latin.attach.AttachResult result) {
        if (result instanceof helium314.keyboard.latin.attach.AttachResult.Text) {
            onTextInput(((helium314.keyboard.latin.attach.AttachResult.Text) result).getText());
            return;
        }
        if (!(result instanceof helium314.keyboard.latin.attach.AttachResult.File)) return;
        final helium314.keyboard.latin.attach.AttachResult.File file =
                (helium314.keyboard.latin.attach.AttachResult.File) result;
        try {
            final android.view.inputmethod.EditorInfo ei = getCurrentInputEditorInfo();
            final String[] mimes = ei == null ? null : androidx.core.view.inputmethod.EditorInfoCompat.getContentMimeTypes(ei);
            if (ei == null || !helium314.keyboard.latin.attach.AttachCommit.INSTANCE.accepts(mimes, file.getMime())) {
                android.widget.Toast.makeText(this, helium314.keyboard.latin.R.string.attach_not_accepted, android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            final android.view.inputmethod.InputConnection ic = getCurrentInputConnection();
            if (ic == null) return;
            final androidx.core.view.inputmethod.InputContentInfoCompat info =
                    new androidx.core.view.inputmethod.InputContentInfoCompat(
                            file.getUri(),
                            new android.content.ClipDescription("", new String[]{file.getMime()}),
                            null);
            mInputLogic.mConnection.commitContent(info, ei);
        } finally {
            file.getCacheFile().delete();
        }
    }

    public void launchTextReplacements() {
        launchSettings(helium314.keyboard.settings.SettingsDestination.TextReplacement);
    }

    private void closeMainKeyboard() {
        MainKeyboardView mainKeyboardView = mKeyboardSwitcher.getMainKeyboardView();
        if (mainKeyboardView != null) {
            mainKeyboardView.closing();
        }
    }

    public void launchEmojiSearch() {
        Log.d(EmojiSearchActivityKt.TAG, "before activity launch");
        startActivity(new Intent().setClass(this, EmojiSearchActivity.class)
                          .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
    }

    public boolean isEmojiSearch() {
        return getEmojiSearchActivityHeight() > 0;
    }

    public int getEmojiSearchActivityHeight() {
        return EmojiSearchActivity.Companion.decodePrivateImeOptions(getCurrentInputEditorInfo()).height();
    }

    // slightly modified from Simple Keyboard: https://github.com/rkkr/simple-keyboard/blob/master/app/src/main/java/rkr/simplekeyboard/inputmethod/latin/LatinIME.java
    // todo: see also the comment for clearNavigationBarColor
    private void setNavigationBarColor() {
        final SettingsValues settingsValues = mSettings.getCurrent();
        if (!settingsValues.mCustomNavBarColor)
            return;
        final int color = settingsValues.mColors.get(ColorType.NAVIGATION_BAR);
        final Window window = getWindow().getWindow();
        if (window == null)
            return;
        mOriginalNavBarColor = window.getNavigationBarColor();
        window.setNavigationBarColor(color);

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
            return;
        final View view = window.getDecorView();
        mOriginalNavBarFlags = view.getSystemUiVisibility();
        if (ColorUtilKt.isBrightColor(color)) {
            view.setSystemUiVisibility(mOriginalNavBarFlags | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        } else {
            view.setSystemUiVisibility(mOriginalNavBarFlags & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    // todo: at API >= 35 we should rather draw a background behind the bars
    //  see https://developer.android.com/reference/android/view/Window#setNavigationBarColor(int)
    //  plus it needs someone with a new enough OS
    private void clearNavigationBarColor() {
        final SettingsValues settingsValues = mSettings.getCurrent();
        if (!settingsValues.mCustomNavBarColor)
            return;
        final Window window = getWindow().getWindow();
        if (window == null) {
            return;
        }
        window.setNavigationBarColor(mOriginalNavBarColor);

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
            return;
        final View view = window.getDecorView();
        view.setSystemUiVisibility(mOriginalNavBarFlags);
    }

    // On HUAWEI devices with Android 12: a white bar may appear in landscape mode (issue #231)
    // We therefore need to make the color of the status bar transparent
    @SuppressWarnings("deprecation") // this is specifically for Android S, where setStatusBarColor is not deprecated
    private void workaroundForHuaweiStatusBarIssue() {
        Window window = getWindow().getWindow();
        if (window == null) {
            return;
        }
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.S && Build.MANUFACTURER.equals("HUAWEI")) {
            window.setStatusBarColor(Color.TRANSPARENT);
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // deallocateMemory already always called on hiding (with a short delay)
        if (level > TRIM_MEMORY_BACKGROUND) {
            KeyboardLayoutSet.Companion.onSystemLocaleChanged(); // clears caches, nothing else
            mKeyboardSwitcher.trimMemory();
        }
    }

    public void setGestureDataGatheringMode(EditorInfo editorInfo, boolean restarting) {
        // Gesture data is never collected or shared. Keep the normal dictionary.
        GestureDataGatheringKt.useBackgroundGathering = false;
        if (mOriginalDictionaryFacilitator != null)
            mDictionaryFacilitator = mOriginalDictionaryFacilitator;
        mKeyboardSwitcher.setBackgroundGatheringIndicator(false, false, false);
        mInputLogic.setFacilitator(mDictionaryFacilitator);
    }
}
