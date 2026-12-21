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
    fun `parses option a digest response`() {
        val raw =
            """
            {
              "title": "Today's briefing: chips and climate math",
              "overview": "Chip demand and climate math dominate the day.",
              "takeaways": [
                { "articleId": "a1", "text": "Chip demand is reshaping power grids." }
              ],
              "items": [
                { "id": "a1", "summary": "Data centers are turning to gas engines." }
              ]
            }
            """
                .trimIndent()
        val parsed = AiDigestFormatter.parseResponse(raw)
        assertNotNull(parsed)
        assertEquals("Today's briefing: chips and climate math", parsed!!.title)
        assertEquals("Chip demand and climate math dominate the day.", parsed.overview)
        assertEquals(1, parsed.takeaways.size)
        assertEquals("a1", parsed.takeaways.first().articleId)
        assertEquals("Chip demand is reshaping power grids.", parsed.takeaways.first().text)
        assertEquals(1, parsed.items.size)
        assertEquals("a1", parsed.items.first().id)
        assertEquals("Data centers are turning to gas engines.", parsed.items.first().summary)
    }

    @Test
    fun `parses json wrapped in code fence`() {
        val raw =
            """
            ```json
            {"title": "Fenced title", "overview": "O", "takeaways": [], "items": [{"id": "a1", "summary": "s"}]}
            ```
            """
                .trimIndent()
        val parsed = AiDigestFormatter.parseResponse(raw)
        assertEquals("Fenced title", parsed?.title)
        assertEquals("s", parsed?.items?.first()?.summary)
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
    fun `builds bullet style html with overview takeaways categories and also new`() {
        val a1 = article("a1", "AI chips are getting cheaper")
        val a2 = article("a2", "A popular title with <b>markup</b>")
        val a3 = article("a3", "Could not fetch this one")
        val categories =
            listOf(
                AiDigestCategory(
                    name = "Tech",
                    entries =
                        listOf(
                            DigestArticleEntry(
                                article = a1,
                                title = "AI chips are getting cheaper",
                                sourceName = "MIT Technology Review",
                                groupId = "tech",
                                summary = "A concrete detail from the article.",
                            ),
                            DigestArticleEntry(
                                article = a2,
                                title = "A popular title with <b>markup</b>",
                                sourceName = "The Verge",
                                groupId = "news",
                                summary = "Another concrete detail",
                            ),
                        ),
                )
            )
        val html =
            AiDigestFormatter.buildHtml(
                overview = "The day's main themes.",
                takeaways =
                    listOf(
                        AiDigestTakeaway(
                            articleId = "a1",
                            text = "Chips are getting cheaper and that matters",
                            sourceName = "MIT Technology Review",
                        )
                    ),
                categories = categories,
                unsupported =
                    listOf(
                        DigestArticleEntry(
                            article = a3,
                            title = "Could not fetch this one",
                            sourceName = "BBC News",
                            groupId = "news",
                            summary = "",
                        )
                    ),
            )
        assertFalse(html.contains("Summarized with"))
        assertFalse(html.contains("Google Gemini"))
        assertTrue(html.contains("The day"))
        assertTrue(html.contains("main themes."))
        assertTrue(html.contains("<h2>Key takeaways</h2>"))
        assertTrue(html.contains("Chips are getting cheaper and that matters ("))
        assertTrue(html.contains(AiDigest.articleLink("a1")))
        assertTrue(html.contains("MIT Technology Review</a>)."))
        assertTrue(html.contains("<h2>Tech</h2>"))
        assertTrue(html.contains("<strong>AI chips are getting cheaper:</strong>"))
        assertTrue(html.contains("A concrete detail from the article ("))
        assertTrue(html.contains(AiDigest.articleLink("a2")))
        assertTrue(html.contains("&lt;b&gt;markup&lt;/b&gt;"))
        assertFalse(html.contains("<b>markup</b>"))
        assertTrue(html.contains("<h2>Also new</h2>"))
        assertTrue(html.contains("Could not fetch this one ("))
        assertTrue(html.contains("BBC News</a>)."))
    }

    @Test
    fun `short description omits group count`() {
        assertEquals("18 stories · Google Gemini", AiDigestFormatter.shortDescription(18, "Google Gemini"))
    }
}
