// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Types one word through the live keyboard, at each key's own center.
 * Only the test field accepts it. A normal app never gets these key codes.
 */
class InjectProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val word = intent.getStringExtra("word") ?: return
        if (word.isEmpty() || word.length > 24) return
        val ime = LatinIME.instanceForTest ?: return
        val editor = ime.currentInputEditorInfo
        if (editor?.packageName != "app.securekeyboard.tapbench") return
        ime.injectProbeWord(word)
    }
}
