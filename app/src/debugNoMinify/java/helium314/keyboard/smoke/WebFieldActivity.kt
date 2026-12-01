// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.smoke

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * A web textarea in its own process, as in a browser: the keyboard talks to it across processes.
 * (A WebView in the keyboard's own process shares its main thread and stalls on every text read.)
 * The caret, the focused element and the text length are shown in a line the test reads.
 */
class WebFieldActivity : Activity() {
    private lateinit var state: TextView
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_FINISH, false)) { finish(); return }
        val text = intent.getStringExtra(EXTRA_TEXT) ?: ""
        val caret = intent.getIntExtra(EXTRA_CARET, 0)
        // A second process with a WebView needs its own data directory.
        try { WebView.setDataDirectorySuffix("web") } catch (_: IllegalStateException) { }
        state = TextView(this).apply { setText("web state=loading") }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            contentDescription = "smoke-web"
            addJavascriptInterface(Bridge(), "Sk")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    requestFocus()
                    evaluateJavascript("var b=document.getElementById('box'); b.value=${JSONObject.quote(text)}; " +
                        "b.focus(); b.setSelectionRange($caret,$caret); report();", null)
                    // Like a tap in a browser: ask for the keyboard once the textarea has focus.
                    postDelayed({
                        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                            .showSoftInput(this@apply, 0)
                    }, 400)
                }
            }
            loadDataWithBaseURL(null, PAGE, "text/html", "utf-8", null)
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(state, LinearLayout.LayoutParams(-1, -2))
            addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_FINISH, false)) { finish(); return }
        val text = intent.getStringExtra(EXTRA_TEXT) ?: return
        val caret = intent.getIntExtra(EXTRA_CARET, 0)
        web.evaluateJavascript("var b=document.getElementById('box'); b.value=${JSONObject.quote(text)}; " +
            "b.focus(); b.setSelectionRange($caret,$caret); report();", null)
    }

    inner class Bridge {
        @JavascriptInterface fun state(caret: Int, active: String, length: Int) {
            runOnUiThread {
                state.text = "web caret=$caret active=$active length=$length focused=${web.hasFocus()}"
            }
        }
    }

    companion object {
        const val EXTRA_TEXT = "text"
        const val EXTRA_CARET = "caret"
        const val EXTRA_FINISH = "finish"
        private const val PAGE = """<html><body>
<style>#box { caret-color: #ff00ff; font: 22px monospace; }</style>
<textarea id="box" rows="4" cols="30"></textarea>
<input id="line" value="go">
<script>
function report() {
  var b = document.getElementById('box');
  var a = document.activeElement;
  Sk.state(b.selectionStart, (a && a.id) ? a.id : '', b.value.length);
}
document.addEventListener('selectionchange', report);
document.addEventListener('focusin', report);
document.addEventListener('focusout', function() { setTimeout(report, 0); });
setInterval(report, 100);
</script>
</body></html>"""
    }
}
