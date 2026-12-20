package me.ash.reader.infrastructure.rss

import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

@Serializable
data class SiteRulesSource(
    val name: String,
    val version: String,
    val license: String,
    val repository: String,
    val archiveRepository: String = "",
    val archiveCommit: String = "",
    val generatedAt: String = "",
)

@Serializable
data class SiteFetchRule(
    val userAgent: String? = null,
    val referer: String? = null,
    val xForwardedFor: String? = null,
    val xForwardedForMode: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val urlPattern: String? = null,
    val blockRegex: String? = null,
) {
    private val urlRegex: Regex? by lazy {
        urlPattern?.let { pattern -> runCatching { Regex(pattern) }.getOrNull() }
    }

    private val blockUrlRegex: Regex? by lazy {
        blockRegex?.let { pattern -> runCatching { Regex(pattern) }.getOrNull() }
    }

    fun appliesTo(url: String): Boolean {
        if (urlPattern == null) return true
        return urlRegex?.containsMatchIn(url) ?: false
    }

    fun blocksUrl(url: String): Boolean = blockUrlRegex?.containsMatchIn(url) == true
}

@Serializable
data class SiteRulesFile(
    val source: SiteRulesSource,
    val rules: Map<String, SiteFetchRule>,
)

class SiteRuleIndex(
    val source: SiteRulesSource,
    private val rules: Map<String, SiteFetchRule>,
) {
    fun ruleFor(url: String): SiteFetchRule? {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return null
        return matchDomain(host)?.takeIf { it.appliesTo(url) }
    }

    private fun matchDomain(host: String): SiteFetchRule? {
        var candidate = host
        while (candidate.contains('.')) {
            rules[candidate]?.let { return it }
            candidate = candidate.substringAfter('.')
        }
        return null
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): SiteRuleIndex {
            val file = json.decodeFromString<SiteRulesFile>(text)
            return SiteRuleIndex(file.source, file.rules)
        }
    }
}

object SiteFetchRuleApplier {

    fun apply(
        rule: SiteFetchRule,
        builder: Request.Builder,
        random: Random = Random.Default,
    ): Request.Builder {
        rule.userAgent?.let { builder.header("User-Agent", it) }
        rule.referer?.let { builder.header("Referer", it) }
        rule.xForwardedFor?.let { builder.header("X-Forwarded-For", it) }
        rule.xForwardedForMode?.let { mode ->
            builder.header("X-Forwarded-For", randomIp(mode, random))
        }
        rule.headers.forEach { (name, value) -> builder.header(name, value) }
        return builder
    }

    internal fun randomIp(mode: String?, random: Random = Random.Default): String {
        val firstOctetRange = when (mode) {
            "eu" -> 185..185
            "private_lan" -> 10..10
            else -> 0..223
        }
        return buildList(4) {
                add(firstOctetRange.random(random))
                repeat(3) { add((1..255).random(random)) }
            }
            .joinToString(".")
    }
}
