package me.ash.reader.domain.tts

import java.util.Locale

data class TtsSettings(
    val enginePackage: String = "",
    val voiceName: String = "",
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
