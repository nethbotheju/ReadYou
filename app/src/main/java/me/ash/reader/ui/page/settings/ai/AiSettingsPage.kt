package me.ash.reader.ui.page.settings.ai

import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Calendar
import me.ash.reader.R
import me.ash.reader.domain.ai.AiProvider
import me.ash.reader.ui.component.base.ClipboardTextField
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RYSwitch
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.component.base.Subtitle
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.page.settings.SettingItem
import me.ash.reader.ui.theme.palette.onLight

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsPage(
    viewModel: AiSettingsViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings = viewModel.settings.collectAsStateValue()
    val uiState = viewModel.uiState.collectAsStateValue()
    val provider = settings.provider
    val alarmManager = remember {
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    }
    var canScheduleExactAlarms by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    canScheduleExactAlarms =
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                            alarmManager.canScheduleExactAlarms()
                    viewModel.onSettingsResumed()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var providerDialogVisible by remember { mutableStateOf(false) }
    var apiKeyDialogVisible by remember { mutableStateOf(false) }
    var modelDialogVisible by remember { mutableStateOf(false) }
    var promptDialogVisible by remember { mutableStateOf(false) }
    var baseUrlDialogVisible by remember { mutableStateOf(false) }
    var timeDialogVisible by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }

    val apiKey = settings.apiKey(provider)
    val model = settings.model(provider)

    val testDesc =
        when {
            uiState.isTesting -> stringResource(R.string.ai_testing)
            uiState.testResult?.success == true -> stringResource(R.string.ai_connection_ok)
            uiState.testResult?.success == false ->
                stringResource(R.string.ai_test_failed, uiState.testResult?.message.orEmpty())
            else -> null
        }

    val generateDesc =
        when {
            uiState.isGenerating -> stringResource(R.string.ai_generating)
            uiState.generateOutcome is GenerateOutcome.Success ->
                stringResource(
                    R.string.ai_generated,
                    (uiState.generateOutcome as GenerateOutcome.Success).storyCount,
                )
            uiState.generateOutcome is GenerateOutcome.Message ->
                (uiState.generateOutcome as GenerateOutcome.Message).message
            else -> stringResource(R.string.ai_generate_now_desc)
        }

    RYScaffold(
        containerColor =
            MaterialTheme.colorScheme.surface onLight MaterialTheme.colorScheme.inverseOnSurface,
        navigationIcon = {
            FeedbackIconButton(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onBack,
            )
        },
        content = {
            LazyColumn {
                item {
                    DisplayText(
                        text = stringResource(R.string.ai),
                        desc = stringResource(R.string.ai_desc),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.ai_section_provider),
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_provider),
                        desc = providerLabel(provider),
                        onClick = { providerDialogVisible = true },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_api_key),
                        desc = maskedApiKey(apiKey, stringResource(R.string.ai_api_key_not_set)),
                        onClick = { apiKeyDialogVisible = true },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_model),
                        desc = model.ifBlank { stringResource(R.string.ai_model_not_set) },
                        onClick = { modelDialogVisible = true },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_test_connection),
                        desc = testDesc,
                        enabled = settings.isConfigured() && !uiState.isTesting,
                        onClick = { viewModel.testConnection() },
                    ) {
                        if (uiState.isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.ai_section_schedule),
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_daily_digest),
                        desc = stringResource(R.string.ai_daily_digest_desc),
                        onClick = { viewModel.setDigestEnabled(!settings.digestEnabled) },
                    ) {
                        RYSwitch(activated = settings.digestEnabled) {
                            viewModel.setDigestEnabled(!settings.digestEnabled)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.ai_delivery_time),
                        desc = formatTime(context, settings.digestTimeMinutes),
                        onClick = { timeDialogVisible = true },
                    ) {}
                    if (
                        settings.digestEnabled &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            !canScheduleExactAlarms
                    ) {
                        SettingItem(
                            title = stringResource(R.string.ai_exact_alarm_title),
                            desc = stringResource(R.string.ai_exact_alarm_desc),
                            onClick = {
                                val packageUri = Uri.parse("package:${context.packageName}")
                                try {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                            packageUri,
                                        )
                                    )
                                } catch (_: ActivityNotFoundException) {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            packageUri,
                                        )
                                    )
                                }
                            },
                        ) {}
                    }
                    SettingItem(
                        title = stringResource(R.string.ai_generate_now),
                        desc = generateDesc,
                        enabled = settings.isConfigured() && !uiState.isGenerating,
                        onClick = { viewModel.generateNow() },
                    ) {
                        if (uiState.isGenerating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.ai_advanced),
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_advanced),
                        desc = stringResource(R.string.ai_advanced_desc),
                        onClick = { advancedExpanded = !advancedExpanded },
                    ) {
                        Icon(
                            imageVector =
                                if (advancedExpanded) Icons.Rounded.ExpandLess
                                else Icons.Rounded.ExpandMore,
                            contentDescription = stringResource(R.string.ai_advanced),
                        )
                    }
                    if (advancedExpanded) {
                        SettingItem(
                            title = stringResource(R.string.ai_custom_prompt),
                            desc =
                                settings.customPrompt.ifBlank {
                                    stringResource(R.string.ai_custom_prompt_desc)
                                },
                            onClick = { promptDialogVisible = true },
                        ) {}
                        SettingItem(
                            title = stringResource(R.string.ai_base_url),
                            desc =
                                settings.baseUrl(provider).ifBlank {
                                    provider.defaultBaseUrl
                                },
                            onClick = { baseUrlDialogVisible = true },
                        ) {}
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    Spacer(
                        modifier =
                            Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)
                    )
                }
            }
        },
    )

    RadioDialog(
        visible = providerDialogVisible,
        title = stringResource(R.string.ai_provider_dialog_title),
        options =
            AiProvider.values().map { option ->
                RadioDialogOption(
                    text = providerLabel(option),
                    selected = provider == option,
                    onClick = { viewModel.setProvider(option) },
                )
            },
        onDismissRequest = { providerDialogVisible = false },
    )

    EditTextDialog(
        visible = apiKeyDialogVisible,
        title = stringResource(R.string.ai_api_key_dialog_title),
        initialValue = apiKey,
        placeholder = stringResource(R.string.ai_api_key_dialog_hint),
        isPassword = true,
        onDismiss = { apiKeyDialogVisible = false },
        onConfirm = { viewModel.setApiKey(it) },
    )

    EditTextDialog(
        visible = modelDialogVisible,
        title = stringResource(R.string.ai_model_dialog_title),
        initialValue = model,
        placeholder = provider.modelHint,
        onDismiss = { modelDialogVisible = false },
        onConfirm = { viewModel.setModel(it) },
    )

    EditTextDialog(
        visible = promptDialogVisible,
        title = stringResource(R.string.ai_custom_prompt_dialog_title),
        initialValue = settings.customPrompt,
        placeholder = stringResource(R.string.ai_custom_prompt_hint),
        singleLine = false,
        onDismiss = { promptDialogVisible = false },
        onConfirm = { viewModel.setCustomPrompt(it) },
    )

    EditTextDialog(
        visible = baseUrlDialogVisible,
        title = stringResource(R.string.ai_base_url_dialog_title),
        initialValue = settings.baseUrl(provider),
        placeholder = provider.defaultBaseUrl,
        onDismiss = { baseUrlDialogVisible = false },
        onConfirm = { viewModel.setBaseUrl(it) },
    )

    if (timeDialogVisible) {
        val timeState =
            rememberTimePickerState(
                initialHour = settings.digestTimeMinutes / 60,
                initialMinute = settings.digestTimeMinutes % 60,
                is24Hour = DateFormat.is24HourFormat(context),
            )
        AlertDialog(
            onDismissRequest = { timeDialogVisible = false },
            title = { Text(text = stringResource(R.string.ai_delivery_time_dialog_title)) },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setDigestTime(timeState.hour * 60 + timeState.minute)
                        timeDialogVisible = false
                    }
                ) {
                    Text(text = stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { timeDialogVisible = false }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun EditTextDialog(
    visible: Boolean,
    title: String,
    initialValue: String,
    placeholder: String,
    singleLine: Boolean = true,
    isPassword: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    if (!visible) return
    val state = rememberTextFieldState(initialValue)
    RYDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = { Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            ClipboardTextField(
                state = state,
                modifier = Modifier.fillMaxWidth(),
                singleLine = singleLine,
                placeholder = placeholder,
                isPassword = isPassword,
                imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                onConfirm = {
                    onConfirm(state.text.toString())
                    onDismiss()
                },
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(state.text.toString())
                    onDismiss()
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun providerLabel(provider: AiProvider): String =
    when (provider) {
        AiProvider.GEMINI -> stringResource(R.string.ai_provider_google_gemini)
        AiProvider.OPENCODE_GO -> stringResource(R.string.ai_provider_opencode_go)
    }

private fun maskedApiKey(key: String, notSet: String): String =
    if (key.isBlank()) notSet else "••••••••" + key.takeLast(4)

private fun formatTime(context: Context, minutes: Int): String {
    val calendar =
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
        }
    return DateFormat.getTimeFormat(context).format(calendar.time)
}
