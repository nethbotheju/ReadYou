package me.ash.reader.domain.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import me.ash.reader.domain.ai.AiDigestCategory
import me.ash.reader.domain.ai.AiDigestFormatter
import me.ash.reader.domain.ai.AiDigestTakeaway
import org.junit.Test

class TtsHtmlSegmenterTest {

    @Test
    fun `heading gets terminal punctuation and is not merged with list item`() {
        val html =
            """
            <h2>Key takeaways</h2>
            <ul><li>Defense logistics just moves from quantum labs.</li></ul>
            """.trimIndent()
        val segments = TtsHtmlSegmenter.segment(html)
        assertEquals("Key takeaways.", segments.first().text)
        assertEquals(TtsSegmentKind.HEADING, segments.first().kind)
        assertEquals(TtsHtmlSegmenter.HEADING_PAUSE_MS, segments.first().pauseAfterMs)
        assertTrue(segments.any { it.text == "Defense logistics just moves from quantum labs." })
        assertFalse(segments.any { it.text.startsWith("Key takeaways Defense") })
    }

    @Test
    fun `digest source link becomes from publisher and drops parentheses`() {
        val html =
            """
            <ul>
              <li>Quantum labs defend logistics (<a href="https://readyou.local/article/abc">MIT Technology Review</a>).</li>
            </ul>
            """.trimIndent()
        val segments = TtsHtmlSegmenter.segment(html)
        val texts = segments.map { it.text }
        assertTrue(texts.any { it == "Quantum labs defend logistics." })
        assertTrue(texts.any { it == "From MIT Technology Review." })
        assertFalse(texts.any { it.contains("readyou.local") })
    }

    @Test
    fun `digest bold title and summary get separate clauses`() {
        val html =
            """
            <ul>
              <li><strong>Quantum computing:</strong> labs defend logistics (<a href="https://readyou.local/article/1">MIT Technology Review</a>).</li>
            </ul>
            """.trimIndent()
        val segments = TtsHtmlSegmenter.segment(html)
        val texts = segments.map { it.text }
        assertTrue(texts.contains("Quantum computing:"))
        assertTrue(texts.any { it.startsWith("labs defend logistics") })
        assertTrue(texts.contains("From MIT Technology Review."))
    }

    @Test
    fun `normal links keep their anchor text and do not add from`() {
        val html = """<p>AirPods 2 are discounted at <a href="https://amazon.com/deal">Amazon</a>.</p>"""
        val segments = TtsHtmlSegmenter.segment(html)
        assertEquals(listOf("AirPods 2 are discounted at Amazon."), segments.map { it.text })
    }

    @Test
    fun `raw URLs as anchor text are converted to host`() {
        val html = """<p>See <a href="https://www.example.com/a/b">https://www.example.com/a/b</a>.</p>"""
        val segments = TtsHtmlSegmenter.segment(html)
        assertTrue(segments.map { it.text }.joinToString(" ").contains("example.com"))
        assertFalse(segments.map { it.text }.joinToString(" ").contains("/a/b"))
    }

    @Test
    fun `sentences split with pauses and paragraphs end with longer pause`() {
        val html = "<p>First sentence. Second sentence! Third sentence?</p>"
        val segments = TtsHtmlSegmenter.segment(html)
        assertEquals(listOf("First sentence.", "Second sentence!", "Third sentence?"), segments.map { it.text })
        assertEquals(TtsHtmlSegmenter.SENTENCE_PAUSE_MS, segments[0].pauseAfterMs)
        assertEquals(TtsHtmlSegmenter.SENTENCE_PAUSE_MS, segments[1].pauseAfterMs)
        assertEquals(TtsHtmlSegmenter.PARAGRAPH_PAUSE_MS, segments[2].pauseAfterMs)
    }

    @Test
    fun `abbreviations do not cause sentence splits`() {
        val html = "<p>Dr. Smith works at NASA. The U.S. team agrees.</p>"
        val segments = TtsHtmlSegmenter.segment(html)
        assertEquals(listOf("Dr. Smith works at NASA.", "The U.S. team agrees."), segments.map { it.text })
    }


    @Test
    fun `digest formatter output produces clean speech segments`() {
        val html =
            AiDigestFormatter.buildHtml(
                overview = "One overview sentence. Another overview sentence.",
                takeaways =
                    listOf(
                        AiDigestTakeaway(
                            articleId = "a1",
                            text = "Defense logistics just moves from quantum labs",
                            sourceName = "MIT Technology Review",
                        )
                    ),
                categories =
                    listOf(
                        AiDigestCategory(
                            name = "Quantum computing",
                            entries =
                                listOf(
                                    me.ash.reader.domain.ai.DigestArticleEntry(
                                        article = me.ash.reader.domain.model.article.Article(
                                            id = "a2",
                                            date = java.util.Date(),
                                            title = "Lab demos to scheduled real-world runs",
                                            rawDescription = "",
                                            shortDescription = "",
                                            link = "https://example.com",
                                            feedId = "f",
                                            accountId = 1,
                                        ),
                                        title = "Lab demos to scheduled real-world runs",
                                        sourceName = "The Verge",
                                        groupId = "g",
                                        summary = "Quantum systems move from demos to scheduled runs",
                                    )
                                )
                        )
                    ),
                unsupported = emptyList(),
            )
        val segments = TtsHtmlSegmenter.segment(html)
        val texts = segments.map { it.text }
        assertTrue(texts.contains("Key takeaways."))
        assertTrue(texts.contains("Quantum computing."))
        assertTrue(texts.contains("Defense logistics just moves from quantum labs."))
        assertTrue(texts.contains("From MIT Technology Review."))
        assertTrue(texts.contains("Lab demos to scheduled real-world runs:"))
        assertTrue(texts.any { it.startsWith("Quantum systems move from demos") })
        assertTrue(texts.contains("From The Verge."))
        assertTrue(segments.first { it.text == "Key takeaways." }.pauseAfterMs == TtsHtmlSegmenter.HEADING_PAUSE_MS)
    }

    @Test
    fun `plain text still segments`() {
        val segments = TtsHtmlSegmenter.segment("Hello world. This is a test.")
        assertEquals(listOf("Hello world.", "This is a test."), segments.map { it.text })
    }
}
