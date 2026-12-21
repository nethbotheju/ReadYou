package me.ash.reader.domain.service

import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import me.ash.reader.infrastructure.rss.GoogleNewsLinkResolver
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleNewsLinkResolverTest {

    private val resolver = GoogleNewsLinkResolver(OkHttpClient(), Dispatchers.Unconfined)

    @Test
    fun `extracts article id from google news urls`() {
        assertEquals(
            "CBMiowFBVV95",
            resolver.articleIdFromUrl(
                "https://news.google.com/rss/articles/CBMiowFBVV95?oc=5".toHttpUrlOrNull()!!
            ),
        )
        assertEquals(
            "abc123",
            resolver.articleIdFromUrl("https://news.google.com/read/abc123".toHttpUrlOrNull()!!),
        )
        assertNull(resolver.articleIdFromUrl("https://example.com/rss/articles/abc".toHttpUrlOrNull()!!))
    }

    @Test
    fun `builds batchexecute request body`() {
        val body = resolver.buildBatchRequestBody("art-id", "1797832311", "signature")
        assertTrue(body.startsWith("f.req="))
        val decoded = URLDecoder.decode(body.removePrefix("f.req="), "UTF-8")
        assertTrue(decoded.contains("Fbv4je"))
        assertTrue(decoded.contains("garturlreq"))
        assertTrue(decoded.contains("art-id"))
        assertTrue(decoded.contains("1797832311"))
        assertTrue(decoded.contains("signature"))
        assertTrue(decoded.contains("US:en"))
    }

    @Test
    fun `parses batchexecute response url`() {
        val response =
            ")]}'\n\n" +
                """[["wrb.fr","Fbv4je","[\"garturlres\",\"https://example.com/article\"]",null,null,null,"0"],["di",1],["e",2]]"""
        assertEquals("https://example.com/article", resolver.parseBatchResponse(response))
    }

    @Test
    fun `returns null for unusable response`() {
        assertNull(resolver.parseBatchResponse("broken"))
        assertNull(resolver.parseBatchResponse(")]}'\n\n[[]]"))
    }
}
