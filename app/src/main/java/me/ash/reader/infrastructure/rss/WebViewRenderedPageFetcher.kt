package me.ash.reader.infrastructure.rss

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import timber.log.Timber

@Singleton
class WebViewRenderedPageFetcher
@Inject
constructor(
    @ApplicationContext private val context: Context,
) : RenderedPageFetcher {

    private val mutex = Mutex()
    private val prefs by lazy {
        context.getSharedPreferences("webview_fetcher", Context.MODE_PRIVATE)
    }

    override suspend fun fetchHtml(url: String, rule: SiteFetchRule?): String? =
        mutex.withLock {
            withContext(Dispatchers.Main.immediate) {
                resetLegacyCookiesIfNeeded()
                load(url, rule)
            }
        }

    private suspend fun resetLegacyCookiesIfNeeded() {
        if (prefs.getBoolean(KEY_COOKIE_RESET, false)) return
        suspendCancellableCoroutine { continuation ->
            CookieManager.getInstance().removeAllCookies {
                prefs.edit().putBoolean(KEY_COOKIE_RESET, true).apply()
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun load(url: String, rule: SiteFetchRule?): String? =
        suspendCancellableCoroutine { continuation ->
            val handler = Handler(Looper.getMainLooper())
            val webView = WebView(context)
            var settled = false
            var readyStreak = 0
            var pollRunnable: Runnable? = null

            fun cleanup(result: String?) {
                if (settled) return
                settled = true
                handler.removeCallbacksAndMessages(null)
                runCatching {
                    webView.stopLoading()
                    webView.webViewClient = WebViewClient()
                    webView.destroy()
                }
                if (continuation.isActive) {
                    continuation.resume(result)
                }
            }

            fun extractHtml() {
                webView.evaluateJavascript(HTML_EXTRACT_JS) { raw ->
                    cleanup(decodeJsString(raw))
                }
            }

            fun poll() {
                if (settled) return
                webView.evaluateJavascript(PAGE_STATE_JS) { raw ->
                    if (settled) return@evaluateJavascript
                    val state =
                        decodeJsString(raw)?.let { json -> runCatching { JSONObject(json) }.getOrNull() }
                    val textLength = state?.optInt("len", 0) ?: 0
                    val isChallenge = state?.optBoolean("challenge", true) ?: true
                    if (!isChallenge && textLength >= READY_TEXT_LENGTH) {
                        readyStreak++
                        if (readyStreak >= 2) {
                            extractHtml()
                            return@evaluateJavascript
                        }
                    } else {
                        readyStreak = 0
                    }
                    pollRunnable?.let { handler.postDelayed(it, POLL_INTERVAL_MS) }
                }
            }
            pollRunnable = Runnable { poll() }

            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadsImagesAutomatically = false
                blockNetworkImage = true
                cacheMode = WebSettings.LOAD_DEFAULT
                mediaPlaybackRequiresUserGesture = true
                val defaultUserAgent = userAgentString
                userAgentString = rule?.userAgent ?: defaultUserAgent.toBrowserUserAgent()
            }
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(webView, true)
            }

            webView.webViewClient =
                object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val requestUrl = request?.url?.toString()
                        if (request?.isForMainFrame == false &&
                            requestUrl != null &&
                            rule?.blocksUrl(requestUrl) == true
                        ) {
                            Timber.tag("WebViewFetch").d("Blocked %s", requestUrl)
                            return WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                403,
                                "Blocked",
                                emptyMap(),
                                ByteArrayInputStream(ByteArray(0)),
                            )
                        }
                        return null
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        readyStreak = 0
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (settled) return
                        pollRunnable?.let {
                            handler.removeCallbacks(it)
                            handler.postDelayed(it, FIRST_POLL_DELAY_MS)
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            Timber.tag("WebViewFetch")
                                .w("Main frame error for %s: %s", url, error?.description)
                            cleanup(null)
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?,
                    ) {
                        // Do not abort on HTTP errors: bot-protection challenges (e.g. DataDome)
                        // are served as 403 pages that resolve through JavaScript.
                        if (request?.isForMainFrame == true) {
                            Timber.tag("WebViewFetch")
                                .d(
                                    "Main frame HTTP %d for %s",
                                    errorResponse?.statusCode ?: -1,
                                    url,
                                )
                        }
                    }
                }

            val headers =
                buildMap {
                    rule?.referer?.let { put("Referer", it) }
                    rule?.headers?.forEach { (name, value) -> put(name, value) }
                    (rule?.xForwardedFor
                            ?: rule?.xForwardedForMode?.let {
                                SiteFetchRuleApplier.randomIp(it)
                            })
                        ?.let { put("X-Forwarded-For", it) }
                }

            handler.postDelayed({ cleanup(null) }, TIMEOUT_MS)
            webView.loadUrl(url, headers)

            continuation.invokeOnCancellation {
                if (!settled) {
                    settled = true
                    handler.post {
                        handler.removeCallbacksAndMessages(null)
                        runCatching {
                            webView.stopLoading()
                            webView.destroy()
                        }
                    }
                }
            }
        }

    private fun String.toBrowserUserAgent(): String =
        replace(Regex(";\\s*wv\\)"), ")")
            .replace(Regex("\\s+Version/[\\d.]+"), "")
            .trim()

    private fun decodeJsString(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
    }

    private companion object {
        const val KEY_COOKIE_RESET = "cookies_reset_v1"
        const val TIMEOUT_MS = 25_000L
        const val FIRST_POLL_DELAY_MS = 1_200L
        const val POLL_INTERVAL_MS = 700L
        const val READY_TEXT_LENGTH = 300

        const val PAGE_STATE_JS =
            """
            (function() {
                var body = document.body;
                var text = body ? (body.innerText || '') : '';
                text = text.replace(/\s+/g, ' ').trim();
                var html = document.documentElement ? document.documentElement.innerHTML : '';
                var challenge = text.length < 120
                    || /please enable js and disable any ad blocker|captcha-delivery|verify you are human|enable javascript and cookies|just a moment|checking your browser|unusual traffic|are you a robot|attention required|you have been blocked|checking if the site connection is secure|access denied|403 forbidden/i.test(text)
                    || /captcha-delivery\.com|geo\.captcha-delivery/i.test(html);
                return JSON.stringify({ len: text.length, challenge: challenge });
            })();
            """

        const val HTML_EXTRACT_JS =
            "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })()"
    }
}
