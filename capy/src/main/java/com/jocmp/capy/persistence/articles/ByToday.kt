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

class ByToday(private val database: Database) {
    fun all(
        status: ArticleStatus,
        query: String? = null,
        limit: Long,
        offset: Long,
        sortOrder: SortOrder,
        since: OffsetDateTime?,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<Article> {
        val (read, starred) = status.toStatusPair
        val queries = database.articlesByStatusQueries
        val lastReadAt = mapLastRead(read, since)
        val lastUnstarredAt = mapLastUnstarred(starred, since)
        val publishedSince = mapTodayStartDate(since)

        return if (isNewestFirst(sortOrder)) {
            queries.quotaListNewestFirst(
                quota = !ignoreQuota,
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = lastReadAt,
                lastUnstarredAt = lastUnstarredAt,
                publishedSince = publishedSince,
                query = query,
                wholeHistory = wholeHistory,
                priorities = TODAY_PRIORITIES,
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
                publishedSince = publishedSince,
                query = query,
                wholeHistory = wholeHistory,
                priorities = TODAY_PRIORITIES,
            )
        }
    }

    fun unreadArticleIDs(
        status: ArticleStatus,
        range: MarkRead,
        sortOrder: SortOrder,
        query: String?,
        since: OffsetDateTime? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<String> {
        val (_, starred) = status.toStatusPair
        val (afterArticleID, beforeArticleID) = range.toPair

        return database.articlesByStatusQueries.quotaFindArticleIDs(
            quota = !ignoreQuota,
            starred = starred,
            afterArticleID = afterArticleID,
            beforeArticleID = beforeArticleID,
            publishedSince = mapTodayStartDate(since),
            newestFirst = isNewestFirst(sortOrder),
            query = query,
            wholeHistory = wholeHistory,
            // 0.5.41: the Today list draws the same priorities the query keeps (main/important).
            priorities = TODAY_PRIORITIES,
        )
    }

    fun count(
        status: ArticleStatus,
        query: String? = null,
        since: OffsetDateTime? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<Long> {
        val (read, starred) = status.toStatusPair

        return database.articlesByStatusQueries.quotaCountAll(
            quota = !ignoreQuota,
            read = read,
            starred = starred,
            query = query,
            lastReadAt = mapLastRead(read, since),
            lastUnstarredAt = mapLastUnstarred(starred, since),
            publishedSince = mapTodayStartDate(since),
            wholeHistory = wholeHistory,
            priorities = TODAY_PRIORITIES,
        )
    }

    fun neighbors(
        status: ArticleStatus,
        sortOrder: SortOrder,
        since: OffsetDateTime?,
        articleID: String,
        query: String? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Pair<String?, String?> {
        val (read, starred) = status.toStatusPair
        val newestFirst = isNewestFirst(sortOrder)
        val queries = database.articlesByStatusQueries
        val publishedSince = mapTodayStartDate(since)
        val lastReadAt = mapLastRead(read, since)
        val lastUnstarredAt = mapLastUnstarred(starred, since)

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
            priorities = TODAY_PRIORITIES,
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
            priorities = TODAY_PRIORITIES,
        ).executeAsOneOrNull()

        return previous to next
    }

    /**
     * Anchor the 24h window on the session [since] (the list snapshot / reader cutoff) rather than
     * the current instant, so the list pager and the reader's neighbor query — which run at
     * different times — agree on the Today window instead of drifting apart near the boundary.
     */
    private fun mapTodayStartDate(since: OffsetDateTime?): Long {
        return (since ?: OffsetDateTime.now()).minusHours(24).toEpochSecond()
    }

    private companion object {
        /** 0.5.52 (D8): the Today list and its count are counted under one, explicit priority set. */
        val TODAY_PRIORITIES = FeedPriority.IMPORTANT.inclusivePriorities
    }
}
