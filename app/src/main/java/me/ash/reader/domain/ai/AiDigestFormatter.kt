package me.ash.reader.domain.ai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.ash.reader.domain.model.article.Article
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

@Serializable
data class AiDigestItemResponse(
    val id: String = "",
    val summary: String = "",
    val points: List<String> = emptyList(),
)

@Serializable
data class AiDigestResponse(
    val title: String? = null,
    val items: List<AiDigestItemResponse> = emptyList(),
)

data class DigestArticleEntry(
    val article: Article,
    val feedName: String,
    val groupId: String,
    val summary: String,
    val points: List<String>,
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
        categories: List<AiDigestCategory>,
        providerName: String,
        model: String,
        storyCount: Int,
    ): String {
        val body = Element("body")
        body.appendElement("p").appendElement("em")
            .text("Summarized with $providerName ($model) · $storyCount stories")
        categories.forEach { category ->
            body.appendElement("h2").text(category.name)
            category.entries.forEach { entry ->
                val title = body.appendElement("h3")
                title
                    .appendElement("a")
                    .attr("href", AiDigest.articleLink(entry.article.id))
                    .text(entry.article.title)
                if (entry.points.isNotEmpty()) {
                    val list = body.appendElement("ul")
                    entry.points.forEach { point -> list.appendElement("li").text(point) }
                }
                if (entry.summary.isNotBlank()) {
                    body.appendElement("p").text(entry.summary)
                }
            }
        }
        return body.html()
    }

    fun fallbackTitle(now: Date): String =
        "Daily Digest · " + SimpleDateFormat("MMM d", Locale.getDefault()).format(now)

    fun shortDescription(storyCount: Int, categoryCount: Int, providerName: String): String =
        "$storyCount stories · $categoryCount groups · $providerName"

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
