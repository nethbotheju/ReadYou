package me.ash.reader.domain.service

import java.io.IOException
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.ash.reader.domain.ai.AiDigest
import me.ash.reader.domain.ai.AiDigestCategory
import me.ash.reader.domain.ai.AiDigestFormatter
import me.ash.reader.domain.ai.DigestArticleEntry
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.infrastructure.android.NotificationHelper
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.rss.ReaderCacheHelper
import me.ash.reader.ui.ext.getDefaultGroupId
import me.ash.reader.ui.ext.spacerDollar
import org.jsoup.Jsoup

sealed interface AiDigestGeneration {
    data class Created(val article: Article, val storyCount: Int) : AiDigestGeneration

    data class NoArticles(val reason: String) : AiDigestGeneration
}

class AiDigestGenerator
@Inject
constructor(
    private val articleDao: ArticleDao,
    private val groupDao: GroupDao,
    private val accountService: AccountService,
    private val aiSettingsRepository: AiSettingsRepository,
    private val aiClient: AiClient,
    private val readerCacheHelper: ReaderCacheHelper,
    private val aiDigestStore: AiDigestStore,
    private val notificationHelper: NotificationHelper,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun generate(accountId: Int = accountService.getCurrentAccountId()): Result<AiDigestGeneration> {
        return try {
            Result.success(withContext(ioDispatcher) { generateInternal(accountId) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun generateInternal(accountId: Int): AiDigestGeneration {
        val settings = aiSettingsRepository.settings.value
        if (!settings.isConfigured()) {
            throw IOException("Add an API key and model in Settings → AI")
        }

        val digestFeed = aiDigestStore.ensureDigestFeed(accountId)
        val now = Date()
        val latestDigest = articleDao.queryLatestByFeedId(accountId, digestFeed.id)
        val since = latestDigest?.date ?: Date(now.time - DEFAULT_WINDOW_MS)
        val candidates =
            articleDao.queryAiDigestCandidates(
                accountId = accountId,
                excludeFeedId = digestFeed.id,
                since = since,
                limit = MAX_ARTICLES,
            )
        if (candidates.isEmpty()) {
            return AiDigestGeneration.NoArticles("No new articles since the last digest")
        }

        val groups = groupDao.queryAll(accountId)
        val defaultGroupId = accountId.getDefaultGroupId()
        val groupNames =
            groups.associate { group ->
                group.id to if (group.id == defaultGroupId) "General" else group.name
            }
        val groupOrder = groups.mapIndexed { index, group -> group.id to index }.toMap()

        val payload = buildPayload(candidates, groupNames)
        val systemPrompt = buildSystemPrompt(settings.customPrompt)
        val responseText =
            aiClient.complete(systemPrompt, "Articles:\n$payload").getOrThrow()
        val parsed = AiDigestFormatter.parseResponse(responseText)
        if (parsed == null) {
            throw IOException("AI response was not valid JSON")
        }
        val itemsById = parsed.items.filter { it.id.isNotBlank() }.associateBy { it.id }

        val entries =
            candidates.map { articleWithFeed ->
                val item = itemsById[articleWithFeed.article.id]
                val summary =
                    item?.summary?.trim().orEmpty().ifBlank {
                        articleWithFeed.article.shortDescription.trim()
                    }
                val points =
                    item?.points
                        ?.map { it.trim() }
                        ?.filter { it.isNotBlank() }
                        ?.take(MAX_POINTS)
                        .orEmpty()
                DigestArticleEntry(
                    article = articleWithFeed.article,
                    feedName = articleWithFeed.feed.name,
                    groupId = articleWithFeed.feed.groupId,
                    summary = summary,
                    points = points,
                )
            }

        val categories =
            entries
                .groupBy { it.groupId }
                .map { (groupId, categoryEntries) ->
                    AiDigestCategory(
                        name = groupNames[groupId]?.takeIf { it.isNotBlank() } ?: "General",
                        entries = categoryEntries,
                    )
                }
                .sortedBy { category ->
                    groupOrder[category.entries.first().groupId] ?: Int.MAX_VALUE
                }

        val provider = settings.provider
        val model = settings.model(provider)
        val title =
            parsed.title?.trim()?.takeIf { it.isNotBlank() }?.take(MAX_TITLE_CHARS)
                ?: AiDigestFormatter.fallbackTitle(now)
        val html =
            AiDigestFormatter.buildHtml(
                categories = categories,
                providerName = provider.displayName,
                model = model,
                storyCount = entries.size,
            )
        val digestArticle =
            Article(
                id = accountId.spacerDollar(UUID.randomUUID().toString()),
                date = now,
                title = title,
                author = null,
                rawDescription = html,
                shortDescription =
                    AiDigestFormatter.shortDescription(
                        storyCount = entries.size,
                        categoryCount = categories.size,
                        providerName = provider.displayName,
                    ),
                img = null,
                link = "",
                feedId = digestFeed.id,
                accountId = accountId,
                isUnread = true,
                isStarred = false,
                isReadLater = false,
                updateAt = now,
            )
        articleDao.insert(digestArticle)
        notificationHelper.notifyDigest(digestArticle, entries.size)
        return AiDigestGeneration.Created(digestArticle, entries.size)
    }

    private suspend fun buildPayload(
        candidates: List<ArticleWithFeed>,
        groupNames: Map<String, String>,
    ): String {
        val array =
            buildJsonArray {
                candidates.forEach { articleWithFeed ->
                    val article = articleWithFeed.article
                    val feed = articleWithFeed.feed
                    add(
                        buildJsonObject {
                            put("id", article.id)
                            put("title", article.title)
                            put("feed", feed.name)
                            put(
                                "category",
                                groupNames[feed.groupId]?.takeIf { it.isNotBlank() } ?: "General",
                            )
                            put("content", articleText(article))
                        }
                    )
                }
            }
        return array.toString()
    }

    private suspend fun articleText(article: Article): String {
        val cached = readerCacheHelper.readFullContent(article.id).getOrNull()
        val text =
            Jsoup.parse(cached ?: article.rawDescription)
                .text()
                .replace(Regex("\\s+"), " ")
                .trim()
        return text.ifBlank { article.shortDescription }.take(MAX_ARTICLE_CHARS)
    }

    private fun buildSystemPrompt(customPrompt: String): String {
        val custom = customPrompt.trim()
        if (custom.isEmpty()) return SYSTEM_PROMPT
        return SYSTEM_PROMPT + "\n\nAdditional instructions from the user:\n" + custom
    }

    private companion object {
        const val MAX_ARTICLES = 25
        const val MAX_ARTICLE_CHARS = 1200
        const val MAX_POINTS = 5
        const val MAX_TITLE_CHARS = 100
        const val DEFAULT_WINDOW_MS = 24 * 60 * 60 * 1000L

        const val SYSTEM_PROMPT =
            """You are the summarization engine for a personal RSS reader's daily digest.
Read the JSON array of news articles and respond with ONLY a JSON object (no markdown, no code fences) with this exact shape:
{"title":"...","items":[{"id":"...","summary":"...","points":["...","...","..."]}]}
Rules:
- "title" is a concise editorial headline for the whole digest, max 70 characters, specific to today's stories, no trailing period.
- Include exactly one item per input article, reusing the input "id" string unchanged.
- "summary": neutral 1-2 sentence summary of the article, max 45 words.
- "points": 3 short bullet points (each max 16 words) with the key facts from the article.
- Do not invent facts; only use the provided article content.
- Use the language of the article content."""
    }
}
