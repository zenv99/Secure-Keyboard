// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice

import android.text.InputType
import android.view.inputmethod.EditorInfo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoSendFieldsTest {
    private val chat = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    private val noAction = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION

    @Test fun shopeeXAndGmailBoxesWithNoActionStayTheMic() {
        for (pkg in listOf("com.shopee.ph", "com.shopee.id", "com.twitter.android", "com.google.android.gm")) {
            assertTrue(NoSendFields.blocked(null, pkg, "no-action-multiline", noAction, chat), pkg)
        }
    }

    @Test fun declaredSendIsNeverBlockedEvenInAKnownApp() {
        // X DMs declare Send and do post.
        assertFalse(NoSendFields.blocked(null, "com.twitter.android", "declared-send",
            EditorInfo.IME_ACTION_SEND, chat))
        assertFalse(NoSendFields.blocked(null, "com.whatsapp", "declared-send",
            EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION, chat))
    }

    @Test fun otherAppsMultilineBoxWithNoActionKeepsSendUntilAnIgnoredTap() {
        // Grab chat sends on Enter, so Send must stay there.
        for (pkg in listOf("com.grabtaxi.passenger", "org.example.any"))
            assertFalse(NoSendFields.blocked(null, pkg, "no-action-multiline", noAction, chat), pkg)
        assertFalse(NoSendFields.blocked(null, null, "no-action-multiline", noAction, chat))
    }

    @Test fun anIgnoredSendInAMultilineBoxIsLearned() {
        val prefs = MemoryPrefs()
        assertFalse(NoSendFields.blocked(prefs, "org.example.notes", "no-action-multiline", noAction, chat))
        NoSendFields.recordIgnored(prefs, "org.example.notes", "no-action-multiline", noAction, chat)
        assertTrue(NoSendFields.blocked(prefs, "org.example.notes", "no-action-multiline", noAction, chat))
        assertFalse(NoSendFields.blocked(prefs, "com.grabtaxi.passenger", "no-action-multiline", noAction, chat))
    }

    @Test fun singleLineAndDeclaredFieldsKeepSendUntilLearned() {
        val single = InputType.TYPE_CLASS_TEXT
        assertFalse(NoSendFields.blocked(null, "org.example.any", "no-action", EditorInfo.IME_ACTION_NONE, single))
        assertFalse(NoSendFields.blocked(null, "org.example.any", "search", EditorInfo.IME_ACTION_SEARCH, single))
        assertFalse(NoSendFields.blocked(null, "org.example.any", "done-as-send", EditorInfo.IME_ACTION_DONE, single))
    }

    @Test fun lookalikePackagesAreNotKnown() {
        assertFalse(NoSendFields.isKnown("com.twitter.androidx"))
        assertFalse(NoSendFields.isKnown("com.google.android.gms"))
        assertTrue(NoSendFields.isKnown("com.google.android.gm"))
    }
}

/** Plain in-memory prefs, so this test needs no Android runtime. */
private class MemoryPrefs : android.content.SharedPreferences {
    private val map = HashMap<String, Any?>()
    override fun getAll(): MutableMap<String, *> = map
    override fun getString(key: String, defValue: String?) = map[key] as String? ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = map[key] as MutableSet<String>? ?: defValues
    override fun getInt(key: String, defValue: Int) = map[key] as Int? ?: defValue
    override fun getLong(key: String, defValue: Long) = map[key] as Long? ?: defValue
    override fun getFloat(key: String, defValue: Float) = map[key] as Float? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = map[key] as Boolean? ?: defValue
    override fun contains(key: String) = key in map
    override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
        val pending = HashMap<String, Any?>()
        override fun putString(k: String, v: String?) = apply { pending[k] = v }
        override fun putStringSet(k: String, v: MutableSet<String>?) = apply { pending[k] = v?.let { HashSet(it) } }
        override fun putInt(k: String, v: Int) = apply { pending[k] = v }
        override fun putLong(k: String, v: Long) = apply { pending[k] = v }
        override fun putFloat(k: String, v: Float) = apply { pending[k] = v }
        override fun putBoolean(k: String, v: Boolean) = apply { pending[k] = v }
        override fun remove(k: String) = apply { pending[k] = null }
        override fun clear() = apply { map.clear() }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() { for ((k, v) in pending) if (v == null) map.remove(k) else map[k] = v }
    }
}
