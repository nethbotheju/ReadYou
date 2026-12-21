package me.ash.reader.domain.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class AiDigestSourceNameTest {

    @Test
    fun `extracts publisher from google news title suffix`() {
        val info =
            AiDigestSourceName.resolve(
                "KSMBD Brings Some Very Nice Performance Improvements For Linux 7.5 - Phoronix",
                "Phoronix — Google News",
                "https://news.google.com/rss/articles/abc",
            )
        assertEquals("KSMBD Brings Some Very Nice Performance Improvements For Linux 7.5", info.title)
        assertEquals("Phoronix", info.sourceName)
    }

    @Test
    fun `extracts multi-word publisher from google news title`() {
        val info =
            AiDigestSourceName.resolve(
                "India Unveils First Indigenous Quantum Chip, Begins Exports to US & Europe - The Economic Times",
                "Quantum Computing — Global News",
                "https://news.google.com/rss/articles/def",
            )
        assertEquals("India Unveils First Indigenous Quantum Chip, Begins Exports to US & Europe", info.title)
        assertEquals("The Economic Times", info.sourceName)
    }

    @Test
    fun `falls back to feed prefix when google news title has no publisher suffix`() {
        val info = AiDigestSourceName.resolve("Some headline", "Phoronix — Google News", "https://news.google.com/rss/articles/abc")
        assertEquals("Some headline", info.title)
        assertEquals("Phoronix", info.sourceName)
    }

    @Test
    fun `cleans nyt feed name and keeps direct feed names`() {
        assertEquals(
            "The New York Times",
            AiDigestSourceName.resolve("Trump Administration Pressures E.U.", "NYT > World News").sourceName,
        )
        assertEquals(
            "The Verge",
            AiDigestSourceName.resolve("OpenAI says an experimental AI model trained a daughter", "The Verge").sourceName,
        )
    }
}
