// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.locale
import helium314.keyboard.latin.utils.prefs
import androidx.compose.ui.tooling.preview.Preview
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils.displayName
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.NextScreenIcon
import helium314.keyboard.settings.SearchSettingsScreen
import helium314.keyboard.latin.utils.Theme
import helium314.keyboard.settings.initPreview
import helium314.keyboard.settings.preferences.BackupRestorePreference
import helium314.keyboard.settings.preferences.Preference
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.SettingsWithoutKey
import helium314.keyboard.settings.ReleasesLink
import helium314.keyboard.latin.utils.previewDark

@Composable
fun MainSettingsScreen(
    onClickAbout: () -> Unit,
    onClickTextCorrection: () -> Unit,
    onClickTextReplacement: () -> Unit,
    onClickPreferences: () -> Unit,
    onClickToolbar: () -> Unit,
    onClickGestureTyping: () -> Unit,
    onClickAdvanced: () -> Unit,
    onClickAppearance: () -> Unit,
    onClickLanguage: () -> Unit,
    onClickLayouts: () -> Unit,
    onClickDictionaries: () -> Unit,
    onClickBack: () -> Unit,
) {
    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.ime_settings),
        settings = emptyList(),
    ) {
        val enabledSubtypes = SubtypeSettings.getEnabledSubtypes(true)
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) { innerPadding ->
            Column(
                Modifier.verticalScroll(rememberScrollState()).then(Modifier.padding(innerPadding))
            ) {
                MissingMainDictionaryNotice()
                Preference(
                    name = stringResource(R.string.version_text, BuildConfig.VERSION_NAME) +
                        " (build ${BuildConfig.VERSION_CODE})",
                    icon = R.drawable.ic_settings_about_version,
                )
                val context = LocalContext.current
                Preference(
                    name = stringResource(R.string.check_for_updates),
                    description = stringResource(R.string.check_for_updates_summary),
                    onClick = { ReleasesLink.open(context) },
                    icon = R.drawable.ic_settings_about_version,
                )
                Preference(
                    name = stringResource(R.string.voice_languages_title),
                    description = stringResource(R.string.voice_languages_summary),
                    onClick = {
                        context.startActivity(android.content.Intent(context, helium314.keyboard.voice.VoiceLanguagesActivity::class.java))
                    },
                    icon = R.drawable.ic_settings_languages,
                )
                Preference(
                    name = stringResource(R.string.language_and_layouts_title),
                    description = enabledSubtypes.joinToString(", ") { it.displayName() },
                    onClick = onClickLanguage,
                    icon = R.drawable.ic_settings_languages
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_preferences),
                    onClick = onClickPreferences,
                    icon = R.drawable.ic_settings_preferences
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_appearance),
                    onClick = onClickAppearance,
                    icon = R.drawable.ic_settings_appearance
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_toolbar),
                    onClick = onClickToolbar,
                    icon = R.drawable.ic_settings_toolbar
                ) { NextScreenIcon() }
                if (JniUtils.sHaveGestureLib)
                    Preference(
                        name = stringResource(R.string.settings_screen_gesture),
                        onClick = onClickGestureTyping,
                        icon = R.drawable.ic_settings_gesture
                    ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_correction),
                    onClick = onClickTextCorrection,
                    icon = R.drawable.ic_settings_correction
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.text_replacement_title),
                    description = stringResource(R.string.text_replacement_summary),
                    onClick = onClickTextReplacement,
                    icon = R.drawable.ic_settings_correction
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_secondary_layouts),
                    onClick = onClickLayouts,
                    icon = R.drawable.ic_settings_layout
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.dictionary_settings_category),
                    onClick = onClickDictionaries,
                    icon = R.drawable.ic_dictionary
                ) { NextScreenIcon() }
                BackupRestorePreference(
                    Setting(LocalContext.current, SettingsWithoutKey.BACKUP_RESTORE, R.string.backup_restore_title) {},
                    icon = R.drawable.ic_settings_preferences,
                )
                LearningInfoRow()
                Preference(
                    name = stringResource(R.string.settings_screen_advanced),
                    onClick = onClickAdvanced,
                    icon = R.drawable.ic_settings_advanced
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_about),
                    onClick = onClickAbout,
                    icon = R.drawable.ic_settings_about
                ) { NextScreenIcon() }
            }
        }
    }
}

/** Shown once in Settings, never on the keyboard, and only when the active language has no main dictionary. */
@Composable
private fun MissingMainDictionaryNotice() {
    val ctx = LocalContext.current
    val prefs = ctx.prefs()
    var dismissed by remember {
        mutableStateOf(prefs.getBoolean(
            Settings.PREF_DISMISSED_NO_MAIN_DICTIONARY_NOTICE,
            Defaults.PREF_DISMISSED_NO_MAIN_DICTIONARY_NOTICE,
        ))
    }
    if (dismissed) return
    val locale = SubtypeSettings.getSelectedSubtype(prefs).locale()
    val (files, internal) = getUserAndInternalDictionaries(ctx, locale)
    // Turning off the included English list is "no dictionary" even if the APK still
    // contains the asset. A leftover main_ file the user added is their dictionary.
    val bundledOff = locale.language == "en"
        && helium314.keyboard.latin.dictionary.BundledMainDictionary.userDisabled(ctx)
        && files.none { it.name.startsWith("main_") }
    val hasMain = !bundledOff && (internal || files.any { it.name.startsWith("main") })
    android.util.Log.i(
        "BundledDict",
        "notice locale=${locale.toLanguageTag()} hasMain=$hasMain bundledOff=$bundledOff internal=$internal files=${files.size}",
    )
    if (hasMain) return
    Text(
        stringResource(R.string.no_main_dictionary_notice),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics { contentDescription = "no-dictionary-notice" },
    )
    TextButton(onClick = {
        prefs.edit { putBoolean(Settings.PREF_DISMISSED_NO_MAIN_DICTIONARY_NOTICE, true) }
        dismissed = true
    }) {
        Text(stringResource(R.string.no_main_dictionary_notice_dismiss))
    }
}

@Preview
@Composable
private fun PreviewScreen() {
    initPreview(LocalContext.current)
    Theme(previewDark) {
        Surface {
            MainSettingsScreen({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        }
    }
}

/** "What this keyboard learns": one plain page about what is kept, where, and the controls. */
@Composable
private fun LearningInfoRow() {
    val ctx = LocalContext.current
    Preference(
        name = stringResource(R.string.learning_info_title),
        description = stringResource(R.string.learning_info_summary),
        onClick = {
            android.app.AlertDialog.Builder(ctx)
                .setTitle(R.string.learning_info_title)
                .setMessage(R.string.learning_info_body)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        },
        icon = R.drawable.ic_settings_about
    ) { NextScreenIcon() }
}
