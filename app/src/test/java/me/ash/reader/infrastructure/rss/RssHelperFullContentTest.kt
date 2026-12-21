package me.ash.reader.infrastructure.rss

import android.content.Context
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.ash.reader.infrastructure.di.USER_AGENT_STRING
import me.ash.reader.infrastructure.di.UserAgentInterceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class RssHelperFullContentTest {

    private val httpArticleHtml =
        """
        <html>
          <head><title>Headline</title></head>
          <body>
            <article>
              <h1>Headline</h1>
              <p>Body paragraph one contains plenty of text for the readability algorithm to keep this node and score the article body properly.</p>
              <p>Body paragraph two continues the article with additional content so that the extractor can reliably identify the main block of content.</p>
              <p>Body paragraph three closes the article and makes sure the main content block is selected instead of surrounding page elements.</p>
              <p>Body paragraph four adds even more substance to the page so the HTTP extraction easily clears the minimum length threshold used by the fallback logic.</p>
              <p>Body paragraph five rounds out the fixture and guarantees the readability extractor produces a long enough result without any browser rendering.</p>
            </article>
          </body>
        </html>
        """
            .trimIndent()

    private val shortHttpHtml =
        """
        <html>
          <head><title>Headline</title></head>
          <body><p>Short snippet paragraph from the feed description.</p></body>
        </html>
        """
            .trimIndent()

    private val renderedArticleHtml =
        """
        <html>
          <head><title>Headline</title></head>
          <body>
            <article>
              <h1>Headline</h1>
              <p>Rendered paragraph one comes from the browser-rendered page and contains the full article text the server would not give to a plain HTTP client.</p>
              <p>Rendered paragraph two adds more detail so the readability extractor can find the article body inside the rendered DOM without any trouble.</p>
              <p>Rendered paragraph three finishes the rendered article content and confirms that the webview fallback path is the one being used here.</p>
            </article>
          </body>
        </html>
        """
            .trimIndent()

    private class FakeRenderedPageFetcher(private val html: String?) : RenderedPageFetcher {
        var calls = 0
        var lastUrl: String? = null
        var lastRule: SiteFetchRule? = null

        override suspend fun fetchHtml(url: String, rule: SiteFetchRule?): String? {
            calls++
            lastUrl = url
            lastRule = rule
            return html
        }
    }

    private fun client(): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(UserAgentInterceptor).build()

    @Test
    fun `applies matched site rule headers when fetching full content`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(httpArticleHtml).setHeader("Content-Type", "text/html; charset=UTF-8")
            )
            val url = server.url("/article").toString()
            val repository = mock<SiteRuleRepository>()
            whenever(repository.ruleFor(url)) doReturn
                SiteFetchRule(
                    userAgent = "Googlebot",
                    referer = "https://www.google.com/",
                    xForwardedFor = "66.249.66.1",
                )
            val fetcher = FakeRenderedPageFetcher(renderedArticleHtml)

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository, fetcher, mock<GoogleNewsLinkResolver>())
            val content = helper.parseFullContent(url, "Headline")

            val request = server.takeRequest()
            assertEquals("Googlebot", request.getHeader("User-Agent"))
            assertEquals("https://www.google.com/", request.getHeader("Referer"))
            assertEquals("66.249.66.1", request.getHeader("X-Forwarded-For"))
            assertTrue(content.contains("Body paragraph one"))
            assertEquals(0, fetcher.calls)
        }
    }

    @Test
    fun `uses default user agent when no site rule matches`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(httpArticleHtml).setHeader("Content-Type", "text/html; charset=UTF-8")
            )
            val url = server.url("/article").toString()
            val repository = mock<SiteRuleRepository> { on { ruleFor(url) } doReturn null }
            val fetcher = FakeRenderedPageFetcher(null)

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository, fetcher, mock<GoogleNewsLinkResolver>())
            helper.parseFullContent(url, "Headline")

            val request = server.takeRequest()
            assertEquals(USER_AGENT_STRING, request.getHeader("User-Agent"))
        }
    }

    @Test
    fun `falls back to rendered page when http extraction is too short`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(shortHttpHtml).setHeader("Content-Type", "text/html; charset=UTF-8")
            )
            val url = server.url("/article").toString()
            val rule = SiteFetchRule(userAgent = "Googlebot")
            val repository = mock<SiteRuleRepository> { on { ruleFor(url) } doReturn rule }
            val fetcher = FakeRenderedPageFetcher(renderedArticleHtml)

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository, fetcher, mock<GoogleNewsLinkResolver>())
            val content = helper.parseFullContent(url, "Headline")

            assertTrue(content.contains("Rendered paragraph one"))
            assertEquals(1, fetcher.calls)
            assertEquals(url, fetcher.lastUrl)
            assertEquals(rule, fetcher.lastRule)
        }
    }

    @Test
    fun `falls back to rendered page when http request fails`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
            val url = server.url("/article").toString()
            val repository = mock<SiteRuleRepository>()
            whenever(repository.ruleFor(url)) doReturn SiteFetchRule(userAgent = "Googlebot")
            val fetcher = FakeRenderedPageFetcher(renderedArticleHtml)

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository, fetcher, mock<GoogleNewsLinkResolver>())
            val content = helper.parseFullContent(url, "Headline")

            assertTrue(content.contains("Rendered paragraph one"))
            assertEquals(1, fetcher.calls)
        }
    }

    @Test
    fun `reports http error when both http and rendered fallback fail`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
            val url = server.url("/article").toString()
            val repository = mock<SiteRuleRepository> { on { ruleFor(url) } doReturn null }
            val fetcher = FakeRenderedPageFetcher(null)

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository, fetcher, mock<GoogleNewsLinkResolver>())
            try {
                helper.parseFullContent(url, "Headline")
                fail("Expected IOException")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("403"))
            }
        }
    }

    @Test
    fun `skips rendered fallback when http article is complete`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(httpArticleHtml).setHeader("Content-Type", "text/html; charset=UTF-8")
            )
            val url = server.url("/article").toString()
            val repository = mock<SiteRuleRepository> { on { ruleFor(url) } doReturn null }
            val fetcher = FakeRenderedPageFetcher(null)

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository, fetcher, mock<GoogleNewsLinkResolver>())
            val content = helper.parseFullContent(url, "Headline")

            assertNull(fetcher.lastUrl)
            assertTrue(content.contains("Body paragraph three"))
            assertEquals(0, fetcher.calls)
        }
    }

    @Test
    fun `does not use rendered fallback when disabled`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
            val url = server.url("/article").toString()
            val repository = mock<SiteRuleRepository> { on { ruleFor(url) } doReturn null }
            val fetcher = FakeRenderedPageFetcher(renderedArticleHtml)

            val helper = RssHelper(mock<Context>(), Dispatchers.IO, client(), repository, fetcher, mock<GoogleNewsLinkResolver>())
            try {
                helper.parseFullContent(url, "Headline", allowRenderedFallback = false)
                fail("Expected IOException")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("403"))
            }
            assertEquals(0, fetcher.calls)
        }
    }
}
