package com.jocmp.capy

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import com.jocmp.capy.ArticleStatus.UNREAD
import com.jocmp.capy.accounts.AddFeedResult
import com.jocmp.capy.accounts.AutoDelete
import com.jocmp.capy.accounts.FaviconFinder
import com.jocmp.capy.accounts.FaviconPolicy
import com.jocmp.capy.accounts.LocalOkHttpClient
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.accounts.asOPML
import com.jocmp.capy.accounts.feedbin.FeedbinAccountDelegate
import com.jocmp.capy.accounts.feedbin.FeedbinOkHttpClient
import com.jocmp.capy.accounts.forAccount
import com.jocmp.capy.accounts.local.LocalAccountDelegate
import com.jocmp.capy.accounts.miniflux.MinifluxAccountDelegate
import com.jocmp.capy.accounts.reader.buildReaderDelegate
import com.jocmp.capy.articles.ArticleContent
import com.jocmp.capy.articles.MercuryParser
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.common.TimeHelpers.nowUTC
import com.jocmp.capy.common.sortedByName
import com.jocmp.capy.common.sortedByTitle
import com.jocmp.capy.common.transactionWithErrorHandling
import com.jocmp.capy.common.withIOContext
import com.jocmp.capy.db.Database
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.opml.ImportProgress
import com.jocmp.capy.opml.OPMLImporter
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.persistence.EnclosureRecords
import com.jocmp.capy.persistence.FeedQuotaRecords
import com.jocmp.capy.persistence.FeedRecords
import com.jocmp.capy.persistence.FolderRecords
import com.jocmp.capy.persistence.SavedSearchRecords
import com.jocmp.capy.persistence.SidebarOrderRecords
import com.jocmp.capy.persistence.SyncStatusRecords
import com.jocmp.capy.persistence.TaggingRecords
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.preferences.Preference
import com.jocmp.feedbinclient.Feedbin
import com.jocmp.feedfinder.DefaultFeedFinder
import com.jocmp.feedfinder.FeedFinder
import com.jocmp.minifluxclient.Miniflux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.io.InputStream
import java.net.URI
import java.time.ZonedDateTime
import java.util.UUID

data class Account(
    val id: String,
    val path: URI,
    val cacheDirectory: URI,
    val database: Database,
    val preferences: AccountPreferences,
    val source: Source = Source.LOCAL,
    val faviconPolicy: FaviconPolicy,
    private val clientCertManager: ClientCertManager = ClientCertManager { builder, _ -> builder },
    private val userAgent: () -> String,
    private val acceptLanguage: String,
    private val junkKeywords: List<String> = emptyList(),
    private val localHttpClient: OkHttpClient = LocalOkHttpClient.forAccount(path = cacheDirectory),
    val delegate: AccountDelegate = when (source) {
        Source.LOCAL -> LocalAccountDelegate(
            database = database,
            httpClient = localHttpClient,
            preferences = preferences,
            junkKeywords = junkKeywords,
        )

        Source.FEEDBIN -> FeedbinAccountDelegate(
            database = database,
            feedbin = Feedbin.forAccount(
                path = cacheDirectory,
                preferences = preferences
            ),
            preferences = preferences,
        )

        Source.MINIFLUX,
        Source.MINIFLUX_TOKEN -> MinifluxAccountDelegate(
            database = database,
            miniflux = Miniflux.forAccount(
                path = cacheDirectory,
                preferences = preferences,
                source = source,
                clientCertManager = clientCertManager,
            ),
            preferences = preferences,
        )

        Source.FRESHRSS,
        Source.READER -> buildReaderDelegate(
            source = source,
            database = database,
            path = cacheDirectory,
            preferences = preferences,
            clientCertManager = clientCertManager,
        )
    }
) {
    internal val articleRecords = ArticleRecords(database)
    private val enclosureRecords = EnclosureRecords(database)
    private val feedRecords = FeedRecords(database)
    private val folderRecords = FolderRecords(database)
    private val taggingRecords = TaggingRecords(database)
    private val savedSearchRecords = SavedSearchRecords(database)
    private val syncStatusRecords = SyncStatusRecords(database)
    private val feedQuotaRecords = FeedQuotaRecords(database)
    private val sidebarOrderRecords = SidebarOrderRecords(database)

    private val sendArticleStatusMutex = Mutex()

    private val feedFinder: FeedFinder by lazy { DefaultFeedFinder(localHttpClient) }

    private val mercuryParser = MercuryParser(ArticleContent(localHttpClient, userAgent, acceptLanguage))

    val taggedFeeds = feedRecords.taggedFeeds().map {
        it.sortedByTitle()
    }

    val allFeeds = feedRecords.feeds().map {
        it.sortedByTitle()
    }

    val savedSearches = savedSearchRecords.all().map {
        it.sortedByName()
    }

    /**
     * The owner's local sidebar order: `feed:<id>` / `folder:<title>` to position. Combined into
     * [feeds] and [folders] so a move redraws the sidebar without a re-sync.
     */
    val sidebarOrder: Flow<Map<String, Long>> = sidebarOrderRecords.all()

    val feeds: Flow<List<Feed>> = combine(taggedFeeds, sidebarOrder) { all, positions ->
        all.filter { it.folderName.isBlank() }.feedsOrderedBy(positions)
    }

    val folders: Flow<List<Folder>> = combine(taggedFeeds, sidebarOrder) { ungrouped, positions ->
        ungrouped.filter { it.folderName.isNotBlank() }
            .groupBy { it.folderName }
            .map {
                Folder(
                    title = it.key,
                    feeds = it.value.feedsOrderedBy(positions),
                    expanded = it.value.firstOrNull()?.folderExpanded ?: false,
                )
            }
            .foldersOrderedBy(positions)
    }

    val canSaveArticleExternally: Preference<Boolean>
        get() = preferences.canSaveArticleExternally

    suspend fun createPage(url: String) = delegate.createPage(url)

    suspend fun deletePage(articleID: String) = delegate.deletePage(articleID)

    /**
     * Moves a feed one place up ([delta] -1) or down (+1) among its siblings — the feeds of the
     * same folder, or the top-level feeds when it has none. Local only: nothing is sent to the
     * server and the delegate's own order is untouched.
     */
    suspend fun moveSidebarFeed(feedID: String, delta: Int): Boolean {
        val positions = sidebarOrderRecords.positions()
        val all = feedRecords.taggedFeeds().first()
        val feed = all.find { it.id == feedID } ?: return false
        val siblings = all.filter { it.folderName == feed.folderName }
            .feedsOrderedBy(positions)
            .map { feedOrderKey(it.id) }

        return sidebarOrderRecords.move(
            siblings = siblings,
            itemKey = feedOrderKey(feedID),
            delta = delta,
        )
    }

    /** Moves a folder one place up (-1) or down (+1) among the folders. Local only. */
    suspend fun moveSidebarFolder(title: String, delta: Int): Boolean {
        val positions = sidebarOrderRecords.positions()
        val siblings = feedRecords.taggedFeeds().first()
            .filter { it.folderName.isNotBlank() }
            .groupBy { it.folderName }
            .map { Folder(title = it.key, feeds = it.value) }
            .foldersOrderedBy(positions)
            .map { folderOrderKey(it.title) }

        return sidebarOrderRecords.move(
            siblings = siblings,
            itemKey = folderOrderKey(title),
            delta = delta,
        )
    }

    suspend fun saveArticleExternally(articleID: String) = delegate.saveArticleExternally(articleID)

    suspend fun searchFeed(url: String) = feedFinder.find(url)

    suspend fun addFeed(
        url: String,
        title: String? = null,
        folderTitles: List<String>? = null
    ): AddFeedResult {
        return delegate.addFeed(
            url = url,
            title = title,
            folderTitles = folderTitles
        )
    }

    suspend fun editFeed(form: EditFeedFormEntry): Result<Feed> {
        val feed = findFeed(form.feedID) ?: return Result.failure(Throwable("Feed not found"))

        form.dailyQuota?.let { quota ->
            feedQuotaRecords.setQuota(feedID = feed.id, quota = quota)
        }

        return delegate.updateFeed(
            feed = feed,
            title = form.title,
            folderTitles = form.folderTitles
        )
    }

    suspend fun editFolder(form: EditFolderFormEntry): Result<Folder> {
        delegate.updateFolder(
            oldTitle = form.previousTitle,
            newTitle = form.folderTitle
        ).fold(
            onSuccess = {
                database.transactionWithErrorHandling {
                    taggingRecords.updateTitle(
                        previousTitle = form.previousTitle,
                        title = form.folderTitle
                    )
                }

                return findFolder(form.folderTitle)?.let { Result.success(it) }
                    ?: missingFolderError()
            },
            onFailure = {
                return Result.failure(it)
            })
    }

    suspend fun removeFeed(feedID: String): Result<Unit> {
        val feed = feedRecords.find(feedID) ?: return Result.failure(Throwable("Feed not found"))

        return delegate.removeFeed(feed = feed)
            .fold(
                onSuccess = {
                    feedRecords.removeFeed(feedID = feed.id)
                    Result.success(Unit)
                },
                onFailure = {
                    Result.failure(it)
                })
    }

    suspend fun removeFolder(folderTitle: String): Result<Unit> {
        return delegate.removeFolder(folderTitle).fold(
            onSuccess = {
                taggingRecords.deleteByFolderName(folderTitle)
                Result.success(Unit)
            },
            onFailure = {
                Result.failure(it)
            })
    }

    /**
     * 0.5.58: "Delete all subscriptions". Every feed of the account goes the way a single
     * unsubscribe goes ([removeFeed]): the delegate drops the subscription on the server, the local
     * feed row is deleted together with the articles that belonged to it, and the folders left
     * without a feed are cleaned up once the last feed is gone.
     *
     * The account itself, its credentials and the app settings stay untouched — this is not
     * [AccountManager.removeAccount]. Saved pages (`read_later` feeds) are kept: they are not a
     * subscription the reader chose.
     */
    suspend fun removeAllFeeds(): Result<Unit> {
        val feeds = feedRecords.feeds().first().filterNot { it.isReadLater }
        val failures = feeds.mapNotNull { feed ->
            removeFeed(feedID = feed.id).exceptionOrNull()
        }

        if (failures.isEmpty()) {
            taggingRecords.deleteAll()
        }

        return failures.firstOrNull()?.let { Result.failure(it) } ?: Result.success(Unit)
    }

    /**
     * 0.5.50: [onProgress] is handed to the delegate, which calls it after a channel brought
     * articles — the list re-reads itself on it so the reader sees the news as it arrives.
     */
    suspend fun refresh(
        filter: ArticleFilter = ArticleFilter.default(),
        onProgress: () -> Unit = {},
    ): Result<Unit> {
        return try {
            sendArticleStatus()

            val cutoffDate = preferences.autoDelete.get().cutoffDate()

            // 0.5.49: the moment this pass began, taken before the first fetch, so the channels that
            // really brought articles can be told apart afterwards (`arrivedFeedIDsSince`). The
            // quota pass is then restricted to those channels: ranks are partitioned by feed, so
            // re-ranking a channel that brought nothing would write the numbers it already has,
            // and a manual refresh of 68 channels used to re-rank all ~200k articles for nothing.
            val passStartedAt = nowUTC().toInstant().toEpochMilli()

            // The pass mark is written per channel by the delegate, and only for the channels the
            // pass really brought articles to (see `ArticleRecords.commitRefreshPass`): the journal
            // issue and the archive are cut by the start of that feed's own last productive pass, so
            // a pass over one channel leaves the other channels' issues alone and a pass that finds
            // no news leaves every issue as it was. It cannot live here: this method does not know
            // which channels the delegate will cover.
            val result = delegate.refresh(filter, cutoffDate = cutoffDate, onProgress = onProgress)

            // A refresh does not change what is read: the pass mark alone moves the issue and the
            // archive (`ARCHIVE_GRACE_HOURS` in the app's `ArchiveLogic`), and the unread list keeps
            // every unread article of the previous issue exactly as it was before the pass. Marking
            // the previous issue read here emptied the Unread filter on every pull-to-refresh
            // (0.5.33 and earlier); the owner rejected that behaviour outright.
            // 0.5.51: the quota no longer needs the end of the pass. Every article the pass stored
            // was ranked in its own bucket inside the insert transaction (D1), so the pass is over
            // and the list is already right. The old call re-ranked every article of every channel
            // the pass touched — 7.1 s and a 1.5 GB WAL on the owner's database for a result the
            // inserts had already written.

            if (cutoffDate != null) {
                articleRecords.deleteOldArticles(before = cutoffDate)

                articleRecords.deleteOrphanedStatuses(before = cutoffDate)
            }

            result
        } catch (e: Throwable) {
            CapyLog.error("refresh", e)
            Result.failure(e)
        }
    }

    suspend fun sendArticleStatus(): Result<Unit> = sendArticleStatusMutex.withLock {
        withIOContext {
            val statuses = syncStatusRecords.selectForSync()

            if (statuses.isEmpty()) {
                return@withIOContext Result.success(Unit)
            }

            val readToTrue = statuses.filter { it.key == SyncStatus.Key.READ && it.flag }
            val readToFalse = statuses.filter { it.key == SyncStatus.Key.READ && !it.flag }
            val starredToTrue = statuses.filter { it.key == SyncStatus.Key.STARRED && it.flag }
            val starredToFalse = statuses.filter { it.key == SyncStatus.Key.STARRED && !it.flag }

            val errors = listOfNotNull(
                dispatch(readToTrue, SyncStatus.Key.READ, delegate::markRead),
                dispatch(readToFalse, SyncStatus.Key.READ, delegate::markUnread),
                dispatch(starredToTrue, SyncStatus.Key.STARRED, delegate::addStar),
                dispatch(starredToFalse, SyncStatus.Key.STARRED, delegate::removeStar),
            )

            errors.firstOrNull()?.let { Result.failure(it) } ?: Result.success(Unit)
        }
    }

    private suspend fun dispatch(
        statuses: List<SyncStatus>,
        key: SyncStatus.Key,
        callDelegate: suspend (List<String>) -> Result<Unit>
    ): Throwable? {
        if (statuses.isEmpty()) return null

        val articleIDs = statuses.map { it.articleID }

        return callDelegate(articleIDs).fold(
            onSuccess = {
                syncStatusRecords.deleteSelected(articleIDs, key)
                null
            },
            onFailure = { error ->
                syncStatusRecords.resetSelected(articleIDs, key)
                CapyLog.error("send_article_status", error)
                error
            }
        )
    }

    suspend fun findFeed(feedID: String): Feed? {
        return feedRecords.find(feedID)
    }

    suspend fun findSavedSearch(savedSearchID: String): SavedSearch? {
        return savedSearchRecords.find(savedSearchID)
    }

    suspend fun findFolder(title: String): Folder? {
        return feedRecords.findFolder(title = title)
    }

    suspend fun findArticle(articleID: String): Article? {
        if (articleID.isBlank()) {
            return null
        }

        val enclosures = enclosureRecords.findByArticle(articleID)
        return articleRecords.find(articleID = articleID)?.copy(enclosures = enclosures)
    }

    suspend fun addStar(articleID: String): Result<Unit> = statusTransaction {
        articleRecords.addStar(articleID)
        queueStatus(articleID, SyncStatus.Key.STARRED, true)
    }

    suspend fun removeStar(articleID: String): Result<Unit> = statusTransaction {
        articleRecords.removeStar(articleID)
        queueStatus(articleID, SyncStatus.Key.STARRED, false)
    }

    suspend fun addSavedSearch(articleID: String, savedSearchID: String): Result<Unit> {
        return delegate.addSavedSearch(articleID, savedSearchID)
    }

    suspend fun removeSavedSearch(articleID: String, savedSearchID: String): Result<Unit> {
        return delegate.removeSavedSearch(articleID, savedSearchID)
    }

    suspend fun createSavedSearch(name: String): Result<String> {
        return delegate.createSavedSearch(name)
    }

    /**
     * M6: a saved query of the local account. It is a view, not a subscription: the row lives in
     * `saved_searches` (there since migration 8, `query_text`), so no migration is needed, and the
     * list fills up on the ordinary refresh through the `LIKE` search.
     */
    suspend fun createLocalSavedSearch(name: String, query: String): Result<String> = withIOContext {
        val id = UUID.randomUUID().toString()

        savedSearchRecords.upsert(id = id, name = name, query = query)

        Result.success(id)
    }

    suspend fun deleteLocalSavedSearch(savedSearchID: String) = withIOContext {
        savedSearchRecords.delete(savedSearchID)
    }

    fun getArticleSavedSearches(articleID: String): Flow<List<String>> {
        return savedSearchRecords.savedSearchIDsByArticle(articleID)
    }

    fun unreadArticleIDs(
        filter: ArticleFilter,
        range: MarkRead,
        sortOrder: SortOrder,
        query: String?,
        since: java.time.OffsetDateTime? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
        /** 0.5.41: how far down the feed priorities the Articles filter reaches (main/important by default). */
        priority: FeedPriority = FeedPriority.IMPORTANT,
    ): List<String> {
        return articleRecords.unreadArticleIDs(
            filter = filter,
            range = range,
            sortOrder = sortOrder,
            query = query,
            since = since,
            ignoreQuota = ignoreQuota,
            wholeHistory = wholeHistory,
            priority = priority,
        )
    }

    /**
     * Previous/next article id relative to [articleID] for the reader's swipe navigation.
     * Suspends onto IO so the (synchronous) query never runs on the main thread.
     */
    suspend fun neighbors(
        filter: ArticleFilter,
        sortOrder: SortOrder,
        since: java.time.OffsetDateTime?,
        articleID: String,
        query: String? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Pair<String?, String?> = withIOContext {
        articleRecords.neighbors(
            filter = filter,
            sortOrder = sortOrder,
            since = since,
            articleID = articleID,
            query = query,
            ignoreQuota = ignoreQuota,
            wholeHistory = wholeHistory,
        )
    }

    fun countUnread(
        filter: ArticleFilter,
        query: String?,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
    ): Flow<Long> {
        return articleRecords.countUnread(
            filter = filter.withStatus(UNREAD),
            query = query,
            ignoreQuota = ignoreQuota,
            wholeHistory = wholeHistory,
        )
    }

    /**
     * Number of articles the per-feed daily quota keeps out of [filter]'s list.
     */
    fun countQuotaHidden(filter: ArticleFilter): Flow<Long> {
        return articleRecords.countQuotaHidden(filter)
    }

    /**
     * Drops cached translations created before [before], except for starred articles. Returns the
     * number of deleted segments.
     */
    suspend fun deleteOldTranslations(before: Long, batchSize: Long = 500): Long {
        return TranslationRecords(database).deleteOlderThan(before = before, batchSize = batchSize)
    }

    /** Size of the translation cache, for the storage panel. */
    suspend fun translationBytes(): Long = TranslationRecords(database).totalBytes()

    /** Number of stored articles, for the storage panel. */
    suspend fun articleCount(): Long = withIOContext {
        database.articlesQueries.countArticles().executeAsOne()
    }

    /**
     * Deletes articles published before [before] that are read and not starred. Unread or starred
     * articles are always kept: their text is never dropped, whatever their age. Returns the number
     * of articles removed.
     */
    suspend fun deleteOldReadArticles(before: java.time.ZonedDateTime): Long = withIOContext {
        val countBefore = database.articlesQueries.countArticles().executeAsOne()
        articleRecords.deleteOldArticles(before = before)
        val countAfter = database.articlesQueries.countArticles().executeAsOne()

        (countBefore - countAfter).coerceAtLeast(0)
    }

    /**
     * Deletes up to [batchSize] of the oldest read, unstarred articles published before [before].
     * Used by the storage maintenance once the retention pass left the database over the limit:
     * the caller loops until this returns 0. Starred and unread articles are never deleted.
     */
    suspend fun deleteOldestReadArticles(
        before: java.time.ZonedDateTime,
        batchSize: Long = 200,
    ): Long = withIOContext {
        articleRecords.deleteOldestReadArticles(before = before, batchSize = batchSize)
    }

    /**
     * 0.5.51: the quota columns are brought up to date at launch. Two jobs, both rare:
     *
     *  - the day backfill: rows written before 0.5.51 have no `quota_day` yet, and until it is
     *    filled they stay visible (`quota_hidden = 0`), never hidden by an unfinished pass;
     *  - a change of the device's time zone: the day buckets are derived from the article's own
     *    date in the user's zone, so a zone that moved re-derives them and re-ranks the database.
     *    Nothing else ever moves them — not the clock, not the calendar day, not a refresh.
     */
    suspend fun ensureQuotaState() = withIOContext {
        val stamp = quotaZoneStamp()
        val stored = preferences.quotaZone.get()

        val filled = feedQuotaRecords.backfillDays()

        if (stored == stamp) {
            if (filled > 0) feedQuotaRecords.recompute()

            return@withIOContext
        }

        // First launch after 0.5.51: the backfill just derived the days in the zone the device is
        // in now, so there is nothing to re-derive — only the flags to rank.
        if (stored.isNotEmpty()) {
            feedQuotaRecords.rederiveDays()
        }

        preferences.quotaZone.set(stamp)
        feedQuotaRecords.recompute()
    }

    /**
     * The manual "recompute": the whole database, in one pass. Nothing in the ordinary flow calls
     * this — an insert, a star and a quota change each recompute their own bucket.
     */
    suspend fun recomputeQuotaRanks() = withIOContext {
        feedQuotaRecords.recompute()
    }

    // Read flags do not affect quota ranks. Keep every batch in the same transaction,
    // but bound SQL parameter counts. Never swallow a failed status or queue write.
    suspend fun markAllRead(articleIDs: List<String>, batchSize: Int = 500): Result<Unit> =
        statusTransaction {
            require(batchSize > 0)
            articleIDs.distinct().chunked(batchSize.coerceAtMost(500)).forEach { ids ->
                val changed = articleRecords.filterUnreadStatuses(ids)
                if (changed.isNotEmpty()) {
                    database.articlesQueries.markRead(articleIDs = changed, read = true, lastReadAt = nowUTC().toEpochSecond())
                    changed.forEach { queueStatus(it, SyncStatus.Key.READ, true) }
                }
            }
        }

    suspend fun markRead(articleID: String): Result<Unit> = markAllRead(listOf(articleID))

    suspend fun markUnread(articleID: String): Result<Unit> = statusTransaction {
        articleRecords.markUnread(articleID)
        queueStatus(articleID, SyncStatus.Key.READ, false)
    }

    private suspend fun statusTransaction(block: () -> Unit): Result<Unit> = withIOContext {
        try {
            database.transaction { block() }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun queueStatus(articleID: String, key: SyncStatus.Key, flag: Boolean) {
        if (source == Source.LOCAL) return
        database.articleSyncStatusQueries.insertStatus(articleID = articleID, key = key.raw, flag = flag)
    }

    suspend fun fetchFullContent(article: Article): Result<String> {
        return mercuryParser.fetch(article.url)
    }

    suspend fun opmlDocument(): String {
        return OPMLFile(this).opmlDocument()
    }

    suspend fun starredBookmarksDocument(): String {
        return StarredBookmarksFile(this).bookmarksDocument()
    }

    suspend fun createNotifications(since: ZonedDateTime): List<ArticleNotification> {
        return articleRecords.createNotifications(since = since)
    }

    suspend fun dismissStaleNotifications() {
        articleRecords.dismissStaleNotifications()
    }

    suspend fun countActiveNotifications(): Long {
        return articleRecords.countActiveNotifications()
    }

    fun countAll(
        status: ArticleStatus,
        query: String? = null,
        since: java.time.OffsetDateTime? = null,
        ignoreQuota: Boolean = false,
        wholeHistory: Boolean = false,
        priorities: List<String> = com.jocmp.capy.FeedPriority.FEED.inclusivePriorities,
    ) = articleRecords.countAll(
        status = status,
        query = query,
        since = since,
        ignoreQuota = ignoreQuota,
        wholeHistory = wholeHistory,
        priorities = priorities,
    )

    fun countAllBySavedSearch(status: ArticleStatus, wholeHistory: Boolean = false) =
        articleRecords.countAllBySavedSearch(status, wholeHistory = wholeHistory)

    /**
     * 0.5.52 (D8): the Articles badge. It used to take whatever the default priority was while the
     * list beside it spelled `priority IN ('main', 'important')` inside SQL, so the badge could
     * count a set the list never drew. Both ends now pass [FeedPriority.IMPORTANT]: the list in
     * ArticlePagerFactory.articleSource and the badge here.
     */
    fun countAllByStatus(
        status: ArticleStatus,
        priority: com.jocmp.capy.FeedPriority = com.jocmp.capy.FeedPriority.IMPORTANT,
    ): Flow<Long> {
        return articleRecords.byStatus.count(status = status, priority = priority)
            .asFlow()
            .mapToOne(Dispatchers.IO)
    }

    suspend fun dismissNotifications(ids: List<String>) {
        articleRecords.dismissNotifications(ids)
    }

    suspend fun import(
        inputStream: InputStream,
        onProgress: (ImportProgress) -> Unit
    ) {
        OPMLImporter(this).import(onProgress, inputStream)
    }

    suspend fun isFullContentEnabled(feedID: String): Boolean {
        return feedRecords.isFullContentEnabled(feedID = feedID)
    }

    suspend fun enableStickyContent(feedID: String) {
        feedRecords.updateStickyFullContent(enabled = true, feedID = feedID)
    }

    suspend fun toggleNotifications(feedID: String, enabled: Boolean) {
        feedRecords.enableNotifications(enabled = enabled, feedID = feedID)
    }

    suspend fun toggleAllFeedNotifications(enabled: Boolean) {
        feedRecords.toggleAllNotifications(enabled)
    }

    suspend fun expandFolder(folderName: String, expanded: Boolean) {
        folderRecords.expand(folderName, expanded)
    }

    suspend fun updateOpenInBrowser(feedID: String, enabled: Boolean) {
        feedRecords.updateOpenInBrowser(feedID, enabled)
    }

    suspend fun toggleFeedUnreadBadge(feedID: String, enabled: Boolean) {
        feedRecords.updateShowUnreadBadge(feedID, enabled)
    }

    suspend fun toggleAllFeedUnreadBadges(enabled: Boolean) {
        feedRecords.toggleAllShowUnreadBadge(enabled)
    }

    suspend fun toggleSavedSearchUnreadBadge(id: String, enabled: Boolean) {
        savedSearchRecords.updateShowUnreadBadge(id, enabled)
    }

    suspend fun toggleAllSavedSearchUnreadBadges(enabled: Boolean) {
        savedSearchRecords.toggleAllShowUnreadBadge(enabled)
    }

    suspend fun toggleAllUnreadBadges(enabled: Boolean) {
        toggleAllFeedUnreadBadges(enabled)
        toggleAllSavedSearchUnreadBadges(enabled)
    }

    suspend fun disableStickyContent(feedID: String) {
        feedRecords.updateStickyFullContent(enabled = false, feedID = feedID)
    }

    suspend fun clearAllArticles() {
        articleRecords.deleteAllArticles()
    }

    suspend fun clearStickyFullContent() {
        feedRecords.clearStickyFullContent()
    }

    suspend fun reloadFavicon(feedID: String) {
        findFeed(feedID)?.let { findFavicon(it) }
    }

    private suspend fun findFavicon(feed: Feed) {
        withIOContext {
            val siteURL = FaviconFinder.siteURL(feed) ?: return@withIOContext

            faviconFinder.find(siteURL)?.let {
                feedRecords.updateFavicon(feed.id, it)
            }
        }
    }

    val supportsMultiFolderFeeds: Boolean
        get() = source == Source.FEEDBIN || source == Source.LOCAL

    val faviconFinder
        get() = FaviconFinder(localHttpClient, faviconPolicy, userAgent, acceptLanguage)

    internal suspend fun asOPML(): String {
        var opml = ""

        feeds.first().forEach { feed ->
            opml += feed.asOPML(indentLevel = 2)
        }

        folders.first().forEach { folder ->
            opml += folder.asOPML(indentLevel = 2)
        }

        return opml
    }
}

private fun <T> missingFolderError() = Result.failure<T>(Throwable("Folder not found"))

private fun Feedbin.Companion.forAccount(path: URI, preferences: AccountPreferences) =
    create(client = FeedbinOkHttpClient.forAccount(path, preferences))

private fun AutoDelete.cutoffDate(): ZonedDateTime? {
    val now = nowUTC()

    return when (this) {
        AutoDelete.DISABLED -> null
        AutoDelete.WEEKLY -> now.minusWeeks(1)
        AutoDelete.EVERY_TWO_WEEKS -> now.minusWeeks(2)
        AutoDelete.EVERY_MONTH -> now.minusMonths(1)
        AutoDelete.EVERY_THREE_MONTHS -> now.minusMonths(3)
    }
}

/** Sidebar order key of a feed. Stored locally, so it must survive a re-sync: it uses the id. */
internal fun feedOrderKey(feedID: String) = "feed:$feedID"

/** Sidebar order key of a folder. Folders have no id, only a title. */
internal fun folderOrderKey(title: String) = "folder:$title"

/**
 * Feeds with a stored position first, in that order; the rest keep the alphabetical order they
 * had before the sidebar could be reordered.
 */
private fun List<Feed>.feedsOrderedBy(positions: Map<String, Long>): List<Feed> {
    if (positions.isEmpty()) return sortedByTitle()

    val (placed, rest) = partition { positions.containsKey(feedOrderKey(it.id)) }

    return placed.sortedBy { positions.getValue(feedOrderKey(it.id)) } + rest.sortedByTitle()
}

/** Folders with a stored position first, in that order; the rest by title. */
private fun List<Folder>.foldersOrderedBy(positions: Map<String, Long>): List<Folder> {
    if (positions.isEmpty()) return sortedByTitle()

    val (placed, rest) = partition { positions.containsKey(folderOrderKey(it.title)) }

    return placed.sortedBy { positions.getValue(folderOrderKey(it.title)) } + rest.sortedByTitle()
}
