package me.ash.reader.domain.service

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import me.ash.reader.domain.tts.TtsProvider
import me.ash.reader.domain.tts.TtsSettings

@Singleton
class TtsSettingsRepository
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<TtsSettings> = _settings.asStateFlow()

    fun setProvider(provider: TtsProvider) {
        prefs.edit().putString(KEY_PROVIDER, provider.name).apply()
        _settings.update { it.copy(provider = provider) }
    }

    fun setKokoroVoice(voiceId: String) {
        val value = voiceId.trim().ifBlank { TtsSettings.DEFAULT_KOKORO_VOICE }
        prefs.edit().putString(KEY_KOKORO_VOICE, value).apply()
        _settings.update { it.copy(kokoroVoice = value) }
    }

    fun setEngine(packageName: String) {
        val value = packageName.trim()
        if (_settings.value.enginePackage == value) return
        prefs.edit().putString(KEY_ENGINE, value).remove(KEY_VOICE).apply()
        _settings.update { it.copy(enginePackage = value, voiceName = "") }
    }

    fun setVoice(name: String) {
        val value = name.trim()
        prefs.edit().putString(KEY_VOICE, value).apply()
        _settings.update { it.copy(voiceName = value) }
    }

    fun setSpeechRate(rate: Float) {
        val value = rate.coerceIn(TtsSettings.MIN_SPEECH_RATE, TtsSettings.MAX_SPEECH_RATE)
        prefs.edit().putFloat(KEY_SPEECH_RATE, value).apply()
        _settings.update { it.copy(speechRate = value) }
    }

    fun setPitch(pitch: Float) {
        val value = pitch.coerceIn(TtsSettings.MIN_PITCH, TtsSettings.MAX_PITCH)
        prefs.edit().putFloat(KEY_PITCH, value).apply()
        _settings.update { it.copy(pitch = value) }
    }

    private fun load(): TtsSettings =
        TtsSettings(
            provider =
                runCatching { TtsProvider.valueOf(prefs.getString(KEY_PROVIDER, null) ?: "") }
                    .getOrDefault(TtsProvider.SYSTEM),
            enginePackage = prefs.getString(KEY_ENGINE, null).orEmpty(),
            voiceName = prefs.getString(KEY_VOICE, null).orEmpty(),
            kokoroVoice =
                prefs.getString(KEY_KOKORO_VOICE, null)?.takeIf { it.isNotBlank() }
                    ?: TtsSettings.DEFAULT_KOKORO_VOICE,
            speechRate =
                prefs.getFloat(KEY_SPEECH_RATE, TtsSettings.DEFAULT_SPEECH_RATE)
                    .coerceIn(TtsSettings.MIN_SPEECH_RATE, TtsSettings.MAX_SPEECH_RATE),
            pitch =
                prefs.getFloat(KEY_PITCH, TtsSettings.DEFAULT_PITCH)
                    .coerceIn(TtsSettings.MIN_PITCH, TtsSettings.MAX_PITCH),
        )

    private companion object {
        const val PREFS_NAME = "tts_settings"
        const val KEY_PROVIDER = "provider"
        const val KEY_KOKORO_VOICE = "kokoro_voice"
        const val KEY_ENGINE = "engine_package"
        const val KEY_VOICE = "voice_name"
        const val KEY_SPEECH_RATE = "speech_rate"
        const val KEY_PITCH = "pitch"
    }
}
