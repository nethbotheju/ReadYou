package me.ash.reader.infrastructure.html

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadabilitySanitizeTest {

    @Test
    fun `removes ads sponsored blocks iframes and ad network images`() {
        val paragraph =
            "The company said the new plant will begin production next year and add thousands of jobs across the region."
        val html =
            """
            <html><body><article>
              <h1>Swiss bank signs quantum-safe transactions</h1>
              <p>$paragraph</p>
              <div class="sponsored-block">
                <span>Sponsored</span>
                <img src="https://ads.example.com/banner.gif"/>
                <ul><li>1000% Deposit Bonus</li><li>Instant withdrawals</li></ul>
              </div>
              <div class="ad-container">Advertisement</div>
              <iframe src="https://ads.example.com/frame"></iframe>
              <p>$paragraph</p>
              <p>$paragraph</p>
              <p>Read more coverage of banking technology and digital assets from our reporters.</p>
            </article></body></html>
            """
                .trimIndent()
        val content = Readability.parseToElement(html, "https://example.com/article")
        assertNotNull(content)
        val text = content!!.text()
        assertTrue(text.contains("Swiss bank signs quantum-safe transactions"))
        assertFalse(text.contains("Sponsored"))
        assertFalse(text.contains("Deposit Bonus"))
        assertFalse(text.contains("Advertisement"))
        assertTrue(content.select("iframe").isEmpty())
        assertFalse(content.html().contains("banner.gif"))
    }
}
