package me.ash.reader.domain.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.ash.reader.domain.ai.AiProvider
import me.ash.reader.domain.ai.AiSettings
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class AiClientTest {

    private fun settingsRepository(settings: AiSettings): AiSettingsRepository {
        val repository = mock<AiSettingsRepository>()
        whenever(repository.settings).thenReturn(MutableStateFlow(settings))
        return repository
    }

    @Test
    fun `calls gemini generate content with api key header and parses text`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setBody("""{"candidates":[{"content":{"parts":[{"text":"OK"}]}}]}""")
            )
            val base = server.url("/").toString().removeSuffix("/")
            val repository =
                settingsRepository(
                    AiSettings(
                        provider = AiProvider.GEMINI,
                        geminiApiKey = "gem-key",
                        geminiModel = "gemini-test",
                        geminiBaseUrl = base,
                    )
                )
            val client = AiClient(OkHttpClient(), repository, Dispatchers.IO)

            val result = client.complete("You are helpful", "Say OK")

            assertEquals("OK", result.getOrThrow())
            val request = server.takeRequest()
            assertEquals("/models/gemini-test:generateContent", request.path)
            assertEquals("gem-key", request.getHeader("x-goog-api-key"))
            val body = request.body.readUtf8()
            assertTrue(body.contains("You are helpful"))
            assertTrue(body.contains("Say OK"))
        }
    }

    @Test
    fun `calls opencode go chat completions with bearer and session headers`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody("""{"choices":[{"message":{"content":"Hello"}}]}""")
            )
            val base = server.url("/").toString().removeSuffix("/")
            val repository =
                settingsRepository(
                    AiSettings(
                        provider = AiProvider.OPENCODE_GO,
                        opencodeApiKey = "go-key",
                        opencodeModel = "kimi-k3",
                        opencodeBaseUrl = base,
                        opencodeSessionId = "ses_test",
                    )
                )
            val client = AiClient(OkHttpClient(), repository, Dispatchers.IO)

            val result = client.complete("sys", "user")

            assertEquals("Hello", result.getOrThrow())
            val request = server.takeRequest()
            assertEquals("/openai/v1/chat/completions", request.path)
            assertEquals("Bearer go-key", request.getHeader("Authorization"))
            assertEquals("ses_test", request.getHeader("x-opencode-session"))
            val body = request.body.readUtf8()
            assertTrue(body.contains("kimi-k3"))
            assertTrue(body.contains("system"))
            assertTrue(body.contains("user"))
        }
    }

    @Test
    fun `surfaces provider error messages`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(401)
                    .setBody("""{"error":{"message":"Invalid API key"}}""")
            )
            val base = server.url("/").toString().removeSuffix("/")
            val repository =
                settingsRepository(
                    AiSettings(
                        provider = AiProvider.GEMINI,
                        geminiApiKey = "bad-key",
                        geminiModel = "gemini-test",
                        geminiBaseUrl = base,
                    )
                )
            val client = AiClient(OkHttpClient(), repository, Dispatchers.IO)

            val result = client.complete("sys", "user")

            assertTrue(result.isFailure)
            val message = result.exceptionOrNull()?.message.orEmpty()
            assertTrue(message.contains("401"))
            assertTrue(message.contains("Invalid API key"))
        }
    }

    @Test
    fun `fails early without api key or model`() = runBlocking {
        val repository = settingsRepository(AiSettings(provider = AiProvider.GEMINI))
        val client = AiClient(OkHttpClient(), repository, Dispatchers.IO)

        val result = client.complete("sys", "user")

        assertTrue(result.isFailure)
    }
}
