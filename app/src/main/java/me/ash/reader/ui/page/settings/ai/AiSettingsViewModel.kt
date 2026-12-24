package me.ash.reader.ui.page.settings.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ash.reader.domain.ai.AiProvider
import me.ash.reader.domain.service.AiClient
import me.ash.reader.domain.service.AiDigestGeneration
import me.ash.reader.domain.service.AiDigestGenerator
import me.ash.reader.domain.service.AiDigestScheduler
import me.ash.reader.domain.service.AiSettingsRepository

@HiltViewModel
class AiSettingsViewModel
@Inject
constructor(
    private val aiSettingsRepository: AiSettingsRepository,
    private val aiClient: AiClient,
    private val aiDigestGenerator: AiDigestGenerator,
    private val aiDigestScheduler: AiDigestScheduler,
) : ViewModel() {

    val settings = aiSettingsRepository.settings

    private val _uiState = MutableStateFlow(AiSettingsUiState())
    val uiState: StateFlow<AiSettingsUiState> = _uiState.asStateFlow()

    fun setProvider(provider: AiProvider) {
        aiSettingsRepository.setProvider(provider)
        clearTestResult()
    }

    fun setApiKey(key: String) {
        aiSettingsRepository.setApiKey(settings.value.provider, key)
        clearTestResult()
    }

    fun setModel(model: String) {
        aiSettingsRepository.setModel(settings.value.provider, model)
        clearTestResult()
    }

    fun setBaseUrl(url: String) {
        aiSettingsRepository.setBaseUrl(settings.value.provider, url)
        clearTestResult()
    }

    fun setCustomPrompt(prompt: String) {
        aiSettingsRepository.setCustomPrompt(prompt)
    }

    fun setDigestEnabled(enabled: Boolean) {
        aiSettingsRepository.setDigestEnabled(enabled)
        aiDigestScheduler.reschedule()
    }

    fun setDigestTime(minutes: Int) {
        aiSettingsRepository.setDigestTime(minutes)
        if (settings.value.digestEnabled) {
            aiDigestScheduler.reschedule()
        }
    }

    fun onSettingsResumed() {
        if (settings.value.digestEnabled) {
            aiDigestScheduler.ensureScheduled()
        }
    }

    fun testConnection() {
        if (_uiState.value.isTesting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, testResult = null) }
            val result = aiClient.testConnection()
            _uiState.update {
                it.copy(
                    isTesting = false,
                    testResult =
                        result.fold(
                            onSuccess = { TestResult(success = true, message = null) },
                            onFailure = { error ->
                                TestResult(
                                    success = false,
                                    message = error.message ?: error.javaClass.simpleName,
                                )
                            },
                        ),
                )
            }
        }
    }

    fun generateNow() {
        if (_uiState.value.isGenerating) return
        viewModelScope.launch {
            _uiState.update { it.copy(isGenerating = true, generateOutcome = null) }
            val result = aiDigestGenerator.generate()
            _uiState.update {
                it.copy(
                    isGenerating = false,
                    generateOutcome =
                        result.fold(
                            onSuccess = { outcome ->
                                when (outcome) {
                                    is AiDigestGeneration.Created ->
                                        GenerateOutcome.Success(outcome.storyCount)
                                    is AiDigestGeneration.NoArticles ->
                                        GenerateOutcome.Message(outcome.reason)
                                }
                            },
                            onFailure = { error ->
                                GenerateOutcome.Message(error.message ?: error.javaClass.simpleName)
                            },
                        ),
                )
            }
        }
    }

    private fun clearTestResult() {
        _uiState.update { it.copy(testResult = null) }
    }
}

data class AiSettingsUiState(
    val isTesting: Boolean = false,
    val testResult: TestResult? = null,
    val isGenerating: Boolean = false,
    val generateOutcome: GenerateOutcome? = null,
)

data class TestResult(val success: Boolean, val message: String?)

sealed interface GenerateOutcome {
    data class Success(val storyCount: Int) : GenerateOutcome

    data class Message(val message: String) : GenerateOutcome
}
