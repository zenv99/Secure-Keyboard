// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package helium314.keyboard.latin

import android.app.Application
import android.content.Context
import android.os.Build
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.latin.autocorrect.AcceptedTypedWords
import helium314.keyboard.latin.inputlogic.TextReplacements
import helium314.keyboard.latin.define.DebugFlags
import helium314.keyboard.latin.dictionary.ExpandableDictionaryUtils
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.FoldableUtils
import helium314.keyboard.latin.utils.LayoutUtilsCustom
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.upgradeToolbarPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        val ctx: Context = this
        // Only once the phone is unlocked: before that, app storage is encrypted and every list
        // would load empty. StuffReceiver restarts the keyboard on ACTION_USER_UNLOCKED.
        if (!helium314.keyboard.compat.isUserLocked(ctx)) {
            TextReplacements.ensureLoaded(ctx)
            AcceptedTypedWords.ensureLoaded(ctx.filesDir)
            helium314.keyboard.latin.autocorrect.LearnedWords.ensureLoaded(ctx.filesDir)
            helium314.keyboard.latin.autocorrect.CorrectionChoices.ensureLoaded(ctx.filesDir)
        }
        DebugFlags.init(this) // needed by several other inits, so do it first

        val scope = CoroutineScope(Dispatchers.Default)
        // other inits can be in parallel, except what depends on SubtypeSettings
        val jobs = listOf(
            scope.launch {
                // Subtype setup reads Settings (isTablet). Init settings first, or a
                // null context skips the version upgrade that migrates the plus menu.
                Settings.init(ctx)
                SubtypeSettings.init(ctx)
                RichInputMethodManager.init(ctx)
                checkVersionUpgrade(ctx)
                // After an update deletes the extracted copy, and on a fresh install.
                helium314.keyboard.latin.dictionary.BundledMainDictionary.installIfNeeded(ctx)
            },
            scope.launch { FoldableUtils.init(ctx) },
            // Debug builds may add a toolbar key between installs. This only adds that key
            // as disabled and drops removed keys. It must not replace a saved menu.
            scope.launch { if (BuildConfig.DEBUG) upgradeToolbarPrefs(prefs()) },
            scope.launch { transferOldPinnedClips(ctx) }, // todo: remove in a few months, maybe end 2026
            scope.launch { Defaults.initDynamicDefaults(ctx) }
        )
        runBlocking { jobs.joinAll() } // word should be finished before anything else is started

        scope.launch { // do some uncritical work in background for faster startup
            SupportedEmojis.load(this@App)
            ExpandableDictionaryUtils.initUpToDateDicts(this@App)
            LayoutUtilsCustom.removeMissingLayouts(this@App)
            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            @Suppress("DEPRECATION")
            Log.i(
                "startup", "Starting ${applicationInfo.processName} version ${packageInfo.versionName} (${
                    packageInfo.versionCode
                }) on Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
            )
        }
    }

    companion object {
        // used so JniUtils can access application once
        private var app: App? = null
        fun getApp(): App? {
            val application = app
            app = null
            return application
        }
    }
}
