package me.ash.reader.infrastructure.rss

import kotlin.random.Random
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteFetchRuleTest {

    private val sampleJson =
        """
        {
          "source": {
            "name": "Bypass Paywalls Clean",
            "version": "1.2.3",
            "license": "MIT",
            "repository": "https://example.com/repo"
          },
          "rules": {
            "example.com": {
              "userAgent": "Googlebot",
              "referer": "https://www.google.com/",
              "xForwardedFor": "66.249.66.1"
            },
            "widgets.example.org": {
              "userAgent": "WidgetBot",
              "headers": { "X-App": "true" }
            },
            "filtered.example.net": {
              "userAgent": "FilteredBot",
              "urlPattern": "\\/article\\/.+\\.html"
            },
            "geo.example": {
              "xForwardedForMode": "eu"
            }
          }
        }
        """
            .trimIndent()

    private val index = SiteRuleIndex.fromJson(sampleJson)

    @Test
    fun `parses source metadata and rules`() {
        assertEquals("1.2.3", index.source.version)
        assertEquals("MIT", index.source.license)
    }

    @Test
    fun `matches exact host and subdomains only`() {
        assertNotNull(index.ruleFor("https://example.com/story"))
        assertNotNull(index.ruleFor("https://www.example.com/story"))
        assertNotNull(index.ruleFor("https://news.example.com/story"))
        assertNull(index.ruleFor("https://notexample.com/story"))
        assertNull(index.ruleFor("https://example.com.evil.test/story"))
    }

    @Test
    fun `most specific domain rule wins`() {
        val rule = index.ruleFor("https://www.widgets.example.org/post")
        assertEquals("WidgetBot", rule?.userAgent)
    }

    @Test
    fun `url pattern filters rule application`() {
        assertEquals("FilteredBot", index.ruleFor("https://filtered.example.net/article/hello.html")?.userAgent)
        assertNull(index.ruleFor("https://filtered.example.net/other/hello.html"))
    }

    @Test
    fun `applies headers to request`() {
        val rule = index.ruleFor("https://www.example.com/story")!!
        val request = SiteFetchRuleApplier.apply(rule, Request.Builder().url("https://www.example.com/story")).build()
        assertEquals("Googlebot", request.header("User-Agent"))
        assertEquals("https://www.google.com/", request.header("Referer"))
        assertEquals("66.249.66.1", request.header("X-Forwarded-For"))
    }

    @Test
    fun `applies custom headers`() {
        val rule = index.ruleFor("https://www.widgets.example.org/post")!!
        val request = SiteFetchRuleApplier.apply(rule, Request.Builder().url("https://www.widgets.example.org/post")).build()
        assertEquals("WidgetBot", request.header("User-Agent"))
        assertEquals("true", request.header("X-App"))
    }

    @Test
    fun `generates random ip for eu mode`() {
        val ip = SiteFetchRuleApplier.randomIp("eu", Random(42))
        assertTrue(ip, ip.startsWith("185."))
        assertEquals(4, ip.split(".").size)
    }

    @Test
    fun `generates random ip for private lan mode`() {
        val ip = SiteFetchRuleApplier.randomIp("private_lan", Random(42))
        assertTrue(ip, ip.startsWith("10."))
    }

    @Test
    fun `generates random ip in default range`() {
        val random = Random(42)
        repeat(100) {
            val ip = SiteFetchRuleApplier.randomIp("random", random)
            val parts = ip.split(".")
            assertEquals(4, parts.size)
            assertTrue(parts[0].toInt() in 0..223)
            assertTrue(parts.drop(1).all { part -> part.toInt() in 1..255 })
        }
    }

    @Test
    fun `bundled asset loads and matches known sites`() {
        val asset = java.io.File("src/main/assets/site_rules.json").readText()
        val bundled = SiteRuleIndex.fromJson(asset)
        assertEquals("Mozilla/5.0 (compatible; Google-InspectionTool/1.0)", bundled.ruleFor("https://www.nytimes.com/2026/12/20/world/asia/x.html")?.userAgent)
        assertEquals("Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)", bundled.ruleFor("https://sfstandard.com/2026/12/19/senate-passes-valkyries-resolution-ted-cruz-adam-schiff/")?.userAgent)
        val nyt = bundled.ruleFor("https://www.nytimes.com/2026/12/20/world/asia/x.html")
        assertEquals("Mozilla/5.0 (compatible; Google-InspectionTool/1.0)", nyt?.userAgent)
        assertTrue(nyt?.blocksUrl("https://www.nytimes.com/meter.js") == true)
        assertTrue(nyt?.blocksUrl("https://www.nytimes.com/svc/onsite-messaging/query?x=1") == true)
        assertTrue(nyt?.blocksUrl("https://www.nytimes.com/2026/12/20/world/asia/x.html") == false)
        val mit = bundled.ruleFor("https://www.technologyreview.com/2026/12/18/x/")
        assertTrue(mit?.blocksUrl("https://cdn.tinypass.com/api/tinypass.min.js") == true)
    }

    @Test
    fun `blocks urls matching block regex`() {
        val rule = SiteFetchRule(blockRegex = "\\.example\\.com\\/meter\\.js")
        assertTrue(rule.blocksUrl("https://www.example.com/meter.js"))
        assertFalse(rule.blocksUrl("https://www.example.com/article"))
        assertFalse(SiteFetchRule().blocksUrl("https://www.example.com/meter.js"))
    }
}
