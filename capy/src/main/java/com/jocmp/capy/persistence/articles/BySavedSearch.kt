package com.jocmp.capy.persistence.articles

import app.cash.sqldelight.Query
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.toStatusPair
import java.time.OffsetDateTime

class BySavedSearch(private val database: Database) {
    fun all(
        savedSearchID: String,
        status: ArticleStatus,
        query: String? = null,
        since: OffsetDateTime,
        limit: Long,
        sortOrder: SortOrder,
        offset: Long,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<Article> {
        val (read, starred) = status.toStatusPair
        val queries = database.articlesBySavedSearchQueries
        val lastReadAt = mapLastRead(read, since)
        val lastUnstarredAt = mapLastUnstarred(starred, since)

        return if (isDescendingOrder(sortOrder)) {
            queries.quotaListNewestFirst(
                quota = !ignoreQuota,
                savedSearchID = savedSearchID,
                query = query,
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = lastReadAt,
                lastUnstarredAt = lastUnstarredAt,
                publishedSince = null,
                wholeHistory = wholeHistory,
            )
        } else {
            queries.quotaListOldestFirst(
                quota = !ignoreQuota,
                savedSearchID = savedSearchID,
                query = query,
                read = read,
                starred = starred,
                limit = limit,
                offset = offset,
                lastReadAt = lastReadAt,
                lastUnstarredAt = lastUnstarredAt,
                publishedSince = null,
                wholeHistory = wholeHistory,
            )
        }
    }

    fun unreadArticleIDs(
        status: ArticleStatus,
        savedSearchID: String,
        range: MarkRead,
        sortOrder: SortOrder,
        query: String?,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<String> {
        val (_, starred) = status.toStatusPair
        val (afterArticleID, beforeArticleID) = range.toPair

        return database.articlesBySavedSearchQueries.quotaFindArticleIDs(
            quota = !ignoreQuota,
            savedSearchID = savedSearchID,
            starred = starred,
            afterArticleID = afterArticleID,
            beforeArticleID = beforeArticleID,
            publishedSince = null,
            newestFirst = isNewestFirst(sortOrder),
            query = query,
            wholeHistory = wholeHistory,
        )
    }

    fun neighbors(
        savedSearchID: String,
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
        val queries = database.articlesBySavedSearchQueries
        val lastReadAt = mapLastRead(read, since)
        val lastUnstarredAt = mapLastUnstarred(starred, since)

        val previous = queries.quotaArticleBefore(
            quota = !ignoreQuota,
            newestFirst = newestFirst,
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = null,
            query = query,
        ).executeAsOneOrNull()

        val next = queries.quotaArticleAfter(
            quota = !ignoreQuota,
            newestFirst = newestFirst,
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = null,
            query = query,
        ).executeAsOneOrNull()

        return previous to next
    }

    fun count(
        savedSearchID: String,
        status: ArticleStatus,
        query: String?,
        since: OffsetDateTime?,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Query<Long> {
        val (read, starred) = status.toStatusPair

        return database.articlesBySavedSearchQueries.quotaCountAll(
            quota = !ignoreQuota,
            savedSearchID = savedSearchID,
            query = query,
            read = read,
            starred = starred,
            lastReadAt = mapLastRead(read, since),
            lastUnstarredAt = mapLastUnstarred(starred, since),
            publishedSince = null,
            wholeHistory = wholeHistory,
        )
    }
}
