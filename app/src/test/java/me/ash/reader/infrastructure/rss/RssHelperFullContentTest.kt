package me.ash.reader.infrastructure.rss

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.ash.reader.infrastructure.di.USER_AGENT_STRING
import me.ash.reader.infrastructure.di.UserAgentInterceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class RssHelperFullContentTest {

    private val articleHtml =
        """
        <html>
          <head><title>Headline</title></head>
          <body>
            <article>
              <h1>Headline</h1>
              <p>Body paragraph one contains enough text for the readability algorithm to keep this node.</p>
              <p>Body paragraph two continues the article with additional content so the extractor can score it.</p>
              <p>Body paragraph three closes the article and makes sure the main content block is selected.</p>
            </article>
          </body>
        </html>
        """
            .trimIndent()

    private fun client(): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(UserAgentInterceptor).build()

    @Test
    fun `applies matched site rule headers when fetching full content`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(articleHtml).setHeader("Content-Type", "text/html; charset=UTF-8"))
            val url = server.url("/article").toString()
            val repository = mock<SiteRuleRepository>()
            whenever(repository.ruleFor(url)) doReturn
                SiteFetchRule(
                    userAgent = "Googlebot",
                    referer = "https://www.google.com/",
                    xForwardedFor = "66.249.66.1",
                )

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository)
            val content = helper.parseFullContent(url, "Headline")

            val request = server.takeRequest()
            assertEquals("Googlebot", request.getHeader("User-Agent"))
            assertEquals("https://www.google.com/", request.getHeader("Referer"))
            assertEquals("66.249.66.1", request.getHeader("X-Forwarded-For"))
            assertTrue(content.contains("Body paragraph one"))
        }
    }

    @Test
    fun `uses default user agent when no site rule matches`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(articleHtml).setHeader("Content-Type", "text/html; charset=UTF-8"))
            val url = server.url("/article").toString()
            val repository = mock<SiteRuleRepository> { on { ruleFor(url) } doReturn null }

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository)
            helper.parseFullContent(url, "Headline")

            val request = server.takeRequest()
            assertEquals(USER_AGENT_STRING, request.getHeader("User-Agent"))
        }
    }
}
