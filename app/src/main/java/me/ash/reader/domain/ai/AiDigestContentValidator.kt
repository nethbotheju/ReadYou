package me.ash.reader.domain.ai

import org.jsoup.Jsoup

object AiDigestContentValidator {
    const val MIN_CONTENT_CHARS = 350

    private val BLOCKED_PHRASES =
        Regex(
            "(?i)(please enable js and disable any ad blocker|captcha-delivery|verify you are human|enable javascript and cookies|just a moment|checking your browser|unusual traffic|are you a robot|attention required|you have been blocked|checking if the site connection is secure|access denied|403 forbidden|subscribe to continue|subscribe to read|subscribe to the times|read as many articles|create a free account|sign in to continue|enable cookies|request blocked)"
        )

    fun plainText(html: String): String =
        Jsoup.parse(html).text().replace(Regex("\\s+"), " ").trim()

    fun isUsable(html: String, rssShortDescription: String = ""): Boolean {
        val text = plainText(html)
        if (text.length < MIN_CONTENT_CHARS) return false
        if (BLOCKED_PHRASES.containsMatchIn(text)) return false
        val rssText =
            Jsoup.parse(rssShortDescription).text().replace(Regex("\\s+"), " ").trim()
        if (rssText.length >= 120 &&
            text.length <= rssText.length + 80 &&
            text.contains(rssText.take(80))
        ) {
            return false
        }
        return true
    }
}
