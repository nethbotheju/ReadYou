package me.ash.reader.ui.page.settings.tts

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import java.util.Locale
import me.ash.reader.R
import me.ash.reader.domain.tts.TtsSettings
import me.ash.reader.domain.tts.TtsVoice
import me.ash.reader.infrastructure.android.TextToSpeechManager
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.Subtitle
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.page.settings.SettingItem
import me.ash.reader.ui.theme.palette.onLight

@Composable
fun TtsSettingsPage(
    viewModel: TtsSettingsViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val settings = viewModel.settings.collectAsStateValue()
    val uiState = viewModel.uiState.collectAsStateValue()
    val previewState = viewModel.previewState.collectAsStateValue()
    val previewSample = stringResource(R.string.tts_preview_sample)
    val voiceNetworkLabel = stringResource(R.string.tts_voice_network)
    val voiceOfflineLabel = stringResource(R.string.tts_voice_offline)
    val formatVoice: (TtsVoice) -> String = { voice ->
        val localeName =
            voice.locale.getDisplayName(Locale.getDefault()).ifBlank {
                voice.locale.toLanguageTag()
            }
        val networkLabel = if (voice.isNetworkRequired) voiceNetworkLabel else voiceOfflineLabel
        "${voice.name} · $localeName · $networkLabel"
    }

    var engineDialogVisible by remember { mutableStateOf(false) }
    var voiceDialogVisible by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { viewModel.stopPreview() } }

    val selectedEngineLabel =
        when {
            uiState.isLoadingEngines -> stringResource(R.string.tts_loading_engines)
            settings.enginePackage.isBlank() -> stringResource(R.string.tts_system_default_engine)
            else ->
                uiState.engines
                    .firstOrNull { it.packageName == settings.enginePackage }
                    ?.label ?: settings.enginePackage
        }

    val selectedVoiceLabel =
        when {
            uiState.isLoadingVoices -> stringResource(R.string.tts_loading_voices)
            settings.voiceName.isBlank() -> stringResource(R.string.tts_system_default_voice)
            else ->
                uiState.voices
                    .firstOrNull { it.name == settings.voiceName }
                    ?.let { formatVoice(it) } ?: settings.voiceName
        }

    val previewDesc =
        when (previewState) {
            TextToSpeechManager.State.Preparing,
            is TextToSpeechManager.State.Reading -> stringResource(R.string.tts_preview_playing)
            TextToSpeechManager.State.Error -> stringResource(R.string.tts_preview_failed)
            else -> stringResource(R.string.tts_preview_desc)
        }
    val previewActive =
        previewState is TextToSpeechManager.State.Preparing ||
            previewState is TextToSpeechManager.State.Reading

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
                        text = stringResource(R.string.tts),
                        desc = stringResource(R.string.tts_desc),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.tts_section_engine),
                    )
                    SettingItem(
                        title = stringResource(R.string.tts_engine),
                        desc = selectedEngineLabel,
                        enabled = !uiState.isLoadingEngines,
                        onClick = { engineDialogVisible = true },
                    ) {
                        if (uiState.isLoadingEngines) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.tts_voice),
                        desc = selectedVoiceLabel,
                        enabled = !uiState.isLoadingVoices,
                        onClick = {
                            if (uiState.voices.isEmpty()) viewModel.refreshVoices()
                            else voiceDialogVisible = true
                        },
                    ) {
                        if (uiState.isLoadingVoices) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            IconButton(onClick = { viewModel.refreshVoices() }) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.refresh),
                                )
                            }
                        }
                    }
                    if (uiState.engines.isEmpty() && !uiState.isLoadingEngines) {
                        Text(
                            text = stringResource(R.string.tts_no_engines),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        )
                    }
                    if (uiState.voices.isEmpty() && !uiState.isLoadingVoices) {
                        Text(
                            text = stringResource(R.string.tts_no_voices),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.tts_section_playback),
                    )
                    TtsSliderItem(
                        title = stringResource(R.string.tts_speed),
                        desc = stringResource(R.string.tts_speed_desc),
                        value = settings.speechRate,
                        valueRange = TtsSettings.MIN_SPEECH_RATE..TtsSettings.MAX_SPEECH_RATE,
                        steps = 14,
                        valueLabel = String.format(Locale.getDefault(), "%.1f×", settings.speechRate),
                        onValueChange = viewModel::setSpeechRate,
                    )
                    TtsSliderItem(
                        title = stringResource(R.string.tts_pitch),
                        desc = stringResource(R.string.tts_pitch_desc),
                        value = settings.pitch,
                        valueRange = TtsSettings.MIN_PITCH..TtsSettings.MAX_PITCH,
                        steps = 14,
                        valueLabel = String.format(Locale.getDefault(), "%.1f", settings.pitch),
                        onValueChange = viewModel::setPitch,
                    )
                    SettingItem(
                        title = stringResource(R.string.tts_preview),
                        desc = previewDesc,
                        onClick = { viewModel.preview(previewSample) },
                    ) {
                        Icon(
                            imageVector =
                                if (previewActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.tts_preview),
                        )
                    }
                    SettingItem(
                        title = stringResource(R.string.tts_open_system_settings),
                        desc = stringResource(R.string.tts_open_system_settings_desc),
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent().apply {
                                        action = "com.android.settings.TTS_SETTINGS"
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                )
                            } catch (e: ActivityNotFoundException) {
                                context.showToast(context.getString(R.string.tts_system_settings_missing))
                            }
                        },
                    ) {}
                    Spacer(modifier = Modifier.height(24.dp))
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.tts_recommended_engines),
                    )
                    Text(
                        text = stringResource(R.string.tts_recommended_engines_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                    RecommendedEngineItem(
                        title = stringResource(R.string.tts_engine_sherpa_title),
                        desc = stringResource(R.string.tts_engine_sherpa_desc),
                        onClick = {
                            uriHandler.openUri(
                                "https://f-droid.org/en/packages/org.woheller69.ttsengine"
                            )
                        },
                    )
                    RecommendedEngineItem(
                        title = stringResource(R.string.tts_engine_voxsherpa_title),
                        desc = stringResource(R.string.tts_engine_voxsherpa_desc),
                        onClick = {
                            uriHandler.openUri(
                                "https://github.com/CodeBySonu95/VoxSherpa-TTS/releases"
                            )
                        },
                    )
                    RecommendedEngineItem(
                        title = stringResource(R.string.tts_engine_marmalade_title),
                        desc = stringResource(R.string.tts_engine_marmalade_desc),
                        onClick = { uriHandler.openUri("https://f-droid.org/packages/app.marmalade.tts") },
                    )
                    RecommendedEngineItem(
                        title = stringResource(R.string.tts_engine_rhvoice_title),
                        desc = stringResource(R.string.tts_engine_rhvoice_desc),
                        onClick = {
                            uriHandler.openUri(
                                "https://f-droid.org/packages/com.github.olga_yakovleva.rhvoice.android"
                            )
                        },
                    )
                    RecommendedEngineItem(
                        title = stringResource(R.string.tts_engine_espeak_title),
                        desc = stringResource(R.string.tts_engine_espeak_desc),
                        onClick = {
                            uriHandler.openUri("https://f-droid.org/packages/com.reecedunn.espeak")
                        },
                    )
                    RecommendedEngineItem(
                        title = stringResource(R.string.tts_more_engines),
                        desc = stringResource(R.string.tts_more_engines_desc),
                        onClick = {
                            uriHandler.openUri("https://f-droid.org/categories/text-to-speech")
                        },
                    )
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
        visible = engineDialogVisible,
        title = stringResource(R.string.tts_engine_dialog_title),
        options =
            buildList {
                add(
                    RadioDialogOption(
                        text = stringResource(R.string.tts_system_default_engine),
                        selected = settings.enginePackage.isBlank(),
                        onClick = { viewModel.selectEngine("") },
                    )
                )
                uiState.engines.forEach { engine ->
                    add(
                        RadioDialogOption(
                            text = engine.label,
                            selected = settings.enginePackage == engine.packageName,
                            onClick = { viewModel.selectEngine(engine.packageName) },
                        )
                    )
                }
            },
        onDismissRequest = { engineDialogVisible = false },
    )

    RadioDialog(
        visible = voiceDialogVisible,
        title = stringResource(R.string.tts_voice_dialog_title),
        options =
            buildList {
                add(
                    RadioDialogOption(
                        text = stringResource(R.string.tts_system_default_voice),
                        selected = settings.voiceName.isBlank(),
                        onClick = { viewModel.setVoice("") },
                    )
                )
                uiState.voices.forEach { voice ->
                    add(
                        RadioDialogOption(
                            text = formatVoice(voice),
                            selected = settings.voiceName == voice.name,
                            onClick = { viewModel.setVoice(voice.name) },
                        )
                    )
                }
            },
        onDismissRequest = { voiceDialogVisible = false },
    )
}

@Composable
private fun TtsSliderItem(
    title: String,
    desc: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
                )
                Text(
                    text = desc,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
        )
    }
}

@Composable
private fun RecommendedEngineItem(
    title: String,
    desc: String,
    onClick: () -> Unit,
) {
    SettingItem(title = title, desc = desc, onClick = onClick) {}
}
