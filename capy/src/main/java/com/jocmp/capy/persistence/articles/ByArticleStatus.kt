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
    ): Query<Article> {
        val (read, starred) = status.toStatusPair
        val queries = database.articlesByStatusQueries

        return if (isNewestFirst(sortOrder)) {
            queries.allNewestFirst(
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = mapLastRead(read, since),
                lastUnstarredAt = mapLastUnstarred(starred, since),
                publishedSince = null,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                mapper = ::listMapper
            )
        } else {
            queries.allOldestFirst(
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = mapLastRead(read, since),
                lastUnstarredAt = mapLastUnstarred(starred, since),
                publishedSince = null,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                mapper = ::listMapper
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

        return database.articlesByStatusQueries.findArticleIDs(
            starred = starred,
            afterArticleID = afterArticleID,
            beforeArticleID = beforeArticleID,
            publishedSince = null,
            newestFirst = isNewestFirst(sortOrder),
            query = query,
            ignoreQuota = ignoreQuota,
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
    ): Pair<String?, String?> {
        val (read, starred) = status.toStatusPair
        val newestFirst = isNewestFirst(sortOrder)
        val queries = database.articlesByStatusQueries

        val findBefore =
            if (newestFirst) queries::articleBeforeNewestFirst else queries::articleBeforeOldestFirst
        val findAfter =
            if (newestFirst) queries::articleAfterNewestFirst else queries::articleAfterOldestFirst

        val previous = findBefore(
            articleID,
            read,
            mapLastRead(read, since),
            wholeHistory,
            starred,
            mapLastUnstarred(starred, since),
            publishedSince,
            query,
            ignoreQuota,
        ).executeAsOneOrNull()

        val next = findAfter(
            articleID,
            read,
            mapLastRead(read, since),
            wholeHistory,
            starred,
            mapLastUnstarred(starred, since),
            publishedSince,
            query,
            ignoreQuota,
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
    ): Query<Long> {
        val (read, starred) = status.toStatusPair

        return database.articlesByStatusQueries.countAll(
            read = read,
            starred = starred,
            query = query,
            lastReadAt = mapLastRead(read, since),
            lastUnstarredAt = mapLastUnstarred(starred, since),
            publishedSince = null,
            ignoreQuota = ignoreQuota,
            wholeHistory = wholeHistory,
        )
    }
}
