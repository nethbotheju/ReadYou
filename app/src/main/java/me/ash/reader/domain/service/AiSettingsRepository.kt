package me.ash.reader.domain.service

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import me.ash.reader.domain.ai.AiProvider
import me.ash.reader.domain.ai.AiSettings

@Singleton
class AiSettingsRepository
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AiSettings> = _settings.asStateFlow()

    fun setProvider(provider: AiProvider) {
        prefs.edit().putString(KEY_PROVIDER, provider.name).apply()
        _settings.update { it.withProvider(provider) }
    }

    fun setApiKey(provider: AiProvider, key: String) {
        val trimmed = key.trim()
        prefs.edit().putString(apiKeyPref(provider), AiSecretCipher.encrypt(trimmed)).apply()
        _settings.update { it.withApiKey(provider, trimmed) }
    }

    fun setModel(provider: AiProvider, model: String) {
        val trimmed = model.trim()
        prefs.edit().putString(modelPref(provider), trimmed).apply()
        _settings.update { it.withModel(provider, trimmed) }
    }

    fun setBaseUrl(provider: AiProvider, url: String) {
        val trimmed = url.trim()
        prefs.edit().putString(baseUrlPref(provider), trimmed).apply()
        _settings.update { it.withBaseUrl(provider, trimmed) }
    }

    fun setDigestEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DIGEST_ENABLED, enabled).apply()
        _settings.update { it.copy(digestEnabled = enabled) }
    }

    fun setDigestTime(minutes: Int) {
        val value = minutes.coerceIn(0, 24 * 60 - 1)
        prefs.edit().putInt(KEY_DIGEST_TIME, value).apply()
        _settings.update { it.copy(digestTimeMinutes = value) }
    }

    fun setCustomPrompt(prompt: String) {
        val value = prompt.trim()
        prefs.edit().putString(KEY_CUSTOM_PROMPT, value).apply()
        _settings.update { it.copy(customPrompt = value) }
    }

    private fun load(): AiSettings {
        val provider =
            runCatching { AiProvider.valueOf(prefs.getString(KEY_PROVIDER, null) ?: "") }
                .getOrDefault(AiProvider.GEMINI)
        var sessionId = prefs.getString(KEY_SESSION_ID, null).orEmpty()
        if (sessionId.isBlank()) {
            sessionId = "ses_" + UUID.randomUUID().toString().replace("-", "")
            prefs.edit().putString(KEY_SESSION_ID, sessionId).apply()
        }
        return AiSettings(
            provider = provider,
            geminiApiKey = AiSecretCipher.decrypt(prefs.getString(KEY_GEMINI_API_KEY, null).orEmpty()),
            geminiModel = prefs.getString(KEY_GEMINI_MODEL, null).orEmpty(),
            geminiBaseUrl = prefs.getString(KEY_GEMINI_BASE_URL, null).orEmpty(),
            opencodeApiKey = AiSecretCipher.decrypt(prefs.getString(KEY_OPENCODE_API_KEY, null).orEmpty()),
            opencodeModel = prefs.getString(KEY_OPENCODE_MODEL, null).orEmpty(),
            opencodeBaseUrl = prefs.getString(KEY_OPENCODE_BASE_URL, null).orEmpty(),
            digestEnabled = prefs.getBoolean(KEY_DIGEST_ENABLED, false),
            digestTimeMinutes = prefs.getInt(KEY_DIGEST_TIME, AiSettings.DEFAULT_DIGEST_TIME_MINUTES),
            customPrompt = prefs.getString(KEY_CUSTOM_PROMPT, null).orEmpty(),
            opencodeSessionId = sessionId,
        )
    }

    private fun apiKeyPref(provider: AiProvider) =
        when (provider) {
            AiProvider.GEMINI -> KEY_GEMINI_API_KEY
            AiProvider.OPENCODE_GO -> KEY_OPENCODE_API_KEY
        }

    private fun modelPref(provider: AiProvider) =
        when (provider) {
            AiProvider.GEMINI -> KEY_GEMINI_MODEL
            AiProvider.OPENCODE_GO -> KEY_OPENCODE_MODEL
        }

    private fun baseUrlPref(provider: AiProvider) =
        when (provider) {
            AiProvider.GEMINI -> KEY_GEMINI_BASE_URL
            AiProvider.OPENCODE_GO -> KEY_OPENCODE_BASE_URL
        }

    private companion object {
        const val PREFS_NAME = "ai_settings"
        const val KEY_PROVIDER = "provider"
        const val KEY_GEMINI_API_KEY = "gemini_api_key"
        const val KEY_GEMINI_MODEL = "gemini_model"
        const val KEY_GEMINI_BASE_URL = "gemini_base_url"
        const val KEY_OPENCODE_API_KEY = "opencode_api_key"
        const val KEY_OPENCODE_MODEL = "opencode_model"
        const val KEY_OPENCODE_BASE_URL = "opencode_base_url"
        const val KEY_DIGEST_ENABLED = "digest_enabled"
        const val KEY_DIGEST_TIME = "digest_time"
        const val KEY_CUSTOM_PROMPT = "custom_prompt"
        const val KEY_SESSION_ID = "opencode_session_id"
    }
}

private object AiSecretCipher {
    private const val KEY_ALIAS = "readyou_ai_secret_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH_BITS = 128
    private const val PREFIX = "v1:"

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
            PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrDefault("")
    }

    fun decrypt(encoded: String): String {
        if (encoded.isEmpty()) return ""
        if (!encoded.startsWith(PREFIX)) return ""
        return runCatching {
            val combined = Base64.decode(encoded.removePrefix(PREFIX), Base64.NO_WRAP)
            if (combined.size <= IV_LENGTH) return ""
            val iv = combined.copyOfRange(0, IV_LENGTH)
            val encrypted = combined.copyOfRange(IV_LENGTH, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val generator =
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
