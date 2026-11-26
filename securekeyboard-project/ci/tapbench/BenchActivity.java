package app.securekeyboard.tapbench;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

/** A text field the release keyboard types into. This app is not the keyboard. */
public class BenchActivity extends Activity {
    public static final String TAG = "TapBench";

    private EditText chat;
    private EditText browser;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean pair = getIntent().getBooleanExtra("pair", false);
        chat = buildField(getIntent().getStringExtra("mode"));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        Button focusBrowser = new Button(this);
        focusBrowser.setText("focus-browser");
        focusBrowser.setContentDescription("focus-browser");
        focusBrowser.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                EditText target = browser != null ? browser : chat;
                target.requestFocus();
                InputMethodManager imm = imm();
                if (imm != null) imm.restartInput(target);
            }
        });
        Button restart = new Button(this);
        restart.setText("restart-input");
        restart.setContentDescription("restart-input");
        restart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                EditText target = chat.hasFocus() || browser == null ? chat : browser;
                target.requestFocus();
                InputMethodManager imm = imm();
                if (imm != null) imm.restartInput(target);
            }
        });
        column.addView(focusBrowser);
        column.addView(restart);
        if ("whatsapp".equals(getIntent().getStringExtra("mode"))) {
            column.setBackgroundColor(0xFF000000);
            Button send = new Button(this);
            send.setText("Send");
            send.setContentDescription("wa-send");
            send.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    chat.setText("");
                    Log.i(TAG, "TEXT=");
                }
            });
            column.addView(send);
        }
        column.addView(chat);
        if (pair) {
            browser = field("browser-field", false);
            column.addView(browser);
        }
        if (getIntent().getBooleanExtra("quiet", false)) {
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        setContentView(column);
        applyIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyIntent(intent);
    }

    private void applyIntent(Intent intent) {
        if (intent != null && "probe".equals(intent.getStringExtra("mode")) && chat != null) {
            String word = intent.getStringExtra("word");
            chat.setPrivateImeOptions("skprobe=" + (word == null ? "" : word));
            chat.setHint("skprobe=" + (word == null ? "" : word));
            chat.requestFocus();
            InputMethodManager imm = imm();
            if (imm != null) {
                imm.restartInput(chat);
                imm.showSoftInput(chat, InputMethodManager.SHOW_IMPLICIT);
            }
            return;
        }
        if (intent != null && intent.hasExtra("seed")) {
            chat.setText(intent.getStringExtra("seed"));
            Log.i(TAG, "TEXT=" + chat.getText());
        } else if (intent != null && intent.getBooleanExtra("clear", false)) {
            chat.setText("");
            if (browser != null) browser.setText("");
            Log.i(TAG, "TEXT=");
        }
        boolean quiet = intent != null && intent.getBooleanExtra("quiet", false);
        chat.requestFocus();
        if (quiet) return;
        chat.post(new Runnable() {
            @Override public void run() {
                InputMethodManager imm = imm();
                if (imm != null) imm.showSoftInput(chat, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    private EditText buildField(String mode) {
        if ("x-compose".equals(mode)) return new XComposeField(this);
        if ("grab".equals(mode) || "grab-web".equals(mode)) return grabField(false, "grab-web".equals(mode));
        if ("grab-enter".equals(mode)) return grabField(true, false);
        if ("x-empty".equals(mode)) return xEmptyField();
        if ("probe".equals(mode)) return probeField(getIntent().getStringExtra("word"));
        EditText edit = field("bench-field", true);
        if ("x-dm".equals(mode) || "whatsapp".equals(mode) || "sms".equals(mode)) {
            edit.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    | ("x-dm".equals(mode) ? 0 : EditorInfo.IME_FLAG_NO_ENTER_ACTION));
            if ("whatsapp".equals(mode)) {
                edit.setInputType(edit.getInputType() | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
                edit.setTextColor(0xFFFFFFFF);
                edit.setBackgroundColor(0xFF111111);
            }
            edit.setOnEditorActionListener(new android.widget.TextView.OnEditorActionListener() {
                @Override public boolean onEditorAction(android.widget.TextView v, int actionId, KeyEvent event) {
                    if (actionId == EditorInfo.IME_ACTION_SEND) {
                        v.setText("");
                        Log.i(TAG, "TEXT=");
                        Log.i(TAG, "ACTION=" + actionId);
                        return true;
                    }
                    return false;
                }
            });
        }
        return edit;
    }

    /** X compose: one enter key inserts several newlines, and a one-character delete does not remove them. */
    public static class XComposeField extends EditText {
        public XComposeField(android.content.Context context) {
            super(context);
            setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            setImeOptions(EditorInfo.IME_ACTION_UNSPECIFIED | EditorInfo.IME_FLAG_NO_ENTER_ACTION | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            setSingleLine(false);
            setContentDescription("bench-field");
            addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) { Log.i(TAG, "TEXT=" + s); }
            });
        }

        @Override
        public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
            InputConnection base = super.onCreateInputConnection(outAttrs);
            outAttrs.imeOptions = EditorInfo.IME_ACTION_UNSPECIFIED | EditorInfo.IME_FLAG_NO_ENTER_ACTION | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
            outAttrs.inputType = getInputType();
            return new InputConnectionWrapper(base, true) {
                @Override
                public boolean sendKeyEvent(KeyEvent event) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                        getText().insert(Math.max(0, getSelectionStart()), "\n\n\n");
                        return true;
                    }
                    return super.sendKeyEvent(event);
                }

                @Override
                public boolean deleteSurroundingText(int beforeLength, int afterLength) {
                    if (beforeLength == 1 && afterLength == 0) return true;
                    return super.deleteSurroundingText(beforeLength, afterLength);
                }
            };
        }
    }

    /**
     * X compose opens empty, then answers a moment later, and the only character is zero-width.
     * The big button has to be the mic the whole time.
     */
    /** The keyboard types [word] itself when it opens, through the composer, not a screen tap. */
    private EditText probeField(String word) {
        EditText edit = field("bench-field", true);
        String token = word == null ? "" : word;
        edit.setPrivateImeOptions("skprobe=" + token);
        edit.setHint("skprobe=" + token);
        Log.i(TAG, "PROBE_ARMED word=" + token);
        return edit;
    }

    private EditText xEmptyField() {
        final long opened = SystemClock.uptimeMillis();
        EditText edit = new EditText(this) {
            @Override
            public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
                InputConnection base = super.onCreateInputConnection(outAttrs);
                outAttrs.imeOptions = EditorInfo.IME_ACTION_UNSPECIFIED | EditorInfo.IME_FLAG_NO_ENTER_ACTION | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
                outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
                return new InputConnectionWrapper(base, true) {
                    private boolean ready() {
                        return SystemClock.uptimeMillis() - opened > 180;
                    }

                    @Override
                    public CharSequence getTextBeforeCursor(int n, int flags) {
                        return ready() ? super.getTextBeforeCursor(n, flags) : null;
                    }

                    @Override
                    public CharSequence getTextAfterCursor(int n, int flags) {
                        return ready() ? super.getTextAfterCursor(n, flags) : null;
                    }

                    @Override
                    public ExtractedText getExtractedText(ExtractedTextRequest request, int flags) {
                        return ready() ? super.getExtractedText(request, flags) : null;
                    }
                };
            }
        };
        edit.setText("\u200B");
        edit.setSingleLine(false);
        edit.setContentDescription("bench-field");
        edit.setHint("bench-field");
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { Log.i(TAG, "TEXT=" + s); }
        });
        return edit;
    }

    /**
     * Grab's driver chat: a multiline field, no IME action, and the app's own Send button.
     * Enter inserts a newline unless the app consumes KEYCODE_ENTER in dispatchKeyEvent.
     */
    private EditText grabField(final boolean consumeEnter, final boolean web) {
        EditText edit = new EditText(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (consumeEnter && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN) {
                    setText("");
                    Log.i(TAG, "TEXT=");
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        int type = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
        if (web) type = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT;
        edit.setInputType(type);
        edit.setImeOptions(EditorInfo.IME_ACTION_NONE | EditorInfo.IME_FLAG_NO_ENTER_ACTION);
        edit.setSingleLine(false);
        edit.setContentDescription("bench-field");
        edit.setHint("bench-field");
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { Log.i(TAG, "TEXT=" + s); }
        });
        return edit;
    }

    private EditText field(final String desc, boolean sentences) {
        EditText edit = new EditText(this);
        int type = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        if (sentences) type |= InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
        else type |= InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT;
        edit.setInputType(type);
        edit.setImeOptions(EditorInfo.IME_ACTION_NONE | EditorInfo.IME_FLAG_NO_ENTER_ACTION);
        edit.setSingleLine(false);
        edit.setContentDescription(desc);
        edit.setHint(desc);
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                Log.i(TAG, "TEXT=" + s);
            }
        });
        return edit;
    }

    private InputMethodManager imm() {
        return (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
    }
}
