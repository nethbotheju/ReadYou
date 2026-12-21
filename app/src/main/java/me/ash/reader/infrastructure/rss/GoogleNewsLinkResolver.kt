package me.ash.reader.infrastructure.rss

import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import me.ash.reader.infrastructure.di.IODispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.executeAsync
import okhttp3.internal.commonIsSuccessful
import timber.log.Timber

@Singleton
class GoogleNewsLinkResolver
@Inject
constructor(
    okHttpClient: OkHttpClient,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val client =
        okHttpClient
            .newBuilder()
            .callTimeout(25, TimeUnit.SECONDS)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun resolve(url: String): String? =
        withContext(ioDispatcher) {
            val parsed = url.toHttpUrlOrNull() ?: return@withContext null
            val articleId = articleIdFromUrl(parsed) ?: return@withContext null
            try {
                val params = fetchDecodingParams(articleId, parsed) ?: return@withContext null
                val decoded = batchExecute(articleId, params.first, params.second)
                if (decoded.isNullOrBlank() || !decoded.startsWith("http")) null else decoded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag("GoogleNewsLink").w(e, "Failed to resolve Google News link")
                null
            }
        }

    private suspend fun fetchDecodingParams(
        articleId: String,
        original: HttpUrl,
    ): Pair<String, String>? {
        var current = paramsPageUrl(articleId, original)
        for (attempt in 0 until 4) {
            val response = noRedirectClient.newCall(Request.Builder().url(current).build()).executeAsync()
            if (response.code in 300..399) {
                val location = response.header("Location")
                response.close()
                val next = location?.let { current.resolve(it) }
                if (next == null || next.host != "news.google.com") return null
                current = next
                continue
            }
            if (!response.commonIsSuccessful) {
                response.close()
                return null
            }
            val html = response.use { it.body.string() }
            val signature =
                SIGNATURE_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return null
            val timestamp =
                TIMESTAMP_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return null
            return signature to timestamp
        }
        return null
    }

    private suspend fun batchExecute(
        articleId: String,
        signature: String,
        timestamp: String,
    ): String? {
        val body = buildBatchRequestBody(articleId, timestamp, signature)
        val request =
            Request.Builder()
                .url(BATCHEXECUTE_URL)
                .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                .post(body.toRequestBody(FORM_MEDIA_TYPE))
                .build()
        val response = client.newCall(request).executeAsync()
        return response.use { resp ->
            if (!resp.commonIsSuccessful) return@use null
            parseBatchResponse(resp.body.string())
        }
    }

    private fun paramsPageUrl(articleId: String, original: HttpUrl): HttpUrl {
        val hl = original.queryParameter("hl") ?: "en-US"
        val gl = original.queryParameter("gl") ?: "US"
        val ceid = original.queryParameter("ceid") ?: "US:en"
        return ("https://news.google.com/rss/articles/$articleId" +
                "?hl=${encode(hl)}&gl=${encode(gl)}&ceid=${encode(ceid)}")
            .toHttpUrlOrNull()!!
    }

    internal fun buildBatchRequestBody(
        articleId: String,
        timestamp: String,
        signature: String,
    ): String {
        val context =
            buildJsonArray {
                add(
                    buildJsonArray {
                        add("X")
                        add("X")
                        add(
                            buildJsonArray {
                                add("X")
                                add("X")
                            }
                        )
                        add(JsonNull)
                        add(JsonNull)
                        add(1)
                        add(1)
                        add("US:en")
                        add(JsonNull)
                        add(1)
                        add(JsonNull)
                        add(JsonNull)
                        add(JsonNull)
                        add(JsonNull)
                        add(JsonNull)
                        add(0)
                        add(1)
                    }
                )
                add("X")
                add("X")
                add(1)
                add(
                    buildJsonArray {
                        add(1)
                        add(1)
                        add(1)
                    }
                )
                add(1)
                add(1)
                add(JsonNull)
                add(0)
                add(0)
                add(JsonNull)
                add(0)
            }
        val inner =
            buildJsonArray {
                add("garturlreq")
                add(context)
                add(articleId)
                val numericTimestamp = timestamp.toLongOrNull()
                if (numericTimestamp != null) add(numericTimestamp) else add(timestamp)
                add(signature)
            }
        val envelope =
            buildJsonArray {
                add("Fbv4je")
                add(inner.toString())
                add(JsonNull)
                add("0")
            }
        val payload = buildJsonArray { add(buildJsonArray { add(envelope) }) }
        return "f.req=" + URLEncoder.encode(payload.toString(), Charsets.UTF_8.name())
    }

    internal fun parseBatchResponse(text: String): String? {
        var body = text
        if ("\n\n" in body) body = body.substringAfter("\n\n")
        body = body.trimStart()
        if (body.startsWith(")]}'")) {
            body = body.substringAfter("\n", "").trimStart()
        }
        val rows = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return null
        for (row in rows) {
            val arr = row as? JsonArray ?: continue
            if (arr.size < 3) continue
            val header = (arr.getOrNull(0) as? JsonPrimitive)?.contentOrNull
            val second = (arr.getOrNull(1) as? JsonPrimitive)?.contentOrNull
            if (header != "wrb.fr" && second != "Fbv4je") continue
            val payloadText = (arr.getOrNull(2) as? JsonPrimitive)?.contentOrNull ?: continue
            val payload =
                runCatching { json.parseToJsonElement(payloadText).jsonArray }.getOrNull() ?: continue
            val kind = (payload.getOrNull(0) as? JsonPrimitive)?.contentOrNull
            if (kind == "garturlres") {
                return (payload.getOrNull(1) as? JsonPrimitive)?.contentOrNull
            }
        }
        return null
    }

    internal fun articleIdFromUrl(url: HttpUrl): String? {
        if (url.host != "news.google.com") return null
        val segments = url.pathSegments
        val markerIndex = segments.indexOfFirst { it == "articles" || it == "read" }
        if (markerIndex < 0 || markerIndex + 1 >= segments.size) return null
        return segments[markerIndex + 1].takeIf { it.isNotBlank() }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private companion object {
        const val BATCHEXECUTE_URL =
            "https://news.google.com/_/DotsSplashUi/data/batchexecute"
        val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded;charset=UTF-8".toMediaType()
        val SIGNATURE_REGEX = Regex("data-n-a-sg=\"([^\"]+)\"")
        val TIMESTAMP_REGEX = Regex("data-n-a-ts=\"([^\"]+)\"")
    }
}
