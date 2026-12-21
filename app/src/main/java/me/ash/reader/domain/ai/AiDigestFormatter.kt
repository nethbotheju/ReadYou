package me.ash.reader.domain.ai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.ash.reader.domain.model.article.Article
import org.jsoup.nodes.Element

@Serializable
data class AiDigestTakeawayResponse(
    val articleId: String = "",
    val text: String = "",
)

@Serializable
data class AiDigestItemResponse(
    val id: String = "",
    val summary: String = "",
)

@Serializable
data class AiDigestResponse(
    val title: String? = null,
    val overview: String? = null,
    val takeaways: List<AiDigestTakeawayResponse> = emptyList(),
    val items: List<AiDigestItemResponse> = emptyList(),
)

data class DigestArticleEntry(
    val article: Article,
    val title: String,
    val sourceName: String,
    val groupId: String,
    val summary: String,
)

data class AiDigestTakeaway(
    val articleId: String,
    val text: String,
    val sourceName: String,
)

data class AiDigestCategory(
    val name: String,
    val entries: List<DigestArticleEntry>,
)

object AiDigestFormatter {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    fun parseResponse(raw: String): AiDigestResponse? {
        val cleaned = raw.trim().removeCodeFence()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val candidate = cleaned.substring(start, end + 1)
        return runCatching { json.decodeFromString<AiDigestResponse>(candidate) }.getOrNull()
    }

    fun buildHtml(
        overview: String?,
        takeaways: List<AiDigestTakeaway>,
        categories: List<AiDigestCategory>,
        unsupported: List<DigestArticleEntry>,
    ): String {
        val body = Element("body")
        if (!overview.isNullOrBlank()) {
            body.appendElement("p").text(overview)
        }
        if (takeaways.isNotEmpty()) {
            body.appendElement("h2").text("Key takeaways")
            val list = body.appendElement("ul")
            takeaways.forEach { takeaway ->
                val item = list.appendElement("li")
                item.appendText(takeaway.text.trim().trimEnd('.') + " (")
                item.appendElement("a")
                    .attr("href", AiDigest.articleLink(takeaway.articleId))
                    .text(takeaway.sourceName)
                item.appendText(").")
            }
        }
        categories.forEach { category ->
            body.appendElement("h2").text(category.name)
            val list = body.appendElement("ul")
            category.entries.forEach { entry ->
                val item = list.appendElement("li")
                item.appendElement("strong").text(entry.title.trimEnd(':') + ":")
                val summary = entry.summary.trim().trimEnd('.')
                if (summary.isNotBlank()) {
                    item.appendText(" " + summary + " (")
                } else {
                    item.appendText(" (")
                }
                item.appendElement("a")
                    .attr("href", AiDigest.articleLink(entry.article.id))
                    .text(entry.sourceName)
                item.appendText(").")
            }
        }
        if (unsupported.isNotEmpty()) {
            body.appendElement("h2").text("Also new")
            val list = body.appendElement("ul")
            unsupported.forEach { entry ->
                val item = list.appendElement("li")
                item.appendText(entry.title + " (")
                item.appendElement("a")
                    .attr("href", AiDigest.articleLink(entry.article.id))
                    .text(entry.sourceName)
                item.appendText(").")
            }
        }
        return body.html()
    }

    fun fallbackTitle(now: Date): String =
        "Daily Digest · " + SimpleDateFormat("MMM d", Locale.getDefault()).format(now)

    fun shortDescription(storyCount: Int, providerName: String): String =
        "$storyCount stories · $providerName"

    private fun String.removeCodeFence(): String {
        val trimmed = trim()
        if (!trimmed.startsWith("```")) return trimmed
        return trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }
}
