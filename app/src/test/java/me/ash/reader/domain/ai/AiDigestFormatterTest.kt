package me.ash.reader.domain.ai

import java.util.Date
import me.ash.reader.domain.model.article.Article
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiDigestFormatterTest {

    private fun article(id: String, title: String) =
        Article(
            id = id,
            date = Date(),
            title = title,
            author = null,
            rawDescription = "<p>Body</p>",
            shortDescription = "short",
            img = null,
            link = "https://example.com/$id",
            feedId = "feed",
            accountId = 1,
        )

    @Test
    fun `parses plain json response`() {
        val raw =
            """
            {
              "title": "Chips, climate math, and a longevity reality check",
              "items": [
                { "id": "a1", "summary": "First summary.", "points": ["p1", "p2", "p3"] }
              ]
            }
            """
                .trimIndent()
        val parsed = AiDigestFormatter.parseResponse(raw)
        assertNotNull(parsed)
        assertEquals("Chips, climate math, and a longevity reality check", parsed!!.title)
        assertEquals(1, parsed.items.size)
        assertEquals("a1", parsed.items.first().id)
        assertEquals(listOf("p1", "p2", "p3"), parsed.items.first().points)
    }

    @Test
    fun `parses json wrapped in code fence`() {
        val raw =
            """
            ```json
            {"title": "Fenced title", "items": [{"id": "a1", "summary": "s", "points": []}]}
            ```
            """
                .trimIndent()
        val parsed = AiDigestFormatter.parseResponse(raw)
        assertEquals("Fenced title", parsed?.title)
    }

    @Test
    fun `returns null for invalid response`() {
        assertNull(AiDigestFormatter.parseResponse("not json at all"))
        assertNull(AiDigestFormatter.parseResponse(""))
    }

    @Test
    fun `article link round trips through url encoding`() {
        val id = "1\$abc-def_123"
        val link = AiDigest.articleLink(id)
        assertTrue(link.startsWith(AiDigest.ARTICLE_LINK_PREFIX))
        assertEquals(id, AiDigest.articleIdFromLink(link))
        assertNull(AiDigest.articleIdFromLink("https://example.com/article"))
    }

    @Test
    fun `builds html with categories points summaries and links`() {
        val a1 = article("a1", "AI chips are getting cheaper")
        val a2 = article("a2", "A popular title with <b>markup</b>")
        val categories =
            listOf(
                AiDigestCategory(
                    name = "Tech",
                    entries =
                        listOf(
                            DigestArticleEntry(
                                article = a1,
                                feedName = "MIT",
                                groupId = "tech",
                                summary = "Summary one.",
                                points = listOf("Point one", "Point two"),
                            )
                        ),
                ),
                AiDigestCategory(
                    name = "News",
                    entries =
                        listOf(
                            DigestArticleEntry(
                                article = a2,
                                feedName = "BBC",
                                groupId = "news",
                                summary = "Summary two.",
                                points = emptyList(),
                            )
                        ),
                ),
            )
        val html = AiDigestFormatter.buildHtml(categories, "Google Gemini", "gemini-test", 2)
        assertTrue(html.contains("<h2>Tech</h2>"))
        assertTrue(html.contains("<h2>News</h2>"))
        assertTrue(html.contains(AiDigest.articleLink("a1")))
        assertTrue(html.contains("Point one"))
        assertTrue(html.contains("Summary one."))
        assertTrue(html.contains("&lt;b&gt;markup&lt;/b&gt;"))
        assertFalse(html.contains("<b>markup</b>"))
        assertTrue(html.contains("Summarized with Google Gemini (gemini-test) · 2 stories"))
        assertFalse(html.contains("<ul></ul>"))
    }
}
