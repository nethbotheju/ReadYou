package me.ash.reader.infrastructure.rss

import android.content.Context
import android.util.Log
import com.rometools.modules.mediarss.MediaEntryModule
import com.rometools.modules.mediarss.MediaModule
import com.rometools.modules.mediarss.types.UrlReference
import com.rometools.rome.feed.synd.SyndEntry
import com.rometools.rome.feed.synd.SyndFeed
import com.rometools.rome.feed.synd.SyndImageImpl
import com.rometools.rome.io.SyndFeedInput
import com.rometools.rome.io.XmlReader
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.*
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.html.Readability
import me.ash.reader.infrastructure.net.awaitBody
import me.ash.reader.ui.ext.decodeHTML
import me.ash.reader.ui.ext.isFuture
import me.ash.reader.ui.ext.spacerDollar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.executeAsync
import okhttp3.internal.commonIsSuccessful
import okio.IOException
import org.jsoup.Jsoup
import timber.log.Timber

val enclosureRegex = """<enclosure\s+url="([^"]+)"\s+type=".*"\s*/>""".toRegex()
val imgRegex = """img.*?src=(["'])((?!data).*?)\1""".toRegex(RegexOption.DOT_MATCHES_ALL)

internal const val MIN_FULL_CONTENT_TEXT_LENGTH = 500

internal fun fullContentTextLength(html: String): Int = Jsoup.parse(html).text().length

/** Some operations on RSS. */
class RssHelper
@Inject
constructor(
    @ApplicationContext private val context: Context,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    private val okHttpClient: OkHttpClient,
    private val siteRuleRepository: SiteRuleRepository,
    private val renderedPageFetcher: RenderedPageFetcher,
    private val googleNewsLinkResolver: GoogleNewsLinkResolver,
) {

    private val feedClient by lazy {
        okHttpClient.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    }

    data class SearchFeedResult(
        val feed: SyndFeed,
        val feedLink: String,
    )

    @Throws(Exception::class)
    suspend fun searchFeed(feedLink: String): SearchFeedResult {
        return withContext(ioDispatcher) {
            val directResponse = response(okHttpClient, feedLink)
            if (!directResponse.commonIsSuccessful) throw IOException(directResponse.message)
            val directBody = directResponse.body.bytes()
            val directHttpContentType = toHttpContentType(directResponse.header("Content-Type"))

            val parsedDirectFeed = runCatching { parseFeed(directBody, directHttpContentType) }.getOrNull()

            val resolvedFeedLink =
                if (parsedDirectFeed != null) feedLink
                else discoverFeedLink(feedLink, directBody)
                    ?: throw IOException("Unable to detect RSS feed URL")


            val feed = parsedDirectFeed ?: run {
                val discoveredResponse = response(okHttpClient, resolvedFeedLink)
                if (!discoveredResponse.commonIsSuccessful) {
                    throw IOException(discoveredResponse.message)
                }
                parseFeed(
                    discoveredResponse.body.bytes(),
                    toHttpContentType(discoveredResponse.header("Content-Type")),
                )
            }

            feed.also {
                it.icon = SyndImageImpl()
                it.icon.link = queryRssIconLink(resolvedFeedLink)
                it.icon.url = it.icon.link
            }

            SearchFeedResult(feed = feed, feedLink = resolvedFeedLink)
        }
    }

    private fun toHttpContentType(contentType: String?): String =
        contentType?.let {
            if (it.contains("charset=", ignoreCase = true)) it else "$it; charset=UTF-8"
        } ?: "text/xml; charset=UTF-8"

    private fun parseFeed(body: ByteArray, httpContentType: String): SyndFeed =
        ByteArrayInputStream(body).use { inputStream ->
            SyndFeedInput().build(XmlReader(inputStream, httpContentType))
        }

    private fun discoverFeedLink(pageUrl: String, body: ByteArray): String? {
        val document = Jsoup.parse(String(body, Charsets.UTF_8), pageUrl)
        val links = document.select("head link[rel~=(?i)alternate][href]")
        val preferred =
            links.firstOrNull {
                val type = it.attr("type").lowercase(Locale.ROOT)
                type == "application/rss+xml" ||
                    type == "application/atom+xml" ||
                    type == "application/rdf+xml"
            }
        val fallback = links.firstOrNull()
        return (preferred ?: fallback)?.absUrl("href")?.takeIf { it.isNotBlank() }
    }

    @Throws(Exception::class)
    suspend fun parseFullContent(
        link: String,
        title: String,
        allowRenderedFallback: Boolean = true,
    ): String {
        return withContext(ioDispatcher) {
            val resolvedLink = googleNewsLinkResolver.resolve(link) ?: link
            val rule = siteRuleRepository.ruleFor(resolvedLink)
            val httpResult = runCatching { fetchFullContentViaHttp(resolvedLink, title, rule) }
            httpResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val httpContent = httpResult.getOrNull()
            if (httpContent != null &&
                fullContentTextLength(httpContent) >= MIN_FULL_CONTENT_TEXT_LENGTH) {
                return@withContext httpContent
            }
            if (!allowRenderedFallback) {
                return@withContext httpContent
                    ?: throw httpResult.exceptionOrNull()
                        ?: IOException("Unable to extract article content")
            }

            Timber.tag("FullContent")
                .d(
                    "HTTP extraction for %s yielded %d chars, trying WebView fallback",
                    resolvedLink,
                    httpContent?.let(::fullContentTextLength) ?: 0,
                )
            val renderedResult = runCatching { renderedPageFetcher.fetchHtml(resolvedLink, rule) }
            renderedResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val renderedContent =
                renderedResult.getOrNull()?.let { extractArticleContent(it, resolvedLink, title) }
            Timber.tag("FullContent")
                .d(
                    "WebView fallback for %s yielded %d chars",
                    resolvedLink,
                    renderedContent?.let(::fullContentTextLength) ?: 0,
                )

            listOfNotNull(httpContent, renderedContent).maxByOrNull(::fullContentTextLength)
                ?: throw httpResult.exceptionOrNull()
                    ?: IOException("Unable to extract article content")
        }
    }

    private suspend fun fetchFullContentViaHttp(
        link: String,
        title: String,
        rule: SiteFetchRule?,
    ): String {
        val request = Request.Builder().url(link)
        rule?.let { SiteFetchRuleApplier.apply(it, request) }
        val response = okHttpClient.newCall(request.build()).executeAsync()
        if (!response.commonIsSuccessful) {
            response.close()
            throw IOException("HTTP ${response.code} ${response.message}".trim())
        }
        val responseBody = response.body
        val charset = responseBody.contentType()?.charset()
        val content =
            responseBody.source().use {
                if (charset != null) {
                    return@use it.readString(charset)
                }

                val peekContent = it.peek().readString(Charsets.UTF_8)

                val charsetFromMeta =
                    runCatching {
                            val element =
                                Jsoup.parse(peekContent, link)
                                    .selectFirst("meta[http-equiv=content-type]")
                            return@runCatching if (element == null) Charsets.UTF_8
                            else {
                                element
                                    .attr("content")
                                    .substringAfter("charset=")
                                    .removeSurrounding("\"")
                                    .lowercase()
                                    .let { Charset.forName(it) }
                            }
                        }
                        .getOrDefault(Charsets.UTF_8)

                if (charsetFromMeta == Charsets.UTF_8) {
                    peekContent
                } else {
                    it.readString(charsetFromMeta)
                }
            }

        return extractArticleContent(content, link, title)
            ?: throw IOException("Unable to extract article content")
    }

    private fun extractArticleContent(content: String, link: String, title: String): String? {
        val articleContent = Readability.parseToElement(content, link) ?: return null
        val h1Element = articleContent.selectFirst("h1")
        if (h1Element != null && h1Element.hasText() && h1Element.text() == title) {
            h1Element.remove()
        }
        return articleContent.toString()
    }

    suspend fun queryRssXml(
        feed: Feed,
        latestLink: String?,
        preDate: Date = Date(),
        accountId: Int = feed.accountId,
    ): List<Article> = withContext(ioDispatcher) {
        val startedAt = System.currentTimeMillis()
        val (body, contentType) =
            feedClient.newCall(Request.Builder().url(feed.url).build()).awaitBody { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}: ${feed.url}")
                response.body.bytes() to toHttpContentType(response.header("Content-Type"))
            }
        Timber.tag("FeedRefresh").d("Downloaded %s in %d ms", feed.name, System.currentTimeMillis() - startedAt)
        coroutineContext.ensureActive()
        val parseStartedAt = System.currentTimeMillis()
        val currentContext = coroutineContext
        ByteArrayInputStream(body).use { inputStream ->
            SyndFeedInput()
                .apply { isPreserveWireFeed = true }
                .build(XmlReader(inputStream, contentType))
                .entries
                .asSequence()
                .takeWhile { latestLink == null || latestLink != it.link }
                .map {
                    currentContext.ensureActive()
                    buildArticleFromSyndEntry(feed, accountId, it, preDate)
                }
                .toList()
        }.also {
            Timber.tag("FeedRefresh").d("Parsed %s (%d articles) in %d ms", feed.name, it.size, System.currentTimeMillis() - parseStartedAt)
        }
    }

    fun buildArticleFromSyndEntry(
        feed: Feed,
        accountId: Int,
        syndEntry: SyndEntry,
        preDate: Date = Date(),
    ): Article {
        val desc = syndEntry.description?.value
        val content =
            syndEntry.contents
                .takeIf { it.isNotEmpty() }
                ?.let { it.joinToString("\n") { it.value } }
        //        Log.i(
        //            "RLog",
        //            "request rss:\n" +
        //                    "name: ${feed.name}\n" +
        //                    "feedUrl: ${feed.url}\n" +
        //                    "url: ${syndEntry.link}\n" +
        //                    "title: ${syndEntry.title}\n" +
        //                    "desc: ${desc}\n" +
        //                    "content: ${content}\n"
        //        )
        return Article(
            id = accountId.spacerDollar(UUID.randomUUID().toString()),
            accountId = accountId,
            feedId = feed.id,
            date =
                (syndEntry.publishedDate ?: syndEntry.updatedDate)?.takeIf { !it.isFuture(preDate) }
                    ?: preDate,
            title = syndEntry.title.decodeHTML() ?: feed.name,
            author = syndEntry.author,
            rawDescription = content ?: desc ?: "",
            shortDescription = Readability.parseToText(desc ?: content, syndEntry.link).take(280),
            //            fullContent = content,
            img = findThumbnail(syndEntry) ?: findThumbnail(content ?: desc),
            link = syndEntry.link ?: "",
            updateAt = preDate,
        )
    }

    fun findThumbnail(syndEntry: SyndEntry): String? {
        if (syndEntry.enclosures?.firstOrNull()?.url != null) {
            return syndEntry.enclosures.first().url
        }

        val mediaModule = syndEntry.getModule(MediaModule.URI) as? MediaEntryModule
        if (mediaModule != null) {
            return findThumbnail(mediaModule)
        }

        return null
    }

    private fun findThumbnail(mediaModule: MediaEntryModule): String? {
        val candidates =
            buildList {
                    add(mediaModule.metadata)
                    addAll(mediaModule.mediaGroups.map { mediaGroup -> mediaGroup.metadata })
                    addAll(mediaModule.mediaContents.map { content -> content.metadata })
                }
                .flatMap { it.thumbnail.toList() }

        val thumbnail = candidates.firstOrNull()

        if (thumbnail != null) {
            return thumbnail.url.toString()
        } else {
            val imageMedia = mediaModule.mediaContents.firstOrNull { it.medium == "image" }
            if (imageMedia != null) {
                return (imageMedia.reference as? UrlReference)?.url.toString()
            }
        }
        return null
    }

    fun findThumbnail(text: String?): String? {
        text ?: return null
        val enclosure = enclosureRegex.find(text)?.groupValues?.get(1)
        if (enclosure?.isNotBlank() == true) {
            return enclosure
        }
        // From https://gitlab.com/spacecowboy/Feeder
        // Using negative lookahead to skip data: urls, being inline base64
        // And capturing original quote to use as ending quote
        // Base64 encoded images can be quite large - and crash database cursors
        return imgRegex.find(text)?.groupValues?.get(2)?.takeIf { !it.startsWith("data:") }
    }

    suspend fun queryRssIconLink(feedLink: String?): String? {
        if (feedLink.isNullOrEmpty()) return null
        return withContext(ioDispatcher) {
            val iconFinder = BestIconFinder(okHttpClient)
            val startedAt = System.currentTimeMillis()
            iconFinder.findBestIcon(feedLink).also {
                Timber.tag("FeedIcon").d("Icon lookup for %s took %d ms", feedLink, System.currentTimeMillis() - startedAt)
            }
        }
    }

    suspend fun saveRssIcon(feedDao: FeedDao, feed: Feed, iconLink: String) {
        feedDao.updateIcon(feed.id, feed.url, iconLink)
    }

    private suspend fun response(client: OkHttpClient, url: String): okhttp3.Response =
        client.newCall(Request.Builder().url(url).build()).executeAsync()
}
