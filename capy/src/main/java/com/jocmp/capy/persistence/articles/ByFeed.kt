package com.jocmp.capy.persistence.articles

import app.cash.sqldelight.Query
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.listMapper
import com.jocmp.capy.persistence.toStatusPair
import java.time.OffsetDateTime

class ByFeed(private val database: Database) {
    fun all(
        feedIDs: List<String>,
        status: ArticleStatus,
        query: String? = null,
        since: OffsetDateTime,
        limit: Long,
        sortOrder: SortOrder,
        offset: Long,
        priority: FeedPriority,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<Article> {
        val (read, starred) = status.toStatusPair

        val queries = database.articlesByFeedQueries

        return if (isDescendingOrder(sortOrder)) {
            queries.allNewestFirst(
                feedIDs = feedIDs,
                query = query,
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = mapLastRead(read, since),
                lastUnstarredAt = mapLastUnstarred(starred, since),
                publishedSince = null,
                priorities = priority.inclusivePriorities,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                mapper = ::listMapper
            )
        } else {
            queries.allOldestFirst(
                feedIDs = feedIDs,
                query = query,
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = mapLastRead(read, since),
                lastUnstarredAt = mapLastUnstarred(starred, since),
                publishedSince = null,
                priorities = priority.inclusivePriorities,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                mapper = ::listMapper
            )
        }
    }

    fun unreadArticleIDs(
        status: ArticleStatus,
        feedIDs: List<String>,
        range: MarkRead,
        sortOrder: SortOrder,
        priority: FeedPriority,
        query: String?,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<String> {
        val (_, starred) = status.toStatusPair
        val (afterArticleID, beforeArticleID) = range.toPair

        return database.articlesByFeedQueries.findArticleIDs(
            feedIDs = feedIDs,
            starred = starred,
            afterArticleID = afterArticleID,
            beforeArticleID = beforeArticleID,
            publishedSince = null,
            newestFirst = isNewestFirst(sortOrder),
            query = query,
            priorities = priority.inclusivePriorities,
            ignoreQuota = ignoreQuota,
            wholeHistory = wholeHistory,
        )
    }

    fun neighbors(
        feedIDs: List<String>,
        status: ArticleStatus,
        sortOrder: SortOrder,
        since: OffsetDateTime?,
        priority: FeedPriority,
        articleID: String,
        query: String? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Pair<String?, String?> {
        val (read, starred) = status.toStatusPair
        val newestFirst = isNewestFirst(sortOrder)
        val queries = database.articlesByFeedQueries

        val previous = if (newestFirst) {
            queries.articleBeforeNewestFirst(
                articleID = articleID,
                feedIDs = feedIDs,
                read = read,
                lastReadAt = mapLastRead(read, since),
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                starred = starred,
                lastUnstarredAt = mapLastUnstarred(starred, since),
                publishedSince = null,
                priorities = priority.inclusivePriorities,
                query = query,
            )
        } else {
            queries.articleBeforeOldestFirst(
                articleID = articleID,
                feedIDs = feedIDs,
                read = read,
                lastReadAt = mapLastRead(read, since),
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                starred = starred,
                lastUnstarredAt = mapLastUnstarred(starred, since),
                publishedSince = null,
                priorities = priority.inclusivePriorities,
                query = query,
            )
        }.executeAsOneOrNull()

        val next = if (newestFirst) {
            queries.articleAfterNewestFirst(
                articleID = articleID,
                feedIDs = feedIDs,
                read = read,
                lastReadAt = mapLastRead(read, since),
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                starred = starred,
                lastUnstarredAt = mapLastUnstarred(starred, since),
                publishedSince = null,
                priorities = priority.inclusivePriorities,
                query = query,
            )
        } else {
            queries.articleAfterOldestFirst(
                articleID = articleID,
                feedIDs = feedIDs,
                read = read,
                lastReadAt = mapLastRead(read, since),
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                starred = starred,
                lastUnstarredAt = mapLastUnstarred(starred, since),
                publishedSince = null,
                priorities = priority.inclusivePriorities,
                query = query,
            )
        }.executeAsOneOrNull()

        return previous to next
    }

    fun count(
        feedIDs: List<String>,
        status: ArticleStatus,
        query: String?,
        since: OffsetDateTime?,
        priority: FeedPriority,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<Long> {
        val (read, starred) = status.toStatusPair

        return database.articlesByFeedQueries.countAll(
            feedIDs = feedIDs,
            query = query,
            read = read,
            starred = starred,
            lastReadAt = mapLastRead(read, since),
            lastUnstarredAt = mapLastUnstarred(starred, since),
            priorities = priority.inclusivePriorities,
            publishedSince = null,
            ignoreQuota = ignoreQuota,
            wholeHistory = wholeHistory,
        )
    }
}
