// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.preferences

import android.content.Intent
import android.content.SharedPreferences
import android.content.Context
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.result.ActivityResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import helium314.keyboard.dictionarypack.DictionaryPackConstants
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.latin.R
import helium314.keyboard.latin.database.Database
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.ExecutorUtils
import helium314.keyboard.latin.utils.LayoutUtilsCustom
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.getActivity
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.protectedPrefs
import helium314.keyboard.latin.autocorrect.AcceptedTypedWords
import helium314.keyboard.latin.autocorrect.LearnedWords
import helium314.keyboard.latin.inputlogic.TextReplacements
import helium314.keyboard.settings.PersonalDictionaryTransfer
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.SettingsActivity
import helium314.keyboard.settings.SettingsBackup
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import helium314.keyboard.settings.dialogs.InfoDialog
import helium314.keyboard.settings.filePicker
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CountDownLatch
import androidx.core.content.edit
import helium314.keyboard.latin.checkVersionUpgrade
import helium314.keyboard.latin.transferOldPinnedClips
import helium314.keyboard.latin.utils.IntentUtils

@Composable
fun BackupRestorePreference(setting: Setting, icon: Int? = null) {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    val ctx = LocalContext.current
    var error: String? by rememberSaveable { mutableStateOf(null) }
    val backupLauncher = backupLauncher { error = it }
    val restoreLauncher = restoreLauncher { error = it }
    Preference(
        name = setting.title,
        description = stringResource(R.string.save_copy_summary),
        icon = icon,
        onClick = { showDialog = true },
    )
    if (showDialog) {
        ConfirmationDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(R.string.backup_restore_title)) },
            content = { Text(stringResource(R.string.backup_restore_message)) },
            confirmButtonText = stringResource(R.string.button_backup),
            neutralButtonText = stringResource(R.string.button_restore),
            onNeutral = {
                showDialog = false
                val intent = IntentUtils.getResolvableTypeIntent(ctx, "application/zip")
                    .setAction(Intent.ACTION_OPEN_DOCUMENT)
                restoreLauncher.launch(intent)
            },
            onConfirmed = {
                val currentDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Calendar.getInstance().time)
                val intent = IntentUtils.getResolvableTypeIntent(ctx, "application/zip")
                    .setAction(Intent.ACTION_CREATE_DOCUMENT)
                    .putExtra(
                        Intent.EXTRA_TITLE,
                        ctx.getString(R.string.english_ime_name)
                            .replace(" ", "_") + "_backup_$currentDate.zip"
                    )
                backupLauncher.launch(intent)
            }
        )
    }
    if (error != null) {
        InfoDialog(
            if (error!!.startsWith("b"))
                stringResource(R.string.backup_error, error!!.drop(1))
            else stringResource(R.string.restore_error, error!!.drop(1))
        ) { error = null }
    }
}

@Composable
private fun backupLauncher(onError: (String) -> Unit): ManagedActivityResultLauncher<Intent, ActivityResult> {
    val ctx = LocalContext.current
    return filePicker { uri ->
        // zip all files matching the backup patterns
        // essentially this is the typed words information, and user-added dictionaries
        var saved = false
        val filesDir = ctx.filesDir ?: return@filePicker
        val files = SettingsBackup.filesToSave(filesDir)
        val protectedFilesDir = DeviceProtectedUtils.getFilesDir(ctx)
        val protectedFiles = SettingsBackup.filesToSave(protectedFilesDir, SettingsBackup.PROTECTED_PREFIX)
        val wait = CountDownLatch(1)
        ExecutorUtils.getBackgroundExecutor(ExecutorUtils.KEYBOARD).execute {
            try {
                ctx.getActivity()?.contentResolver?.openOutputStream(uri)?.use { os ->
                    val personal = runCatching { PersonalDictionaryTransfer.read(ctx) }.getOrDefault(emptyList())
                    val dbFile = ctx.getDatabasePath(Database.NAME)
                    SettingsBackup.writeZip(
                        os,
                        files + protectedFiles,
                        ctx.prefs().all,
                        ctx.protectedPrefs().all,
                        personal,
                        Database.NAME,
                        dbFile.takeIf { it.exists() },
                    )
                    saved = true
                }
            } catch (t: Throwable) {
                onError("b" + t.message)
                Log.w("AdvancedScreen", "error during backup", t)
            } finally {
                wait.countDown()
            }
        }
        wait.await()
        // Back on the main thread: tell the person it worked (Zen: "need confirmation").
        if (saved) confirm(ctx, ctx.getString(R.string.backup_saved_confirmation))
    }
}

/** A plain OK dialog, so a finished save or load is never silent. */
private fun confirm(ctx: Context, message: String) {
    val activity = ctx.getActivity() ?: return
    android.app.AlertDialog.Builder(activity)
        .setTitle(R.string.backup_restore_title)
        .setMessage(message)
        .setPositiveButton(android.R.string.ok, null)
        .show()
}

@Composable
private fun restoreLauncher(onError: (String) -> Unit): ManagedActivityResultLauncher<Intent, ActivityResult> {
    val ctx = LocalContext.current
    return filePicker { uri ->
        var restored = false
        val wait = CountDownLatch(1)
        ExecutorUtils.getBackgroundExecutor(ExecutorUtils.KEYBOARD).execute {
            val restoredDb = ctx.getDatabasePath(Database.NAME + "_restored")
            val oldPrefs = ctx.prefs().all.toMap()
            val oldProtectedPrefs = ctx.protectedPrefs().all.toMap()
            val filesDir = ctx.filesDir!!
            val deviceProtectedFilesDir = DeviceProtectedUtils.getFilesDir(ctx)
            val filesDir2 = File(filesDir.absolutePath + "2")
            val deviceProtectedFilesDir2 = File(deviceProtectedFilesDir.absolutePath + "2")
            filesDir.renameTo(filesDir2)
            deviceProtectedFilesDir.renameTo(deviceProtectedFilesDir2)
            try {
                var anyMatch = false
                var personalWords: List<SettingsBackup.PersonalWord>? = null
                ctx.getActivity()?.contentResolver?.openInputStream(uri)?.use { inputStream ->
                    val restored = SettingsBackup.readZip(inputStream, Database.NAME)
                    LayoutUtilsCustom.onLayoutFileChanged()
                    Settings.getInstance().stopListener()
                    if (restored.files.isNotEmpty()) {
                        if (!SettingsBackup.restoreFiles(filesDir, restored.files))
                            throw Exception("backup file tried to leave the keyboard folder")
                        anyMatch = true
                    }
                    if (restored.protectedFiles.isNotEmpty()) {
                        if (!SettingsBackup.restoreFiles(deviceProtectedFilesDir, restored.protectedFiles))
                            throw Exception("backup file tried to leave the keyboard folder")
                        anyMatch = true
                    }
                    if (restored.database != null) {
                        anyMatch = true
                        restoredDb.parentFile?.mkdirs()
                        restoredDb.writeBytes(restored.database)
                    }
                    if (!restored.preferences.isEmpty()) {
                        applyPrefs(ctx.prefs(), restored.preferences)
                        anyMatch = true
                    }
                    if (!restored.protectedPreferences.isEmpty()) {
                        applyPrefs(ctx.protectedPrefs(), restored.protectedPreferences)
                        anyMatch = true
                    }
                    if (restored.hadPersonalWords) {
                        personalWords = restored.personalWords
                        anyMatch = true
                    }
                }
                val wordsToRestore = personalWords
                if (wordsToRestore != null)
                    PersonalDictionaryTransfer.replace(ctx, wordsToRestore)
                if (!anyMatch)
                    throw Exception("nothing to restore in the given file")

                Database.copyFromDb(restoredDb, ctx)
                // What the backup does not have stays as it was on the phone.
                SettingsBackup.keepFilesMissingFromBackup(filesDir2, filesDir)
                SettingsBackup.keepFilesMissingFromBackup(deviceProtectedFilesDir2, deviceProtectedFilesDir)
                filesDir2.deleteRecursively()
                deviceProtectedFilesDir2.deleteRecursively()
                // A Toast from this background thread never showed (its Looper never ran), so
                // the load looked like nothing happened. Confirm on the main thread below.
                restored = true
            } catch (t: Throwable) {
                filesDir.deleteRecursively()
                filesDir2.renameTo(filesDir)
                deviceProtectedFilesDir.deleteRecursively()
                deviceProtectedFilesDir2.renameTo(deviceProtectedFilesDir)
                ctx.prefs().edit {
                    clear()
                    oldPrefs.forEach { (key, value) ->
                        when (value) {
                            is String -> putString(key, value)
                            is Int -> putInt(key, value)
                            is Long -> putLong(key, value)
                            is Float -> putFloat(key, value)
                            is Boolean -> putBoolean(key, value)
                            is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                        }
                    }
                }
                ctx.protectedPrefs().edit {
                    clear()
                    oldProtectedPrefs.forEach { (key, value) ->
                        when (value) {
                            is String -> putString(key, value)
                            is Int -> putInt(key, value)
                            is Long -> putLong(key, value)
                            is Float -> putFloat(key, value)
                            is Boolean -> putBoolean(key, value)
                            is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                        }
                    }
                }
                onError("r" + t.message)
                Log.w("AdvancedScreen", "error during restore", t)
            } finally {
                wait.countDown()
            }
        }
        wait.await()
        checkVersionUpgrade(ctx)
        transferOldPinnedClips(ctx)
        Settings.getInstance().startListener()
        SubtypeSettings.reloadEnabledSubtypes(ctx)
        val newDictBroadcast = Intent(DictionaryPackConstants.NEW_DICTIONARY_INTENT_ACTION)
        ctx.getActivity()?.sendBroadcast(newDictBroadcast)
        LayoutUtilsCustom.onLayoutFileChanged()
        LayoutUtilsCustom.removeMissingLayouts(ctx)
        (ctx.getActivity() as? SettingsActivity)?.prefChanged()
        SupportedEmojis.load(ctx)
        KeyboardSwitcher.getInstance().setThemeNeedsReload()
        TextReplacements.reload(ctx)
        AcceptedTypedWords.reload(ctx.filesDir)
        LearnedWords.reload(ctx.filesDir)
        if (restored) {
            val shortcuts = TextReplacements.all().size
            confirm(ctx, ctx.resources.getQuantityString(R.plurals.backup_loaded_confirmation, shortcuts, shortcuts))
        }
    }
}

private fun applyPrefs(prefs: SharedPreferences, decoded: SettingsBackup.Prefs) {
    prefs.edit {
        clear()
        decoded.booleans.forEach { (key, value) -> putBoolean(key, value) }
        decoded.ints.forEach { (key, value) -> putInt(key, value) }
        decoded.longs.forEach { (key, value) -> putLong(key, value) }
        decoded.floats.forEach { (key, value) -> putFloat(key, value) }
        decoded.strings.forEach { (key, value) -> putString(key, value) }
        decoded.stringSets.forEach { (key, value) -> putStringSet(key, value) }
    }
}
