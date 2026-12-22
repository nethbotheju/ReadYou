package me.ash.reader.ui.page.settings.tts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ash.reader.domain.service.TtsSettingsRepository
import me.ash.reader.domain.tts.TtsEngine
import me.ash.reader.domain.tts.TtsVoice
import me.ash.reader.infrastructure.android.TextToSpeechManager

@HiltViewModel
class TtsSettingsViewModel
@Inject
constructor(
    private val settingsRepository: TtsSettingsRepository,
    private val textToSpeechManager: TextToSpeechManager,
) : ViewModel() {

    val settings = settingsRepository.settings
    val previewState = textToSpeechManager.previewState

    private val _uiState = MutableStateFlow(TtsSettingsUiState())
    val uiState: StateFlow<TtsSettingsUiState> = _uiState.asStateFlow()

    private var enginesJob: Job? = null
    private var voicesJob: Job? = null

    init {
        refreshEngines()
    }

    fun refreshEngines() {
        enginesJob?.cancel()
        enginesJob =
            viewModelScope.launch {
                _uiState.update { it.copy(isLoadingEngines = true) }
                val engines = textToSpeechManager.getEngines()
                _uiState.update { it.copy(engines = engines, isLoadingEngines = false) }
                loadVoices(settings.value.enginePackage)
            }
    }

    fun selectEngine(packageName: String) {
        settingsRepository.setEngine(packageName)
        loadVoices(settings.value.enginePackage)
    }

    fun refreshVoices() {
        loadVoices(settings.value.enginePackage)
    }

    fun setVoice(name: String) {
        settingsRepository.setVoice(name)
    }

    fun setSpeechRate(rate: Float) {
        settingsRepository.setSpeechRate(rate)
    }

    fun setPitch(pitch: Float) {
        settingsRepository.setPitch(pitch)
    }

    fun preview(sample: String) {
        val state = previewState.value
        if (
            state is TextToSpeechManager.State.Preparing ||
                state is TextToSpeechManager.State.Reading
        ) {
            textToSpeechManager.stopPreview()
        } else {
            textToSpeechManager.preview(sample)
        }
    }

    fun stopPreview() {
        textToSpeechManager.stopPreview()
    }

    private fun loadVoices(enginePackage: String) {
        voicesJob?.cancel()
        voicesJob =
            viewModelScope.launch {
                _uiState.update { it.copy(isLoadingVoices = true, voices = emptyList()) }
                val voices = textToSpeechManager.getVoices(enginePackage)
                _uiState.update { it.copy(voices = voices, isLoadingVoices = false) }
            }
    }

    override fun onCleared() {
        textToSpeechManager.stopPreview()
        super.onCleared()
    }
}

data class TtsSettingsUiState(
    val engines: List<TtsEngine> = emptyList(),
    val voices: List<TtsVoice> = emptyList(),
    val isLoadingEngines: Boolean = false,
    val isLoadingVoices: Boolean = false,
)
