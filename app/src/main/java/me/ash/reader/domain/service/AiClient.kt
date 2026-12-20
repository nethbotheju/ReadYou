package me.ash.reader.domain.service

import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.ash.reader.domain.ai.AiProvider
import me.ash.reader.domain.ai.AiSettings
import me.ash.reader.infrastructure.di.IODispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.executeAsync
import okhttp3.internal.commonIsSuccessful
import timber.log.Timber

@Singleton
class AiClient
@Inject
constructor(
    okHttpClient: OkHttpClient,
    private val settingsRepository: AiSettingsRepository,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val client =
        okHttpClient
            .newBuilder()
            .callTimeout(120, TimeUnit.SECONDS)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun testConnection(): Result<String> {
        return complete(
            systemPrompt = "You are a helpful assistant. Reply with a short confirmation.",
            userPrompt = "Reply with OK.",
        )
    }

    suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> {
        val settings = settingsRepository.settings.value
        val provider = settings.provider
        val apiKey = settings.apiKey(provider).trim()
        val model = settings.model(provider).trim()
        if (apiKey.isBlank()) return Result.failure(IOException("API key is not set"))
        if (model.isBlank()) return Result.failure(IOException("Model is not set"))

        return withContext(ioDispatcher) {
            try {
                val text =
                    when (provider) {
                        AiProvider.GEMINI ->
                            callGemini(settings, apiKey, model, systemPrompt, userPrompt)
                        AiProvider.OPENCODE_GO ->
                            callOpenCodeGo(settings, apiKey, model, systemPrompt, userPrompt)
                    }
                if (text.isBlank()) {
                    Result.failure(IOException("Empty response from AI provider"))
                } else {
                    Result.success(text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private suspend fun callGemini(
        settings: AiSettings,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
    ): String {
        val base =
            settings
                .baseUrl(AiProvider.GEMINI)
                .ifBlank { AiProvider.GEMINI.defaultBaseUrl }
                .trimEnd('/')
        val cleanModel = model.removePrefix("models/")
        val url = "$base/models/$cleanModel:generateContent"
        val body =
            buildJsonObject {
                    put(
                        "systemInstruction",
                        buildJsonObject {
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", systemPrompt) })
                                },
                            )
                        },
                    )
                    put(
                        "contents",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put(
                                        "parts",
                                        buildJsonArray {
                                            add(buildJsonObject { put("text", userPrompt) })
                                        },
                                    )
                                }
                            )
                        },
                    )
                }
                .toString()
        val request =
            Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build()

        val response = client.newCall(request).executeAsync()
        return response.use { resp ->
            val payload = resp.body.string()
            if (!resp.commonIsSuccessful) {
                throw IOException("Gemini HTTP ${resp.code}: ${extractErrorMessage(payload)}")
            }
            val root = json.parseToJsonElement(payload).jsonObject
            val text =
                root["candidates"]
                    ?.jsonArray
                    ?.asSequence()
                    ?.flatMap { candidate ->
                        candidate.jsonObject["content"]
                            ?.jsonObject
                            ?.get("parts")
                            ?.jsonArray
                            ?.asSequence()
                            ?: emptySequence()
                    }
                    ?.mapNotNull { part ->
                        part.jsonObject["text"]?.jsonPrimitive?.contentOrNull
                    }
                    ?.joinToString("")
                    .orEmpty()
            if (text.isBlank()) {
                val reason =
                    root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                        ?: root["promptFeedback"]
                            ?.jsonObject
                            ?.get("blockReason")
                            ?.jsonPrimitive
                            ?.contentOrNull
                throw IOException(reason ?: "Gemini returned no text")
            }
            text
        }
    }

    private suspend fun callOpenCodeGo(
        settings: AiSettings,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
    ): String {
        val base =
            settings
                .baseUrl(AiProvider.OPENCODE_GO)
                .ifBlank { AiProvider.OPENCODE_GO.defaultBaseUrl }
                .trimEnd('/')
        val url =
            if (base.contains("/chat/completions")) base
            else "$base/openai/v1/chat/completions"
        val sessionId =
            settings.opencodeSessionId.ifBlank {
                "ses_" + UUID.randomUUID().toString().replace("-", "")
            }
        val body =
            buildJsonObject {
                    put("model", model)
                    put(
                        "messages",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", "system")
                                    put("content", systemPrompt)
                                }
                            )
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put("content", userPrompt)
                                }
                            )
                        },
                    )
                    put("stream", false)
                }
                .toString()
        val request =
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .header("x-opencode-session", sessionId)
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build()

        val response = client.newCall(request).executeAsync()
        return response.use { resp ->
            val payload = resp.body.string()
            if (!resp.commonIsSuccessful) {
                throw IOException("OpenCode Go HTTP ${resp.code}: ${extractErrorMessage(payload)}")
            }
            val root = json.parseToJsonElement(payload).jsonObject
            val content =
                root["choices"]
                    ?.jsonArray
                    ?.firstOrNull()
                    ?.jsonObject
                    ?.get("message")
                    ?.jsonObject
                    ?.get("content")
            val text =
                when (content) {
                    is JsonPrimitive -> content.contentOrNull.orEmpty()
                    is JsonArray ->
                        content
                            .mapNotNull { part ->
                                when (part) {
                                    is JsonPrimitive -> part.contentOrNull
                                    is JsonObject ->
                                        part.jsonObject["text"]?.jsonPrimitive?.contentOrNull
                                    else -> null
                                }
                            }
                            .joinToString("")
                    else -> ""
                }
            if (text.isBlank()) {
                val reason =
                    root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                throw IOException(reason ?: "OpenCode Go returned no text")
            }
            text
        }
    }

    private fun extractErrorMessage(payload: String): String {
        runCatching {
                val root = json.parseToJsonElement(payload).jsonObject
                val message =
                    root["error"]?.let { error ->
                        when (error) {
                            is JsonObject -> error["message"]?.jsonPrimitive?.contentOrNull
                            is JsonPrimitive -> error.contentOrNull
                            else -> null
                        }
                    }
                if (!message.isNullOrBlank()) return message.take(300)
            }
            .onFailure { Timber.tag("AiClient").d(it, "Unable to parse error body") }
        return payload.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(300)
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
