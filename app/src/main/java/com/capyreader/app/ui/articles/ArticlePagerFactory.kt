package com.capyreader.app.ui.articles

import androidx.paging.PagingSource
import app.cash.sqldelight.paging3.QueryPagingSource
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.ArticleRecords
import kotlinx.coroutines.Dispatchers
import java.time.OffsetDateTime

class ArticlePagerFactory(private val database: Database) {
    private val articles = ArticleRecords(database)

    fun findArticles(
        filter: ArticleFilter,
        query: String?,
        sortOrder: SortOrder,
        since: OffsetDateTime,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): PagingSource<Int, Article> {
        return when (filter) {
            is ArticleFilter.Articles ->
                articleSource(filter, query, sortOrder, since, ignoreQuota, wholeHistory)

            is ArticleFilter.Feeds -> feedSource(filter, query, sortOrder, since, ignoreQuota, wholeHistory)
            is ArticleFilter.Folders -> folderSource(filter, query, sortOrder, since, ignoreQuota, wholeHistory)

            is ArticleFilter.SavedSearches ->
                savedSearchSource(filter, query, sortOrder, since, ignoreQuota, wholeHistory)

            is ArticleFilter.Today -> todaySource(filter, query, sortOrder, since, ignoreQuota, wholeHistory)
        }
    }

    private fun articleSource(
        filter: ArticleFilter.Articles,
        query: String?,
        sortOrder: SortOrder,
        since: OffsetDateTime,
        ignoreQuota: Boolean,
        wholeHistory: Boolean,
    ): PagingSource<Int, Article> {
        return QueryPagingSource(
            countQuery = articles.byStatus.count(
                status = filter.status,
                query = query,
                since = since,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            ),
            transacter = database.articlesQueries,
            context = Dispatchers.IO,
            queryProvider = { limit, offset ->
                articles.byStatus.all(
                    status = filter.status,
                    query = query,
                    since = since,
                    limit = limit,
                    sortOrder = sortOrder,
                    offset = offset,
                    ignoreQuota = ignoreQuota,
                    wholeHistory = wholeHistory,
                )
            }
        )
    }

    private fun feedSource(
        filter: ArticleFilter.Feeds,
        query: String?,
        sortOrder: SortOrder,
        since: OffsetDateTime,
        ignoreQuota: Boolean,
        wholeHistory: Boolean,
    ): PagingSource<Int, Article> {
        val feedIDs = listOf(filter.feedID)

        return feedsSource(
            feedIDs = feedIDs,
            filter = filter,
            query = query,
            sortOrder = sortOrder,
            since = since,
            priority = FeedPriority.FEED,
            ignoreQuota = ignoreQuota,
            wholeHistory = wholeHistory,
        )
    }

    private fun folderSource(
        filter: ArticleFilter.Folders,
        query: String?,
        sortOrder: SortOrder,
        since: OffsetDateTime,
        ignoreQuota: Boolean,
        wholeHistory: Boolean,
    ): PagingSource<Int, Article> {
        val feedIDs = database
            .taggingsQueries
            .findFeedIDs(folderTitle = filter.folderTitle)
            .executeAsList()

        return feedsSource(
            feedIDs = feedIDs,
            filter = filter,
            query = query,
            sortOrder = sortOrder,
            since = since,
            priority = FeedPriority.CATEGORY,
            ignoreQuota = ignoreQuota,
            wholeHistory = wholeHistory,
        )
    }

    private fun feedsSource(
        feedIDs: List<String>,
        query: String?,
        filter: ArticleFilter,
        sortOrder: SortOrder,
        priority: FeedPriority,
        since: OffsetDateTime,
        ignoreQuota: Boolean,
        wholeHistory: Boolean,
    ): PagingSource<Int, Article> {
        return QueryPagingSource(
            countQuery = articles.byFeed.count(
                feedIDs = feedIDs,
                status = filter.status,
                query = query,
                since = since,
                priority = priority,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            ),
            transacter = database.articlesQueries,
            context = Dispatchers.IO,
            queryProvider = { limit, offset ->
                articles.byFeed.all(
                    feedIDs = feedIDs,
                    status = filter.status,
                    query = query,
                    since = since,
                    limit = limit,
                    sortOrder = sortOrder,
                    offset = offset,
                    priority = priority,
                    ignoreQuota = ignoreQuota,
                    wholeHistory = wholeHistory,
                )
            }
        )
    }

    private fun savedSearchSource(
        filter: ArticleFilter.SavedSearches,
        query: String?,
        sortOrder: SortOrder,
        since: OffsetDateTime,
        ignoreQuota: Boolean,
        wholeHistory: Boolean,
    ): PagingSource<Int, Article> {
        val savedQuery = savedSearchQuery(filter.savedSearchID)

        if (savedQuery != null) {
            return articleSource(
                filter = ArticleFilter.Articles(filter.savedSearchStatus),
                query = savedQuery,
                sortOrder = sortOrder,
                since = since,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )
        }

        return QueryPagingSource(
            countQuery = articles.bySavedSearch.count(
                savedSearchID = filter.savedSearchID,
                status = filter.status,
                query = query,
                since = since,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            ),
            transacter = database.articlesQueries,
            context = Dispatchers.IO,
            queryProvider = { limit, offset ->
                articles.bySavedSearch.all(
                    savedSearchID = filter.savedSearchID,
                    status = filter.status,
                    query = query,
                    since = since,
                    limit = limit,
                    sortOrder = sortOrder,
                    offset = offset,
                    ignoreQuota = ignoreQuota,
                    wholeHistory = wholeHistory,
                )
            }
        )
    }

    /**
     * M6: a local saved query keeps its text in `query_text` and has no membership rows, so it is
     * shown as the ordinary article list filtered by that text. Sync accounts keep the membership
     * path above — their `query_text` is only a label for the server-side saved search.
     */
    private fun savedSearchQuery(savedSearchID: String): String? {
        return database.saved_searchesQueries
            .find(savedSearchID) { _, _, query, _ -> query.orEmpty() }
            .executeAsOneOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private fun todaySource(
        filter: ArticleFilter.Today,
        query: String?,
        sortOrder: SortOrder,
        since: OffsetDateTime,
        ignoreQuota: Boolean,
        wholeHistory: Boolean,
    ): PagingSource<Int, Article> {
        return QueryPagingSource(
            countQuery = articles.byToday.count(
                status = filter.status,
                query = query,
                since = since,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            ),
            transacter = database.articlesQueries,
            context = Dispatchers.IO,
            queryProvider = { limit, offset ->
                articles.byToday.all(
                    status = filter.status,
                    query = query,
                    limit = limit,
                    sortOrder = sortOrder,
                    offset = offset,
                    since = since,
                    ignoreQuota = ignoreQuota,
                    wholeHistory = wholeHistory,
                )
            }
        )
    }
}
