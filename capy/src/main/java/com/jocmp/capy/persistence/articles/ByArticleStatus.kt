package com.jocmp.capy.persistence.articles

import app.cash.sqldelight.Query
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.toStatusPair
import java.time.OffsetDateTime

class ByArticleStatus(private val database: Database) {
    fun all(
        status: ArticleStatus,
        query: String? = null,
        limit: Long,
        offset: Long,
        sortOrder: SortOrder,
        since: OffsetDateTime? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
        /**
         * 0.5.52 (D8): the priority set is no longer spelled inside articlesByStatus.sq
         * (`priority IN ('main', 'important')`); the caller passes it, exactly as it passes it to
         * the badge, so a badge and the list it opens can never be counted under two rules.
         */
        priority: FeedPriority = FeedPriority.IMPORTANT,
    ): Query<Article> {
        val (read, starred) = status.toStatusPair
        val queries = database.articlesByStatusQueries
        val lastReadAt = mapLastRead(read, since)
        val lastUnstarredAt = mapLastUnstarred(starred, since)
        val priorities = priority.inclusivePriorities

        return if (isNewestFirst(sortOrder)) {
            queries.quotaListNewestFirst(
                quota = !ignoreQuota,
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = lastReadAt,
                lastUnstarredAt = lastUnstarredAt,
                publishedSince = null,
                query = query,
                wholeHistory = wholeHistory,
                priorities = priorities,
            )
        } else {
            queries.quotaListOldestFirst(
                quota = !ignoreQuota,
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = lastReadAt,
                lastUnstarredAt = lastUnstarredAt,
                publishedSince = null,
                query = query,
                wholeHistory = wholeHistory,
                priorities = priorities,
            )
        }
    }

    fun unreadArticleIDs(
        status: ArticleStatus,
        range: MarkRead,
        sortOrder: SortOrder,
        query: String?,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
        /**
         * 0.5.41: how far down the feed priorities this set reaches. The list of the Articles filter
         * draws main/important only, so that is the default; a caller that has to cover what a
         * folder list shows (every priority, see ArticlePagerFactory.folderSource) passes
         * [FeedPriority.FEED].
         */
        priority: FeedPriority = FeedPriority.IMPORTANT,
    ): Query<String> {
        val (_, starred) = status.toStatusPair
        val (afterArticleID, beforeArticleID) = range.toPair

        return database.articlesByStatusQueries.quotaFindArticleIDs(
            quota = !ignoreQuota,
            starred = starred,
            afterArticleID = afterArticleID,
            beforeArticleID = beforeArticleID,
            publishedSince = null,
            newestFirst = isNewestFirst(sortOrder),
            query = query,
            wholeHistory = wholeHistory,
            priorities = priority.inclusivePriorities,
        )
    }

    fun neighbors(
        status: ArticleStatus,
        sortOrder: SortOrder,
        since: OffsetDateTime?,
        articleID: String,
        publishedSince: Long? = null,
        query: String? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
        priority: FeedPriority = FeedPriority.IMPORTANT,
    ): Pair<String?, String?> {
        val (read, starred) = status.toStatusPair
        val newestFirst = isNewestFirst(sortOrder)
        val queries = database.articlesByStatusQueries
        val lastReadAt = mapLastRead(read, since)
        val lastUnstarredAt = mapLastUnstarred(starred, since)
        val priorities = priority.inclusivePriorities

        val previous = queries.quotaArticleBefore(
            quota = !ignoreQuota,
            newestFirst = newestFirst,
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        ).executeAsOneOrNull()

        val next = queries.quotaArticleAfter(
            quota = !ignoreQuota,
            newestFirst = newestFirst,
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        ).executeAsOneOrNull()

        return previous to next
    }

    fun maxArrivedAt(): Long? {
        return database.articlesQueries.lastUpdatedAt().executeAsOne().MAX
    }

    fun count(
        status: ArticleStatus,
        query: String? = null,
        since: OffsetDateTime? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
        priority: FeedPriority = FeedPriority.IMPORTANT,
    ): Query<Long> {
        val (read, starred) = status.toStatusPair

        return database.articlesByStatusQueries.quotaCountAll(
            quota = !ignoreQuota,
            read = read,
            starred = starred,
            query = query,
            lastReadAt = mapLastRead(read, since),
            lastUnstarredAt = mapLastUnstarred(starred, since),
            publishedSince = null,
            wholeHistory = wholeHistory,
            priorities = priority.inclusivePriorities,
        )
    }
}
