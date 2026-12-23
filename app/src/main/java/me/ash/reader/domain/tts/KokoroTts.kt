package me.ash.reader.domain.tts

import kotlinx.coroutines.flow.StateFlow

data class KokoroVoice(
    val id: String,
    val name: String,
    val language: String,
    val gender: String,
    val speakerId: Int,
)

sealed interface KokoroModelState {
    data object NotDownloaded : KokoroModelState

    data class Downloading(val progress: Int?) : KokoroModelState

    data object Extracting : KokoroModelState

    data object Ready : KokoroModelState

    data class Error(val message: String) : KokoroModelState
}

interface KokoroTtsBackend {
    val isAvailable: Boolean

    val voices: List<KokoroVoice>

    val modelState: StateFlow<KokoroModelState>

    fun startModelDownload()

    fun cancelModelDownload()

    fun deleteModel()

    suspend fun prepare(): Boolean

    fun sampleRate(): Int

    fun synthesizeStream(
        text: String,
        voiceId: String,
        speed: Float,
        onSamples: (FloatArray) -> Boolean,
    ): Boolean

    fun cancel()
}
