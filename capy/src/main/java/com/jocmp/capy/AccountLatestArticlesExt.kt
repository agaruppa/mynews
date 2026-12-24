package com.jocmp.capy

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.common.withIOContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow

fun Account.latestArticles(limit: Long = 30): Flow<List<Article>> {
    return articleRecords
        .byStatus
        .all(
            status = ArticleStatus.UNREAD,
            query = null,
            since = null,
            limit = limit,
            sortOrder = SortOrder.NEWEST_FIRST,
            offset = 0,
        )
        .asFlow()
        .mapToList(Dispatchers.IO)
}

/**
 * One-shot read of the newest articles across every feed, newest first.
 *
 * Used after a refresh to warm the image cache for the thumbnails the list is about to show: the
 * caller trims the result by age and per feed, so this stays a plain "newest [limit]" read.
 */
suspend fun Account.recentArticles(limit: Long): List<Article> = withIOContext {
    articleRecords
        .byStatus
        .all(
            status = ArticleStatus.ALL,
            query = null,
            since = null,
            limit = limit,
            sortOrder = SortOrder.NEWEST_FIRST,
            offset = 0,
        )
        .executeAsList()
}
