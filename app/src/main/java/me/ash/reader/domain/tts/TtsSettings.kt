package me.ash.reader.domain.tts

import java.util.Locale

enum class TtsProvider {
    SYSTEM,
    KOKORO,
}

data class TtsSettings(
    val provider: TtsProvider = TtsProvider.SYSTEM,
    val enginePackage: String = "",
    val voiceName: String = "",
    val kokoroVoice: String = DEFAULT_KOKORO_VOICE,
    val speechRate: Float = DEFAULT_SPEECH_RATE,
    val pitch: Float = DEFAULT_PITCH,
) {
    companion object {
        const val MIN_SPEECH_RATE = 0.5f
        const val MAX_SPEECH_RATE = 2.0f
        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2.0f
        const val DEFAULT_SPEECH_RATE = 1.0f
        const val DEFAULT_PITCH = 1.0f
        const val DEFAULT_KOKORO_VOICE = "af_heart"
    }
}

data class TtsEngine(
    val packageName: String,
    val label: String,
)

data class TtsVoice(
    val name: String,
    val locale: Locale,
    val quality: Int,
    val latency: Int,
    val isNetworkRequired: Boolean,
)
