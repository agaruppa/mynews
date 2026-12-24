package com.jocmp.capy.persistence

import app.cash.sqldelight.Query
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import app.cash.sqldelight.coroutines.mapToOneOrDefault
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleNotification
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.common.TimeHelpers.nowUTC
import com.jocmp.capy.common.toDateTimeFromSeconds
import com.jocmp.capy.common.transactionWithErrorHandling
import com.jocmp.capy.common.withIOContext
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.articles.ByArticleStatus
import com.jocmp.capy.persistence.articles.ByFeed
import com.jocmp.capy.persistence.articles.BySavedSearch
import com.jocmp.capy.persistence.articles.ByToday
import com.jocmp.capy.persistence.articles.mapLastRead
import com.jocmp.capy.persistence.articles.quotaCountAll
import com.jocmp.capy.persistence.articles.mapLastUnstarred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.OffsetDateTime
import java.time.ZonedDateTime

class ArticleRecords(
    private val database: Database
) {
    val byStatus = ByArticleStatus(database)
    val byFeed = ByFeed(database)
    val bySavedSearch = BySavedSearch(database)
    val byToday = ByToday(database)

    // 0.5.51: a star is a change to one quota bucket, not to the whole database (see
    // `FeedQuotaRecords.recomputeBucketsForArticles`).
    private val feedQuotaRecords = FeedQuotaRecords(database)

    suspend fun find(articleID: String): Article? = withIOContext {
        database.articlesQueries.findBy(
            articleID = articleID,
            mapper = ::articleMapper
        ).executeAsOneOrNull()
    }

    /**
     * Creates a new status record. On conflict it does nothing.
     */
    fun createStatus(articleID: String, updatedAt: ZonedDateTime, read: Boolean) {
        val updatedAtSeconds = updatedAt.toEpochSecond()

        database.articlesQueries.createStatus(
            article_id = articleID,
            updated_at = updatedAtSeconds,
            read = read,
        )
    }

    /**
     * Create placeholder statuses to be updated
     * by the [findMissingArticles] query
     */
    fun createStatuses(articleIDs: List<String>, updatedAt: ZonedDateTime = nowUTC()) {
        database.transactionWithErrorHandling {
            articleIDs.forEach { createStatus(articleID = it, updatedAt = updatedAt, read = false) }
        }
    }

    /**
     * Upserts a record status. On conflict it overwrites "read" metadata.
     */
    fun updateStatus(articleID: String, updatedAt: ZonedDateTime, read: Boolean, starred: Boolean) {
        val updatedAtSeconds = updatedAt.toEpochSecond()

        val lastReadAt = if (read) {
            updatedAtSeconds
        } else {
            null
        }

        database.articlesQueries.updateStatus(
            article_id = articleID,
            updated_at = updatedAtSeconds,
            last_read_at = lastReadAt,
            read = read,
            starred = starred
        )
    }

    fun findMissingArticles(): List<String> {
        return database
            .articlesQueries
            .findMissingArticles()
            .executeAsList()
    }

    /**
     * The boundary of a refresh pass: the moment the pass began, taken by the caller before its
     * first article is fetched, so every article the pass brings arrives at or after it.
     *
     * Only the channels the pass brought articles to keep the new mark: the mark means "the start
     * of the last pass that brought something", and that is the boundary the journal issue and the
     * archive are cut by. A pass that comes back with nothing — no news at all, or only articles
     * already stored (their arrival stamp is kept by the upsert) — leaves every mark where it was,
     * so the issue the owner is reading does not turn empty and the archive does not swallow the
     * list. See [startRefreshPass] for the raw write this uses.
     *
     * A pass over several channels writes the same stamp to every one of them that brought
     * something (the caller takes it once); the mark is per channel, not per pass, so no channel
     * can push another one out.
     */
    fun commitRefreshPass(feedIDs: List<String>, startedAtMillis: Long) {
        if (feedIDs.isEmpty()) return

        val arrived = arrivedFeedIDsSince(sinceMillis = startedAtMillis).toSet()
        val brought = feedIDs.distinct().filter { feedID -> feedID in arrived }

        startRefreshPass(feedIDs = brought, startedAtMillis = startedAtMillis)
    }

    /** The channels a pass that began at [sinceMillis] brought at least one article to. */
    fun arrivedFeedIDsSince(sinceMillis: Long): List<String> {
        return database.articlesQueries
            .feedsArrivedSince(sinceMillis = sinceMillis)
            .executeAsList()
            .mapNotNull { row -> row.feed_id }
    }

    /**
     * Writes the pass mark itself: one stamp per channel. This is the raw write — a refresh pass
     * goes through [commitRefreshPass], which writes only the channels the pass brought articles
     * to. Calling this directly moves the boundary whether or not anything arrived, which is what a
     * pass that brought nothing must never do.
     *
     * A pass over several channels writes the same stamp to every one of them (the caller takes it
     * once); the mark is per channel, not per pass, so no channel can push another one out.
     */
    fun startRefreshPass(feedIDs: List<String>, startedAtMillis: Long) {
        if (feedIDs.isEmpty()) return

        database.transaction {
            feedIDs.distinct().forEach { feedID ->
                database.refresh_passesQueries.upsert(
                    feedID = feedID,
                    startedAt = startedAtMillis,
                )
            }
        }
    }

    /**
     * The articles that came into the database during the last refresh pass of their own channel
     * that brought articles, with the arrival stamp each of them got — the only ones a journal
     * issue is built from when the per-channel limit is set. Read once per issue, not per article:
     * the query settles the boundary for every channel at once.
     *
     * A channel with no mark at all — never refreshed in this database, or only ever refreshed with
     * an empty result — contributes its whole history: the same rule the list queries follow with
     * `refresh_passes.feed_id IS NULL`, so no channel is cut out of the issue for the lack of a
     * mark. The per-feed limit still caps how much of it the issue shows.
     *
     * 0.5.44: a mark that no article backs is not a mark. Version 0.5.42 wrote a pass stamp for a
     * pass that brought nothing and those rows survived the upgrade, so the query itself ignores a
     * mark of a channel that has no article arrived at or after it — such a channel is read exactly
     * as one with no mark, and the owner who upgrades sees his unread articles at once instead of
     * an empty issue. The same guard sits in every list query and in `refreshPassMarks`.
     *
     * The boundary is each feed's own pass mark, not one moment for the whole database and not the
     * newest arrival stamp in the table: a pass over one channel must not push the other channels
     * out of the issue.
     */
    fun journalCurrentBatch(): Map<String, Long> {
        return database.articlesQueries
            .journalCurrentBatch()
            .executeAsList()
            .mapNotNull { row -> row.fetched_at?.let { stamp -> row.id to stamp } }
            .toMap()
    }

    /**
     * P14: the refresh pass mark of every channel, feed id to the moment its last pass began. The
     * archive is cut by the same boundary as the journal issue, and it needs the marks themselves to
     * tell a channel that was refreshed from one that never was: an article of a channel with no
     * mark is the current issue, not archive, so a fresh install does not open on an empty list.
     *
     * 0.5.44: a mark that no article backs is not a mark here either, so the stamp 0.5.42 left
     * behind for an empty pass does not send that channel's whole history to the archive.
     */
    fun refreshPassMarks(): Map<String, Long> {
        return database.refresh_passesQueries
            .marks()
            .executeAsList()
            .associate { row -> row.feed_id to row.started_at }
    }

    /**
     * The owner's rule, list side: the candidates of "Список для чтения" — the whole history, no day
     * of grace and no archive cut, and the channel's daily quota ignored. A quota is a rule of an
     * issue, not of the owner's own list: with ten saved articles and a limit of five, the reading
     * list shows ten. Which of these rows are saved is decided in Kotlin, by the address, in
     * `readLaterArticles` — one pure function, so the rule is testable without a screen.
     */
    fun readLaterCandidates(): Query<Article> = byStatus.all(
        status = ArticleStatus.ALL,
        query = null,
        limit = Long.MAX_VALUE,
        offset = 0,
        sortOrder = SortOrder.NEWEST_FIRST,
        wholeHistory = true,
        ignoreQuota = true,
    )

    /**
     * The same candidates as a flow: one emission per change to the articles, the channels or their
     * statuses, so the reading list follows the database — saving an article writes a page into the
     * read-later feed and the list redraws without a restart.
     */
    fun readLaterCandidatesFlow(): Flow<List<Article>> = readLaterCandidates()
        .asFlow()
        .mapToList(Dispatchers.IO)

    /**
     * The ids of the feeds that hold the saved pages themselves (`feeds.read_later = 1`). A saved
     * page and the article it was saved from carry one address, and the reading list keeps one row
     * per address: this is how the two are told apart — the row of a channel is preferred.
     */
    fun readLaterFeedIDsFlow(): Flow<List<String>> = database.feedsQueries
        .findReadLaterFeedID()
        .asFlow()
        .mapToList(Dispatchers.IO)

    /** The saved addresses as a flow, watched for the same reason as [readLaterCandidatesFlow]. */
    fun readLaterURLsFlow(): Flow<List<String>> = database.articlesQueries
        .readLaterURLs()
        .asFlow()
        .mapToList(Dispatchers.IO)
        .map { urls -> urls.filterNotNull() }

    /**
     * The owner's rule: the addresses of everything the read-later feed holds. Saving an article
     * for later writes a page of its own into that feed (`Account.createPage`), so the saved copy
     * and the original are two rows with one URL — the archive tells them apart by the address and
     * never takes an article the owner saved. Read once per pass: one query, not one per article.
     */
    fun readLaterURLs(): List<String> {
        return database.articlesQueries
            .readLaterURLs()
            .executeAsList()
            .filterNotNull()
    }

    /**
     * P14: removes archive pages for good, with their statuses, saved-search memberships,
     * notifications and enclosures. The ids are picked by the caller (`archiveExpired`), so nothing
     * outside the archive's own retention can reach this.
     */
    fun deletePages(articleIDs: List<String>) {
        if (articleIDs.isEmpty()) return

        database.transactionWithErrorHandling {
            database.articlesQueries.deletePagesByIDs(articleIDs = articleIDs)
        }
    }

    internal suspend fun createNotifications(since: ZonedDateTime): List<ArticleNotification> {
        val articleIDs =
            notificationQueries.articlesToNotify(since = since.toEpochSecond()).executeAsList()

        articleIDs.forEach {
            database.transactionWithErrorHandling {
                notificationQueries.createNotification(article_id = it)
            }
        }

        return notifications(articleIDs)
    }

    private suspend fun notifications(articleIDs: List<String>): List<ArticleNotification> {
        return notificationQueries
            .notificationsByID(
                article_ids = articleIDs,
                mapper = ::articleNotificationMapper
            )
            .asFlow()
            .mapToList(Dispatchers.IO)
            .firstOrNull()
            .orEmpty()
    }

    internal suspend fun countActiveNotifications(): Long = withIOContext {
        notificationQueries
            .countActive()
            .executeAsOneOrNull() ?: 0
    }

    internal suspend fun dismissStaleNotifications() = withIOContext {
        notificationQueries.dismissStaleNotifications(deleted_at = nowUTC().toEpochSecond())
    }

    internal suspend fun dismissNotifications(ids: List<String>) = withIOContext {
        ids.chunked(500).forEach { batchIDs ->
            notificationQueries.dismissNotifications(
                articleIDs = batchIDs,
                deleted_at = nowUTC().toEpochSecond()
            )
        }
    }

    suspend fun deleteAllArticles() = withIOContext {
        database.articlesQueries.deleteAllArticles()
    }

    fun deleteOldArticles(before: ZonedDateTime) {
        database.transactionWithErrorHandling {
            val maxDate = before.toEpochSecond()

            database.articlesQueries.deleteArticles(publishedBefore = maxDate)
        }
    }

    /**
     * Deletes the [batchSize] oldest read, unstarred articles published before [before] and
     * returns how many rows went. Starred and unread articles are never selected, so a caller can
     * loop on this until it returns 0 without ever touching what the owner asked to keep.
     */
    fun deleteOldestReadArticles(before: ZonedDateTime, batchSize: Long): Long {
        val maxDate = before.toEpochSecond()
        val countBefore = database.articlesQueries.countArticles().executeAsOne()

        database.transactionWithErrorHandling {
            database.articlesQueries.deleteOldestReadArticles(
                publishedBefore = maxDate,
                batchSize = batchSize,
            )
        }

        val countAfter = database.articlesQueries.countArticles().executeAsOne()

        return (countBefore - countAfter).coerceAtLeast(0)
    }

    fun deleteOrphanedStatuses(before: ZonedDateTime) {
        database.transactionWithErrorHandling {
            val cutoffDate = before.toEpochSecond()

            database.articlesQueries.deleteOrphanedStatuses(cutoffDate = cutoffDate)
        }
    }

    fun markAllUnread(articleIDs: List<String>, updatedAt: ZonedDateTime = nowUTC()) {
        val updated = updatedAt.toEpochSecond()

        database.transactionWithErrorHandling {
            articleIDs.distinct().forEach { articleID ->
                database.articlesQueries.upsertUnread(
                    articleID = articleID,
                    updatedAt = updated
                )
            }

            database.articlesQueries.updateStaleUnreads()
        }
    }

    fun markAllStarred(articleIDs: List<String>, updatedAt: ZonedDateTime = nowUTC()) {
        val updated = updatedAt.toEpochSecond()

        database.transactionWithErrorHandling {
            articleIDs.distinct().forEach { articleID ->
                database.articlesQueries.upsertStarred(
                    articleID = articleID,
                    updatedAt = updated
                )
            }

            database.articlesQueries.updateStaleStars()

            // 0.5.51: the starred articles of this batch gave their slots back, so the buckets they
            // sit in are ranked again. Nothing else in the database moves.
            feedQuotaRecords.recomputeBucketsForArticles(articleIDs)
        }
    }

    fun markAllRead(articleIDs: List<String>, lastReadAt: ZonedDateTime = nowUTC()) {
        database.transactionWithErrorHandling {
            val updated = lastReadAt.toEpochSecond()

            database.articlesQueries.markRead(
                articleIDs = articleIDs,
                read = true,
                lastReadAt = updated,
            )
        }
    }

    fun markUnread(articleID: String) {
        database.articlesQueries.markRead(
            articleIDs = listOf(articleID),
            read = false,
            lastReadAt = null,
        )
    }

    /**
     * 0.5.51: starring gives the article's slot back and hides nothing, so the bucket it sits in is
     * ranked again — its own channel and its own local day, nothing else.
     */
    fun addStar(articleID: String) {
        database.articlesQueries.markStarred(
            articleID = articleID,
            starred = true,
            lastUnstarredAt = null,
        )

        feedQuotaRecords.recomputeBucketsForArticles(listOf(articleID))
    }

    /**
     * 0.5.51: unstarring takes the slot away again. It used to hide the article itself: the old
     * pass left a starred article with no rank at all, and the moment the star came off, the
     * article was suddenly past the quota. The bucket is now ranked from scratch, so the article
     * keeps the place its own date gives it.
     */
    fun removeStar(articleID: String) {
        database.articlesQueries.markStarred(
            articleID = articleID,
            starred = false,
            lastUnstarredAt = nowUTC().toEpochSecond(),
        )

        feedQuotaRecords.recomputeBucketsForArticles(listOf(articleID))
    }

    /**
     * The sidebar badge, counted under the same predicate as the list it opens: the per-feed daily
     * quota (starred articles are never hidden by it) and the feed priorities. [since] and [query]
     * are what the caller passes to the list; a plain unread badge passes neither.
     */
    fun countAll(
        status: ArticleStatus,
        query: String? = null,
        since: OffsetDateTime? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
        priorities: List<String> = FeedPriority.FEED.inclusivePriorities,
    ): Flow<Map<String, Long>> {
        val (read, starred) = status.forCounts

        return database.articlesQueries.quotaCountAll(
            quota = !ignoreQuota,
            read = read,
            starred = starred,
            publishedSince = since?.toEpochSecond(),
            query = query,
            wholeHistory = wholeHistory,
            priorities = priorities,
            mapper = { feedID, count -> (feedID ?: "") to count },
        )
            .asFlow()
            .mapToList(Dispatchers.IO)
            .map { list -> list.toMap() }
    }

    fun countAllBySavedSearch(
        status: ArticleStatus,
        wholeHistory: Boolean = false,
    ): Flow<Map<String, Long>> {
        val (read, starred) = status.forCounts

        val membershipCounts = database.articlesQueries.countAllBySavedSearch(
            read = read,
            starred = starred,
            wholeHistory = wholeHistory,
        )
            .asFlow()
            .mapToList(Dispatchers.IO)
            .map { list ->
                list.associate { it.saved_search_id to it.COUNT }
            }

        return combine(membershipCounts, queryCounts(status)) { membership, queries ->
            membership + queries
        }
    }

    /**
     * M6: a local saved query has no `saved_search_articles` rows — its count is the `LIKE` search
     * over every feed, the same predicate its list uses.
     *
     * Counted under [ArticleStatus.forCountsStatus], the status the label counts above use, so a
     * saved query and a label in the same drawer move on the same read.
     */
    private fun queryCounts(status: ArticleStatus): Flow<Map<String, Long>> {
        return SavedSearchRecords(database).all()
            .map { savedSearches -> savedSearches.filter { !it.query.isNullOrBlank() } }
            .flatMapLatest { savedSearches ->
                if (savedSearches.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    combine(
                        savedSearches.map { savedSearch ->
                            byStatus.count(
                                status = status.forCountsStatus,
                                query = savedSearch.query,
                                since = null,
                            ).asFlow().mapToOne(Dispatchers.IO).map { savedSearch.id to it }
                        }
                    ) { pairs -> pairs.toMap() }
                }
            }
    }

    fun countUnread(
        filter: ArticleFilter,
        query: String?,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Flow<Long> {
        val since = null

        val count = when (filter) {
            is ArticleFilter.Articles -> byStatus.count(
                status = filter.articleStatus,
                query = query,
                since = null,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.Feeds -> byFeed.count(
                feedIDs = listOf(filter.feedID),
                status = filter.feedStatus,
                query = query,
                since = since,
                priority = FeedPriority.FEED,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.Folders -> byFeed.count(
                feedIDs = folderFeedIDs(filter),
                status = filter.status,
                query = query,
                since = since,
                // 0.5.41: every priority of the folder, the same set its list shows since 0.5.36.
                priority = FeedPriority.FEED,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.SavedSearches -> bySavedSearch.count(
                savedSearchID = filter.savedSearchID,
                status = filter.status,
                query = query,
                since = since,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.Today -> byToday.count(
                status = filter.status,
                query = query,
                since = null,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )
        }

        return count.asFlow().mapToOneOrDefault(0L, Dispatchers.IO)
    }

    /**
     * Articles the per-feed daily quota keeps off the current filter's list. Zero for filters
     * that have no quota of their own (the article-status and Today streams).
     *
     * 0.5.52 (D5): counted under the list's own status. The footer sits under a list that is
     * drawn for All or for Unread, and it used to count hidden articles of both: a channel opened
     * on Unread said "hidden 12" over a list where only 4 of them were unread. The read and star
     * clauses are the ones the list queries use. 0.5.52: the whole predicate is now a copy of the
     * list's own (see countQuotaHidden in articlesByFeed.sq) plus `quota_hidden = 1`, so the
     * footer can only disagree with the list if the caller passes different flags.
     */
    fun countQuotaHidden(
        filter: ArticleFilter,
        wholeHistory: Boolean = false,
        query: String? = null,
    ): Flow<Long> {
        val (feedIDs, priority, status) = when (filter) {
            is ArticleFilter.Feeds -> Triple(listOf(filter.feedID), FeedPriority.FEED, filter.feedStatus)
            // 0.5.41: the same priorities the folder list draws (FeedPriority.FEED).
            is ArticleFilter.Folders -> Triple(folderFeedIDs(filter), FeedPriority.FEED, filter.status)
            else -> return flowOf(0L)
        }
        val (read, starred) = status.toStatusPair

        return database
            .articlesByFeedQueries
            .countQuotaHidden(
                feedIDs = feedIDs,
                read = read,
                lastReadAt = mapLastRead(read, null),
                wholeHistory = wholeHistory,
                starred = starred,
                lastUnstarredAt = mapLastUnstarred(starred, null),
                publishedSince = null,
                query = query,
                priorities = priority.inclusivePriorities,
            )
            .asFlow()
            .mapToOneOrDefault(0L, Dispatchers.IO)
    }

    suspend fun countToday(status: ArticleStatus): Long = withIOContext {
        byToday.count(
            status = status,
            query = null,
            since = null
        ).executeAsOneOrNull() ?: 0L
    }

    /** Date in UTC */
    fun maxArrivedAt(): ZonedDateTime {
        val max = byStatus.maxArrivedAt()

        max ?: return cutoffDate()

        return max.toDateTimeFromSeconds
    }

    fun filterUnreadStatuses(ids: List<String>): List<String> {
        return database.articlesQueries.filterUnreadStatuses(ids).executeAsList()
    }

    /**
     * The previous/next article id relative to [articleID] in the order/membership [filter] shows.
     * [since] is the session cutoff (keeps this-session reads/unstars pinned), matching the list.
     */
    fun neighbors(
        filter: ArticleFilter,
        sortOrder: SortOrder,
        since: java.time.OffsetDateTime?,
        articleID: String,
        query: String? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Pair<String?, String?> {
        return when (filter) {
            is ArticleFilter.Articles -> byStatus.neighbors(
                filter.articleStatus,
                sortOrder = sortOrder,
                since = since,
                articleID = articleID,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.Feeds -> byFeed.neighbors(
                feedIDs = listOf(filter.feedID),
                status = filter.feedStatus,
                sortOrder = sortOrder,
                since = since,
                priority = FeedPriority.FEED,
                articleID = articleID,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.Folders -> byFeed.neighbors(
                feedIDs = folderFeedIDs(filter),
                status = filter.status,
                sortOrder = sortOrder,
                since = since,
                // 0.5.41: the next article of a folder is the next one the folder list draws.
                priority = FeedPriority.FEED,
                articleID = articleID,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.SavedSearches -> bySavedSearch.neighbors(
                savedSearchID = filter.savedSearchID,
                status = filter.status,
                sortOrder = sortOrder,
                since = since,
                articleID = articleID,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.Today -> byToday.neighbors(
                status = filter.status,
                sortOrder = sortOrder,
                since = since,
                articleID = articleID,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )
        }
    }

    fun unreadArticleIDs(
        filter: ArticleFilter,
        range: MarkRead,
        sortOrder: SortOrder,
        query: String?,
        since: java.time.OffsetDateTime? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
        /**
         * 0.5.41: the priorities the Articles filter reaches. The list of that filter draws
         * main/important only (0.5.52 D8: the set is passed from here, no longer spelled in
         * articlesByStatus.sq), so that is the default; the headline pass asks for
         * [FeedPriority.FEED] — every article a folder list shows.
         */
        priority: FeedPriority = FeedPriority.IMPORTANT,
    ): List<String> {
        val ids = when (filter) {
            is ArticleFilter.Articles -> byStatus.unreadArticleIDs(
                filter.articleStatus,
                range = range,
                sortOrder = sortOrder,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
                priority = priority,
            )

            is ArticleFilter.Feeds -> byFeed.unreadArticleIDs(
                filter.feedStatus,
                feedIDs = listOf(filter.feedID),
                range = range,
                sortOrder = sortOrder,
                query = query,
                priority = FeedPriority.FEED,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.Folders -> {
                // 0.5.41: every priority of the folder, the same set its list shows since 0.5.36
                // (ArticlePagerFactory.folderSource). The folder was counted and drawn with
                // FeedPriority.FEED but walked with FeedPriority.CATEGORY, so "mark all read" and
                // the title pass left the `feed`-priority channels of a folder out.
                byFeed.unreadArticleIDs(
                    filter.status,
                    feedIDs = folderFeedIDs(filter),
                    range = range,
                    sortOrder = sortOrder,
                    query = query,
                    priority = FeedPriority.FEED,
                    ignoreQuota = ignoreQuota,
                    wholeHistory = wholeHistory,
                )
            }

            is ArticleFilter.SavedSearches -> bySavedSearch.unreadArticleIDs(
                filter.status,
                savedSearchID = filter.savedSearchID,
                range = range,
                sortOrder = sortOrder,
                query = query,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )

            is ArticleFilter.Today -> byToday.unreadArticleIDs(
                filter.status,
                range = range,
                sortOrder = sortOrder,
                query = query,
                since = since,
                ignoreQuota = ignoreQuota,
                wholeHistory = wholeHistory,
            )
        }

        return ids.executeAsList()
    }

    private fun folderFeedIDs(filter: ArticleFilter.Folders): List<String> {
        return database
            .taggingsQueries
            .findFeedIDs(folderTitle = filter.folderTitle)
            .executeAsList()
    }

    private fun cutoffDate(): ZonedDateTime {
        return nowUTC().minusMonths(3)
    }

    private val notificationQueries
        get() = database.article_notificationsQueries
}
