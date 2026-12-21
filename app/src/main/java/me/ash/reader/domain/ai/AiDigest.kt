package me.ash.reader.domain.ai

import java.net.URLDecoder
import java.net.URLEncoder
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.ui.ext.spacerDollar

object AiDigest {
    const val GROUP_NAME = "AI Digest"
    const val FEED_NAME = "Daily Digest"
    const val FEED_URL = "readyou://ai-digest"
    const val ICON_SENTINEL = "readyou://ai-digest-icon"
    const val ARTICLE_LINK_PREFIX = "https://readyou.local/article/"

    fun groupId(accountId: Int): String =
        accountId.spacerDollar("read_you_app_ai_digest_group")

    fun feedId(accountId: Int): String =
        accountId.spacerDollar("read_you_app_ai_digest_feed")

    fun isAiDigestGroup(group: Group): Boolean = group.id == groupId(group.accountId)

    fun isAiDigestFeed(feed: Feed): Boolean = feed.id == feedId(feed.accountId)

    fun articleLink(articleId: String): String =
        ARTICLE_LINK_PREFIX + URLEncoder.encode(articleId, Charsets.UTF_8.name())

    fun articleIdFromLink(url: String): String? {
        if (!url.startsWith(ARTICLE_LINK_PREFIX)) return null
        val encoded = url.removePrefix(ARTICLE_LINK_PREFIX).substringBefore('#').substringBefore('?')
        if (encoded.isBlank()) return null
        return runCatching { URLDecoder.decode(encoded, Charsets.UTF_8.name()) }.getOrNull()
    }
}
