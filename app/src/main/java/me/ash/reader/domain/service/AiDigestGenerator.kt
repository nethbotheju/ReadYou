package me.ash.reader.domain.service

import java.io.IOException
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.ash.reader.domain.ai.AiDigest
import me.ash.reader.domain.ai.AiDigestCategory
import me.ash.reader.domain.ai.AiDigestContentValidator
import me.ash.reader.domain.ai.AiDigestFormatter
import me.ash.reader.domain.ai.AiDigestSourceName
import me.ash.reader.domain.ai.AiDigestTakeaway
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
import timber.log.Timber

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

    private data class PreparedArticle(
        val articleWithFeed: ArticleWithFeed,
        val content: String,
    )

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

        val prepared = fetchValidatedContent(candidates)
        if (prepared.isEmpty()) {
            return AiDigestGeneration.NoArticles("Couldn't fetch readable content for the new articles")
        }
        val validIds = prepared.map { it.articleWithFeed.article.id }.toSet()
        val unsupported = candidates.filterNot { it.article.id in validIds }
        if (unsupported.isNotEmpty()) {
            Timber.tag("AiDigest")
                .d("Skipping %d articles without usable full content", unsupported.size)
        }

        val groups = groupDao.queryAll(accountId)
        val defaultGroupId = accountId.getDefaultGroupId()
        val groupNames =
            groups.associate { group ->
                group.id to if (group.id == defaultGroupId) "General" else group.name
            }
        val groupOrder = groups.mapIndexed { index, group -> group.id to index }.toMap()

        val payload = buildPayload(prepared, groupNames)
        val systemPrompt = buildSystemPrompt(settings.customPrompt)
        val responseText =
            aiClient.complete(systemPrompt, "Articles to summarize:\n$payload").getOrThrow()
        val parsed = AiDigestFormatter.parseResponse(responseText)
        if (parsed == null) {
            throw IOException("AI response was not valid JSON")
        }
        val itemsById = parsed.items.filter { it.id.isNotBlank() }.associateBy { it.id }

        val entries =
            prepared.map { preparedArticle ->
                val articleWithFeed = preparedArticle.articleWithFeed
                val source =
                    AiDigestSourceName.resolve(
                        articleWithFeed.article.title,
                        articleWithFeed.feed.name,
                        articleWithFeed.article.link,
                    )
                val item = itemsById[articleWithFeed.article.id]
                val summary =
                    item?.summary?.trim().orEmpty().ifBlank {
                        articleWithFeed.article.shortDescription.trim().take(200)
                    }
                DigestArticleEntry(
                    article = articleWithFeed.article,
                    title = source.title,
                    sourceName = source.sourceName,
                    groupId = articleWithFeed.feed.groupId,
                    summary = summary,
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

        val sourceNameByArticleId =
            entries.associate { it.article.id to it.sourceName }
        val takeaways =
            parsed.takeaways
                .mapNotNull { takeaway ->
                    val id = takeaway.articleId.trim()
                    val text = takeaway.text.trim()
                    val sourceName = sourceNameByArticleId[id] ?: return@mapNotNull null
                    if (text.isBlank()) null else AiDigestTakeaway(id, text, sourceName)
                }
                .distinctBy { it.articleId }
                .take(MAX_TAKEAWAYS)

        val provider = settings.provider
        val model = settings.model(provider)
        val title =
            parsed.title?.trim()?.takeIf { it.isNotBlank() }?.take(MAX_TITLE_CHARS)
                ?: AiDigestFormatter.fallbackTitle(now)
        val overview = parsed.overview?.trim()?.takeIf { it.isNotBlank() }
        val unsupportedEntries =
            unsupported.map { articleWithFeed ->
                val source =
                    AiDigestSourceName.resolve(
                        articleWithFeed.article.title,
                        articleWithFeed.feed.name,
                        articleWithFeed.article.link,
                    )
                DigestArticleEntry(
                    article = articleWithFeed.article,
                    title = source.title,
                    sourceName = source.sourceName,
                    groupId = articleWithFeed.feed.groupId,
                    summary = "",
                )
            }
        val html =
            AiDigestFormatter.buildHtml(
                overview = overview,
                takeaways = takeaways,
                categories = categories,
                unsupported = unsupportedEntries,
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

    private suspend fun fetchValidatedContent(
        candidates: List<ArticleWithFeed>,
    ): List<PreparedArticle> =
        coroutineScope {
            val semaphore = Semaphore(FETCH_CONCURRENCY)
            candidates
                .map { articleWithFeed ->
                    async {
                        semaphore.withPermit {
                            val fetched =
                                withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                                    readerCacheHelper.readOrFetchFullContent(articleWithFeed.article)
                                }?.getOrNull()
                            val usable =
                                fetched != null &&
                                    AiDigestContentValidator.isUsable(
                                        fetched,
                                        articleWithFeed.article.shortDescription,
                                    )
                            if (usable) {
                                PreparedArticle(articleWithFeed, fetched!!)
                            } else {
                                if (fetched != null) {
                                    readerCacheHelper.deleteCacheFor(articleWithFeed.article.id)
                                }
                                null
                            }
                        }
                    }
                }
                .awaitAll()
                .filterNotNull()
        }

    private fun buildPayload(
        prepared: List<PreparedArticle>,
        groupNames: Map<String, String>,
    ): String {
        val array =
            buildJsonArray {
                prepared.forEach { preparedArticle ->
                    val article = preparedArticle.articleWithFeed.article
                    val feed = preparedArticle.articleWithFeed.feed
                    add(
                        buildJsonObject {
                            put("id", article.id)
                            put("title", article.title)
                            put("feed", feed.name)
                            put(
                                "category",
                                groupNames[feed.groupId]?.takeIf { it.isNotBlank() } ?: "General",
                            )
                            put(
                                "content",
                                AiDigestContentValidator.plainText(preparedArticle.content)
                                    .take(MAX_ARTICLE_CHARS),
                            )
                        }
                    )
                }
            }
        return array.toString()
    }

    private fun buildSystemPrompt(customPrompt: String): String {
        val custom = customPrompt.trim()
        if (custom.isEmpty()) return SYSTEM_PROMPT
        return SYSTEM_PROMPT + "\n\nAdditional instructions from the user:\n" + custom
    }

    private companion object {
        const val MAX_ARTICLES = 20
        const val MAX_ARTICLE_CHARS = 2000
        const val MAX_TAKEAWAYS = 5
        const val MAX_TITLE_CHARS = 100
        const val FETCH_CONCURRENCY = 3
        const val FETCH_TIMEOUT_MS = 35_000L
        const val DEFAULT_WINDOW_MS = 24 * 60 * 60 * 1000L

        const val SYSTEM_PROMPT =
            """You are the summarization engine for a personal RSS reader's daily digest.
You receive a JSON array of news articles that have already been fetched and validated.
Respond with ONLY a JSON object (no markdown, no code fences) in this exact shape:
{"title":"...","overview":"...","takeaways":[{"articleId":"...","text":"..."}],"items":[{"id":"...","summary":"..."}]}
Rules:
- "title": a concise editorial headline for the whole digest (max 70 characters, no trailing period), specific to today's stories.
- "overview": a descriptive opening paragraph of 2-3 sentences synthesizing the day's main themes across categories (max 55 words).
- "takeaways": 3-5 of the single most important stories across all categories. Each object has "articleId" copied unchanged from an input article id, and "text": one crisp sentence (max 25 words) explaining the news and why it matters. Do not repeat the article title verbatim and do not put the source/publication name inside "text" (it is added automatically).
- "items": exactly one object for every input article id, copying the id unchanged. "summary": a clear 1-3 sentence summary (about 25-55 words, shorter for brief news) with the concrete details from the article. Write it so it reads naturally right after "Title: ". Start with the key development, do NOT begin with the publication/feed name or "X reports", do NOT restate the title, and do not put the source name inside the summary (it is added automatically).
- Do not repeat the same fact in two takeaways, or in an item summary and a takeaway about the same article; takeaways should add significance or context.
- Never invent facts; only use the provided article content.
- Use the language of the article content."""
    }
}
