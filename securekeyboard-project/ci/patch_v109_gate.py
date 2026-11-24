#!/usr/bin/env python3
"""Add the Gate 2 measurement hook to a clean a57dd827 tree.

The autocorrect code stays that commit's. The hook only types the corpus
while the probe string is set, and shortens the suggestion wait during that run.
"""
from __future__ import annotations

import sys
from pathlib import Path

HOST = r'''
    public static volatile boolean sGateMeasure;
    private boolean mGate2Armed;

    private void scheduleGate2(final android.view.inputmethod.EditorInfo editorInfo) {
        if (editorInfo == null || editorInfo.privateImeOptions == null) return;
        final String options = editorInfo.privateImeOptions;
        final String marker = "skprobe=";
        final int at = options.indexOf(marker);
        if (at < 0) return;
        final String script = options.substring(at + marker.length());
        if (!script.startsWith("gate2")) return;
        // onStartInput runs again while the corpus is typing. Starting over
        // threw away an hour of rows and the job timed out.
        if (mGate2Armed) return;
        mGate2Armed = true;
        startGate2(0, script.contains("center"));
    }

    private void startGate2(final int attempt, final boolean centerOnly) {
        final helium314.keyboard.keyboard.Keyboard keyboard = mKeyboardSwitcher.getKeyboard();
        final helium314.keyboard.keyboard.MainKeyboardView view = mKeyboardSwitcher.getMainKeyboardView();
        final boolean letters = keyboard != null && (keyboard.getKey('a') != null || keyboard.getKey('A') != null);
        if (keyboard == null || view == null || view.getWidth() <= 0 || !letters) {
            if (attempt == 0 || attempt % 10 == 0) {
                android.util.Log.i("SecureKeyboard.Gate2", "keyboard wait attempt=" + attempt
                        + " width=" + (view == null ? -1 : view.getWidth())
                        + " keyA=" + (keyboard != null && keyboard.getKey('a') != null)
                        + " keyShiftA=" + (keyboard != null && keyboard.getKey('A') != null));
            }
            if (attempt < 200) {
                mHandler.postDelayed(() -> startGate2(attempt + 1, centerOnly), 200);
            } else {
                android.util.Log.i("SecureKeyboard.Gate2", "result {\"error\":\"keyboard\"}");
            }
            return;
        }
        sGateMeasure = true;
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
            @Override public String vocabState() {
                return mDictionaryFacilitator.hasAtLeastOneInitializedMainDictionary() ? "fresh" : "loading";
            }
            @Override public int skipped() { return 0; }
            @Override public void resetSkipped() {}
            @Override public int frequency(String word) { return 0; }
            @Override public java.io.InputStream openCorpus() {
                try {
                    return getAssets().open("gate2/corpus.tsv");
                } catch (final java.io.IOException failure) {
                    throw new RuntimeException(failure);
                }
            }
            @Override public void dropVocab() {}
            @Override public void setIncognito(boolean on) {}
            @Override public void plantLearnedChoice(String typed, String chosen) {}
            @Override public void clearLearnedChoice() {}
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
                writeGateFile("gate2-words.tsv", tsv);
            }
            @Override public void writeResult(String json) {
                sGateMeasure = false;
                writeGateFile("gate2-result.json", json);
            }
        }, centerOnly);
    }

    private void writeGateFile(String name, String body) {
        try {
            final java.io.File file = new java.io.File(getFilesDir(), name);
            try (java.io.FileWriter writer = new java.io.FileWriter(file, false)) {
                writer.write(body);
            }
        } catch (final java.io.IOException ignored) {
            android.util.Log.i("SecureKeyboard.Gate2", "write failed " + name);
        }
    }

'''


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old not in text:
        raise SystemExit(f"anchor missing: {label}")
    return text.replace(old, new, 1)


def main() -> None:
    root = Path(sys.argv[1])
    ime = root / "app/src/main/java/helium314/keyboard/latin/LatinIME.java"
    logic = root / "app/src/main/java/helium314/keyboard/latin/inputlogic/InputLogic.java"
    ime_text = ime.read_text()
    ime_text = replace_once(
        ime_text,
        "    static final String TAG = LatinIME.class.getSimpleName();\n",
        "    static final String TAG = LatinIME.class.getSimpleName();\n" + HOST,
        "tag",
    )
    ime_text = replace_once(
        ime_text,
        "        if (TRACE) Debug.startMethodTracing(\"/data/trace/latinime\");\n",
        "        scheduleGate2(editorInfo);\n        if (TRACE) Debug.startMethodTracing(\"/data/trace/latinime\");\n",
        "trace",
    )
    ime.write_text(ime_text)
    logic_text = logic.read_text()
    logic_text = replace_once(
        logic_text,
        """        final SuggestedWords suggestedWords = holder.get(null,
                Constants.GET_SUGGESTED_WORDS_TIMEOUT);""",
        """        final long gateWait = LatinIME.sGateMeasure ? 80L : Constants.GET_SUGGESTED_WORDS_TIMEOUT;
        final SuggestedWords suggestedWords = holder.get(null, gateWait);""",
        "wait",
    )
    logic.write_text(logic_text)
    print("patched", root)


if __name__ == "__main__":
    main()
