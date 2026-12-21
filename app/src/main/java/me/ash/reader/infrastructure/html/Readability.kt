package me.ash.reader.infrastructure.html

import android.util.Log
import net.dankito.readability4j.extended.Readability4JExtended
import net.dankito.readability4j.extended.processor.PostprocessorExtended
import net.dankito.readability4j.extended.util.RegExUtilExtended
import net.dankito.readability4j.model.ReadabilityOptions
import net.dankito.readability4j.processor.MetadataParser
import net.dankito.readability4j.processor.Preprocessor
import org.jsoup.nodes.Element

object Readability {
    private const val UNWANTED_TAGS =
        "iframe, script, style, noscript, ins, form, button, svg, canvas, object, embed"
    private const val AD_STRUCTURE_SELECTORS =
        "[data-ad], [data-ad-slot], [data-ad-unit], [data-google-query-id], [id^=google_ads], [id*=div-gpt-ad], [class*=adsbygoogle]"
    private val AD_CLASS_OR_ID =
        Regex(
            "(?i)(^|[\\s_-])(ad|ads|advert|advertisement|advertising|sponsor|sponsored|promo|promoted|promotion|banner|dfp|taboola|outbrain|newsletter|paywall|share-buttons|social-share)([\\s_-]|$)"
        )
    private val AD_STRONG_MARKERS =
        Regex(
            "(?i)(adsbygoogle|google-ad|doubleclick|googletag|ad-slot|ad-container|ad-wrapper|ad-unit|ad-wrap|ad-box|sponsored-content|sponsored-post|sponsored-links|crp_ad)"
        )
    private val AD_LABEL =
        Regex("(?i)^(sponsored|advertisement|advertising|promoted|paid content|partner content)$")
    private val AD_DOMAINS =
        Regex(
            "(?i)(doubleclick\\.net|googlesyndication\\.com|adservice\\.google\\.|taboola\\.com|outbrain\\.com|adnxs\\.com|amazon-adsystem\\.com)"
        )

    fun parseToText(htmlContent: String?, uri: String?): String {
        htmlContent ?: return ""
        return try {
            sanitize(Readability4JExtended(uri, htmlContent).parse().articleContent)
                ?.text()
                ?.trim() ?: ""
        } catch (e: Exception) {
            Log.e("RLog", "Readability.parseToText '$uri' is error: ", e)
            ""
        }
    }

    fun parseToElement(htmlContent: String?, uri: String?): Element? {
        htmlContent ?: return null
        return sanitize(Readability4JExtended(uri, htmlContent).parse().articleContent)
    }

    private fun sanitize(articleContent: Element?): Element? {
        articleContent ?: return null
        articleContent.select(UNWANTED_TAGS).remove()
        articleContent.select(AD_STRUCTURE_SELECTORS).remove()

        for (element in articleContent.allElements.toList()) {
            if (element === articleContent) continue
            val attributes = element.className() + " " + element.id()
            if (attributes.isNotBlank() &&
                (AD_CLASS_OR_ID.containsMatchIn(attributes) ||
                    AD_STRONG_MARKERS.containsMatchIn(attributes))
            ) {
                element.remove()
                continue
            }
            if (element.children().isEmpty() && AD_LABEL.matches(element.text().trim())) {
                removeAdLabelContainer(articleContent, element)
            }
        }

        for (element in articleContent.select("img, a, source").toList()) {
            val url =
                element.attr("src") + " " + element.attr("srcset") + " " + element.attr("href")
            if (AD_DOMAINS.containsMatchIn(url)) {
                element.remove()
            }
        }
        return articleContent
    }

    private fun removeAdLabelContainer(root: Element, label: Element) {
        var parent = label.parent()
        var target: Element? = null
        repeat(3) {
            if (parent == null || parent === root) return@repeat
            if (parent.text().length > 900) return@repeat
            if (parent.selectFirst("img, svg, picture, ul, ol, video") != null) {
                target = parent
                return@repeat
            }
            parent = parent.parent()
        }
        val toRemove = target ?: label
        toRemove.remove()
    }

    private fun Readability4JExtended(uri: String?, html: String): Readability4JExtended {
        val options = ReadabilityOptions()
        val regExUtil = RegExUtilExtended()
        return Readability4JExtended(
            uri = uri ?: "",
            html = html,
            options = options,
            regExUtil = regExUtil,
            preprocessor = Preprocessor(regExUtil),
            metadataParser = MetadataParser(regExUtil),
            articleGrabber = RYArticleGrabberExtended(options, regExUtil),
            postprocessor = PostprocessorExtended(),
        )
    }
}
