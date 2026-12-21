package me.ash.reader.domain.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiDigestContentValidatorTest {

    private val goodText =
        """
        The quick brown fox jumps over the lazy dog while reporting on semiconductor supply chains.
        Analysts said the new fabrication plant will begin production next year and add thousands of jobs.
        The company also outlined plans to invest in packaging technology and long-term power contracts.
        Local officials welcomed the investment but said water usage and grid capacity still need closer scrutiny before construction begins.
        """
            .trimIndent()

    @Test
    fun `accepts substantial article content`() {
        assertTrue(AiDigestContentValidator.isUsable("<p>$goodText</p>"))
    }

    @Test
    fun `rejects short or teaser content`() {
        assertFalse(AiDigestContentValidator.isUsable("<p>Short teaser only.</p>"))
    }

    @Test
    fun `rejects paywall and challenge pages`() {
        val paywall = "<p>$goodText</p><p>Subscribe to The Times to read as many articles as you like.</p>"
        val challenge = "<p>$goodText</p><p>Please enable JS and disable any ad blocker</p>"
        val cloudflare = "<p>$goodText</p><p>Just a moment...</p>"
        assertFalse(AiDigestContentValidator.isUsable(paywall))
        assertFalse(AiDigestContentValidator.isUsable(challenge))
        assertFalse(AiDigestContentValidator.isUsable(cloudflare))
    }

    @Test
    fun `rejects content that just repeats the rss teaser`() {
        val html = "<p>$goodText</p>"
        val fullRss = goodText.replace("\n", " ")
        assertFalse(AiDigestContentValidator.isUsable(html, fullRss))
        assertTrue(AiDigestContentValidator.isUsable(html, goodText.lines().first()))
    }
}
