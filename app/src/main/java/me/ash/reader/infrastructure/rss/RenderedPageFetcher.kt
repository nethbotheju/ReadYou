package me.ash.reader.infrastructure.rss

/** Loads a page in a real browser engine and returns the rendered HTML. */
interface RenderedPageFetcher {
    suspend fun fetchHtml(url: String, rule: SiteFetchRule?): String?
}
