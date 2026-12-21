package me.ash.reader.domain.ai

data class DigestSourceInfo(
    val title: String,
    val sourceName: String,
)

object AiDigestSourceName {
    fun resolve(articleTitle: String, feedName: String, link: String = ""): DigestSourceInfo {
        val title = articleTitle.trim()
        val feed = feedName.trim()
        val isGoogleNews = link.contains("news.google.com", ignoreCase = true) ||
            feed.contains("Google News", ignoreCase = true)
        if (isGoogleNews) {
            val separator = title.lastIndexOf(" - ")
            if (separator > 10) {
                val suffix = title.substring(separator + 3).trim()
                if (suffix.isNotBlank() && suffix.length <= 50) {
                    return DigestSourceInfo(title.substring(0, separator).trim(), suffix)
                }
            }
            val prefix = feed.substringBefore(" — ").substringBefore(" - ").trim()
            return DigestSourceInfo(title, prefix.ifBlank { feed })
        }
        val sourceName =
            when {
                feed.startsWith("NYT", ignoreCase = true) -> "The New York Times"
                feed == "ReadYou Releases" -> "ReadYou"
                else -> feed
            }
        return DigestSourceInfo(title, sourceName)
    }
}
