// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictionary.BundledMainDictionary
import helium314.keyboard.latin.utils.BackButton
import helium314.keyboard.latin.utils.UncachedInputMethodManagerUtils

private const val STEP_COUNT = 4

private data class SetupStatus(
    val enabled: Boolean,
    val current: Boolean,
    val dictionary: Boolean,
    val mic: Boolean,
)

private fun readStatus(ctx: Context): SetupStatus {
    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    val dictionary = try {
        val file = BundledMainDictionary.installIfNeeded(ctx)
        file != null && file.isFile && file.length() > 1000L
    } catch (_: Exception) {
        false
    }
    return SetupStatus(
        enabled = UncachedInputMethodManagerUtils.isThisImeEnabled(ctx, imm),
        current = UncachedInputMethodManagerUtils.isThisImeCurrent(ctx, imm),
        dictionary = dictionary,
        mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
    )
}

/**
 * One screen for the whole setup. Each row is either done or has a single button.
 * The microphone step is optional. The other three are the setup.
 *
 * Up and system back leave this screen for the main settings. They do not close
 * the app and they do not open this wizard again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WelcomeWizard(
    close: () -> Unit,
    finish: () -> Unit,
    openLanguages: () -> Unit = close,
) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    DisposableEffect(ctx) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { tick++ }
        }
        ContextCompat.registerReceiver(
            ctx, receiver, IntentFilter(Intent.ACTION_INPUT_METHOD_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { ctx.unregisterReceiver(receiver) }
    }
    val status = remember(tick, lifecycleState) { readStatus(ctx) }
    val requiredDone = listOf(status.enabled, status.current, status.dictionary).count { it }
    val complete = requiredDone == 3
    val currentStep = when {
        !status.enabled -> 1
        !status.current -> 2
        !status.dictionary -> 3
        !status.mic -> 4
        else -> STEP_COUNT
    }
    val appName = stringResource(ctx.applicationInfo.labelRes)
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { tick++ }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    BackHandler(onBack = close)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.setup_steps_title, appName)) },
                navigationIcon = { BackButton(onClick = close) },
            )
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
                .semantics { contentDescription = "setup-checklist" },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.setup_steps_title, appName),
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                if (complete) stringResource(R.string.setup_complete_title)
                else stringResource(R.string.setup_step_progress, currentStep, STEP_COUNT),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { contentDescription = if (complete) "setup-complete" else "setup-progress" },
            )
            LinearProgressIndicator(
                progress = { requiredDone / 3f },
                modifier = Modifier.fillMaxWidth().height(8.dp),
            )
            StepRow(
                done = status.enabled,
                title = stringResource(R.string.setup_step1_title, appName),
                detail = stringResource(R.string.setup_step1_instruction, appName),
                action = stringResource(R.string.setup_step1_action),
                description = "setup-enable",
            ) {
                enableLauncher.launch(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addCategory(Intent.CATEGORY_DEFAULT))
            }
            StepRow(
                done = status.current,
                title = stringResource(R.string.setup_step2_title, appName),
                detail = stringResource(R.string.setup_step2_instruction, appName),
                action = stringResource(R.string.setup_step2_action),
                description = "setup-select",
                enabled = status.enabled,
            ) { imm.showInputMethodPicker() }
            StepRow(
                done = status.dictionary,
                title = stringResource(R.string.setup_dictionary_title),
                detail = stringResource(R.string.setup_dictionary_detail),
                action = stringResource(R.string.setup_dictionary_action),
                description = "setup-dictionary",
            ) { openLanguages() }
            StepRow(
                done = status.mic,
                title = stringResource(R.string.setup_mic_title),
                detail = stringResource(R.string.setup_mic_detail),
                action = stringResource(if (status.mic) R.string.setup_mic_done else R.string.setup_mic_action),
                description = "setup-mic",
                optional = true,
            ) { if (!status.mic) micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
            if (complete) {
                Text(
                    stringResource(R.string.setup_complete_detail),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Start,
                )
                Button(
                    onClick = finish,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "setup-finish" },
                ) { Text(stringResource(R.string.setup_finish_action)) }
            } else {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = close,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "setup-configure" },
                ) {
                    Text(stringResource(R.string.setup_step3_action))
                }
            }
        }
    }
}

@Composable
private fun StepRow(
    done: Boolean,
    title: String,
    detail: String,
    action: String,
    description: String,
    optional: Boolean = false,
    enabled: Boolean = true,
    onAction: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp)
            .semantics { contentDescription = "$description ${if (done) "done" else "todo"}" },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (done) {
                Icon(
                    painterResource(R.drawable.ic_setup_check),
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp).size(28.dp),
                )
            }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (optional) Text(stringResource(R.string.setup_optional), style = MaterialTheme.typography.labelLarge)
        }
        Text(detail, style = MaterialTheme.typography.bodyMedium)
        if (!done) {
            Button(onClick = onAction, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(action) }
        }
    }
}
