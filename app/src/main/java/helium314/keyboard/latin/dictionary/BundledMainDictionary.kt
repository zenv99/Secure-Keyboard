// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictionary

import android.content.Context
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.locale
import helium314.keyboard.latin.utils.prefs
import java.io.File
import java.util.Locale

/**
 * The English (US) main dictionary ships inside the APK. A fresh install and an
 * update both copy it into the dictionary cache, so correction does not wait for
 * a download. The word list is HeliBoard's experimental AOSP build, credited in NOTICE.
 */
object BundledMainDictionary {
    const val ASSET_NAME = "main_en-US.dict"
    private const val ASSET_PATH = DictionaryInfoUtils.ASSETS_DICTIONARY_FOLDER + "/" + ASSET_NAME
    private const val TAG = "BundledDict"

    /**
     * Copies the bundled list into [main.dict] when that file is missing, or when it is an
     * older extracted copy. A file the user added (`main_user.dict`) is never written.
     * Once the user has added their own main dictionary, the extracted copy is left as it is.
     */
    fun installIfNeeded(context: Context): File? {
        val locale = Locale.forLanguageTag("en-US")
        val dir = DictionaryInfoUtils.getCacheDirectoryForLocale(locale, context) ?: return null
        val target = File(dir, DictionaryInfoUtils.MAIN_DICT_FILE_NAME)
        val userAdded = File(dir, "main_" + DictionaryInfoUtils.USER_DICTIONARY_SUFFIX)
        if (userDisabled(context)) {
            // The user removed the included list. An update must not copy it back.
            if (target.isFile) target.delete()
            Log.i(TAG, "en-US main not in use (disabled by user) asset=$ASSET_PATH")
            return if (userAdded.isFile) userAdded else null
        }
        if (!englishEnabled()) {
            // The language menu turned English off. Do not copy the bundled list back, and do not use it.
            Log.i(TAG, "en-US main not in use (English disabled) asset=$ASSET_PATH")
            return null
        }
        val assetBytes = assetSize(context)
        val existing = if (target.isFile) target.length() else -1L
        if (shouldInstallBundled(existing, assetBytes, userAdded.isFile, englishEnabled = true, userDisabled = false)) {
            val extracted = DictionaryInfoUtils.extractAssetsDictionary(ASSET_NAME, locale, context)
            if (extracted == null || !extracted.isFile) {
                Log.w(TAG, "en-US main extract failed path=$ASSET_PATH")
                return if (userAdded.isFile) userAdded else null
            }
            // The keyboard may already have loaded its dictionaries while this copy was missing
            // (right after an update), and would then correct nothing until it restarted.
            // Tell it the main dictionary changed so it reloads now.
            runCatching {
                context.sendBroadcast(
                    android.content.Intent(helium314.keyboard.dictionarypack.DictionaryPackConstants.NEW_DICTIONARY_INTENT_ACTION)
                        .setPackage(context.packageName)
                )
            }
        }
        val inUse = if (userAdded.isFile) userAdded else target
        Log.i(TAG, "en-US main in use path=${inUse.absolutePath} size=${inUse.length()} asset=$ASSET_PATH userAdded=${userAdded.isFile}")
        return inUse.takeIf { it.isFile }
    }

    /** No enabled language yet means the default English keyboard, so the bundled list is installed. */
    fun englishEnabled(): Boolean {
        val enabled = SubtypeSettings.getEnabledSubtypes(false)
        if (enabled.isEmpty()) return true
        return enabled.any { it.locale().language == "en" }
    }

    /**
     * A missing bundled file is filled in while English is on.
     * A file the user added is never replaced, and English being off blocks the copy.
     */
    /** The user turned the included English list off. Shared preferences survive an update. */
    fun userDisabled(context: Context): Boolean =
        context.prefs().getBoolean(Settings.PREF_BUNDLED_EN_US_MAIN_DISABLED, false)

    fun shouldInstallBundled(
        existingBytes: Long,
        assetBytes: Long,
        userAdded: Boolean,
        englishEnabled: Boolean,
        userDisabled: Boolean = false,
    ): Boolean {
        if (userDisabled || !englishEnabled || assetBytes <= 0L) return false
        if (existingBytes < 0L) return true
        if (userAdded) return false
        return existingBytes != assetBytes
    }

    fun assetSize(context: Context): Long {
        return try {
            context.assets.open(ASSET_PATH).use { input ->
                var total = 0L
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                }
                total
            }
        } catch (_: Exception) {
            0L
        }
    }
}
