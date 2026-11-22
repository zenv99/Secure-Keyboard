package app.securekeyboard.tapbench;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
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
        chat = field("bench-field", true);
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
        if (intent != null && intent.getBooleanExtra("clear", false)) {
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
