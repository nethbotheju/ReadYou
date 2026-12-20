package me.ash.reader.domain.ai

enum class AiProvider(
    val displayName: String,
    val defaultBaseUrl: String,
    val modelHint: String,
) {
    GEMINI(
        displayName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        modelHint = "gemini-2.5-flash",
    ),
    OPENCODE_GO(
        displayName = "OpenCode Go",
        defaultBaseUrl = "https://opencode.ai/inference/go",
        modelHint = "kimi-k3",
    ),
}

data class AiSettings(
    val provider: AiProvider = AiProvider.GEMINI,
    val geminiApiKey: String = "",
    val geminiModel: String = "",
    val geminiBaseUrl: String = "",
    val opencodeApiKey: String = "",
    val opencodeModel: String = "",
    val opencodeBaseUrl: String = "",
    val digestEnabled: Boolean = false,
    val digestTimeMinutes: Int = DEFAULT_DIGEST_TIME_MINUTES,
    val customPrompt: String = "",
    val opencodeSessionId: String = "",
) {
    fun apiKey(provider: AiProvider = this.provider): String =
        when (provider) {
            AiProvider.GEMINI -> geminiApiKey
            AiProvider.OPENCODE_GO -> opencodeApiKey
        }

    fun model(provider: AiProvider = this.provider): String =
        when (provider) {
            AiProvider.GEMINI -> geminiModel
            AiProvider.OPENCODE_GO -> opencodeModel
        }

    fun baseUrl(provider: AiProvider = this.provider): String =
        when (provider) {
            AiProvider.GEMINI -> geminiBaseUrl
            AiProvider.OPENCODE_GO -> opencodeBaseUrl
        }

    fun isConfigured(provider: AiProvider = this.provider): Boolean =
        apiKey(provider).isNotBlank() && model(provider).isNotBlank()

    fun withProvider(provider: AiProvider) = copy(provider = provider)

    fun withApiKey(provider: AiProvider, key: String) =
        when (provider) {
            AiProvider.GEMINI -> copy(geminiApiKey = key)
            AiProvider.OPENCODE_GO -> copy(opencodeApiKey = key)
        }

    fun withModel(provider: AiProvider, model: String) =
        when (provider) {
            AiProvider.GEMINI -> copy(geminiModel = model)
            AiProvider.OPENCODE_GO -> copy(opencodeModel = model)
        }

    fun withBaseUrl(provider: AiProvider, url: String) =
        when (provider) {
            AiProvider.GEMINI -> copy(geminiBaseUrl = url)
            AiProvider.OPENCODE_GO -> copy(opencodeBaseUrl = url)
        }

    companion object {
        const val DEFAULT_DIGEST_TIME_MINUTES = 8 * 60
    }
}
