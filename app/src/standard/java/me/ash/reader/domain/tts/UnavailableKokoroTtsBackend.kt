package me.ash.reader.domain.tts

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Singleton
class UnavailableKokoroTtsBackend @Inject constructor() : KokoroTtsBackend {
    override val isAvailable: Boolean = false

    override val voices: List<KokoroVoice> = emptyList()

    private val _modelState = MutableStateFlow<KokoroModelState>(KokoroModelState.NotDownloaded)
    override val modelState: StateFlow<KokoroModelState> = _modelState.asStateFlow()

    override fun startModelDownload() = Unit

    override fun cancelModelDownload() = Unit

    override fun deleteModel() = Unit

    override suspend fun prepare(): Boolean = false

    override fun sampleRate(): Int = 24000

    override fun synthesizeStream(
        text: String,
        voiceId: String,
        speed: Float,
        onSamples: (FloatArray) -> Boolean,
    ): Boolean = false

    override fun cancel() = Unit
}
