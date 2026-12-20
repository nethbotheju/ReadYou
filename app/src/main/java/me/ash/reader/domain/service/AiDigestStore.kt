package me.ash.reader.domain.service

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import me.ash.reader.domain.ai.AiDigest
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.infrastructure.di.IODispatcher

@Singleton
class AiDigestStore
@Inject
constructor(
    private val feedDao: FeedDao,
    private val groupDao: GroupDao,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun ensureDigestFeed(accountId: Int): Feed =
        withContext(ioDispatcher) {
            val groupId = AiDigest.groupId(accountId)
            val feedId = AiDigest.feedId(accountId)

            if (groupDao.queryById(groupId) == null) {
                groupDao.insert(
                    Group(
                        id = groupId,
                        name = AiDigest.GROUP_NAME,
                        accountId = accountId,
                    )
                )
            }

            val existing = feedDao.queryById(feedId)
            if (existing != null) {
                if (existing.groupId != groupId ||
                    existing.name != AiDigest.FEED_NAME ||
                    existing.icon != AiDigest.ICON_SENTINEL
                ) {
                    val fixed =
                        existing.copy(
                            name = AiDigest.FEED_NAME,
                            icon = AiDigest.ICON_SENTINEL,
                            groupId = groupId,
                        )
                    feedDao.update(fixed)
                    return@withContext fixed
                }
                return@withContext existing
            }

            val feed =
                Feed(
                    id = feedId,
                    name = AiDigest.FEED_NAME,
                    icon = AiDigest.ICON_SENTINEL,
                    url = AiDigest.FEED_URL,
                    groupId = groupId,
                    accountId = accountId,
                    isNotification = false,
                    isFullContent = false,
                    isBrowser = false,
                )
            feedDao.insert(feed)
            feed
        }
}
