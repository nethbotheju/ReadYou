package me.ash.reader.infrastructure.di

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class UserAgentInterceptorTest {

    private val client = OkHttpClient.Builder().addInterceptor(UserAgentInterceptor).build()

    @Test
    fun `sets default user agent when request has none`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            client.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
            assertEquals(USER_AGENT_STRING, server.takeRequest().getHeader("User-Agent"))
        }
    }

    @Test
    fun `keeps explicit user agent`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            val request = Request.Builder()
                .url(server.url("/"))
                .header("User-Agent", "Googlebot/2.1")
                .build()
            client.newCall(request).execute().close()
            assertEquals("Googlebot/2.1", server.takeRequest().getHeader("User-Agent"))
        }
    }
}
