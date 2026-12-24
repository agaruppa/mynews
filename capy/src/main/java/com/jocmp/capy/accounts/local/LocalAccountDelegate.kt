package com.jocmp.capy.accounts.local

import com.jocmp.capy.AccountDelegate
import com.jocmp.capy.AccountPreferences
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.persistence.FeedQuotaRecords
import com.jocmp.capy.quotaDayFor
import com.jocmp.capy.Feed
import com.jocmp.capy.accounts.AddFeedResult
import com.jocmp.capy.accounts.FeedOption
import com.jocmp.capy.common.ContentFormatter
import com.jocmp.capy.common.TimeHelpers.nowUTC
import com.jocmp.capy.common.TimeHelpers.published
import com.jocmp.capy.cleanup.IncomingFilter
import com.jocmp.capy.cleanup.IncomingFilterSettings
import com.jocmp.capy.cleanup.TitleNormalizer
import com.jocmp.capy.common.transactionWithErrorHandling
import com.jocmp.capy.db.Database
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.persistence.EnclosureRecords
import com.jocmp.capy.persistence.FeedRecords
import com.jocmp.capy.persistence.TaggingRecords
import com.jocmp.feedfinder.DefaultFeedFinder
import com.jocmp.feedfinder.FeedFinder
import com.jocmp.rssparser.model.ConditionalGetInfo
import com.jocmp.rssparser.model.RssChannelResult
import com.jocmp.rssparser.model.RssItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.util.Collections
import com.jocmp.feedfinder.parser.Feed as ParserFeed

internal class LocalAccountDelegate(
    private val database: Database,
    private val httpClient: OkHttpClient,
    private val feedFinder: FeedFinder = DefaultFeedFinder(httpClient),
    private val preferences: AccountPreferences,
    private val junkKeywords: List<String> = emptyList(),
    /**
     * 0.5.50: the ceiling on one channel inside a pass, in milliseconds. A test hands in a short
     * one to see a channel cut off without waiting eight seconds.
     */
    private val channelTimeoutMillis: Long = CHANNEL_TIMEOUT_MILLIS,
    /**
     * 0.5.50: where the pass mark is written. The default is the real write; a test hands in a
     * counter to see that a pass over many channels writes the mark once, not once per channel.
     */
    private val commitPass: (feedIDs: List<String>, startedAtMillis: Long) -> Unit = { feedIDs, at ->
        ArticleRecords(database).commitRefreshPass(feedIDs = feedIDs, startedAtMillis = at)
    },
) : AccountDelegate {
    private val feedRecords = FeedRecords(database)
    private val articleRecords = ArticleRecords(database)
    private val taggingRecords = TaggingRecords(database)
    private val enclosureRecords = EnclosureRecords(database)

    override suspend fun refresh(
        filter: ArticleFilter,
        cutoffDate: ZonedDateTime?,
        onProgress: () -> Unit,
    ): Result<Unit> {
        when (filter) {
            is ArticleFilter.Feeds -> refreshFeedFilter(filter, cutoffDate = cutoffDate)
            is ArticleFilter.Folders -> refreshFolderFilter(
                filter,
                cutoffDate = cutoffDate,
                onProgress = onProgress,
            )
            else -> refreshArticleFilter(cutoffDate, onProgress = onProgress)
        }
        preferences.touchLastRefreshedAt()

        return Result.success(Unit)
    }

    override suspend fun addFeed(
        url: String,
        title: String?,
        folderTitles: List<String>?
    ): AddFeedResult {
        try {
            val response = feedFinder.find(url = url)

            val feeds = response.getOrDefault(emptyList())

            if (feeds.isEmpty()) {
                val exception = response.exceptionOrNull()
                CapyLog.warn(
                    tag("find"),
                    data = mapOf(
                        "error_type" to exception?.javaClass.toString(),
                        "error_message" to exception?.message,
                        "feed_url" to url
                    )
                )

                if (exception != null && exception is UnknownHostException) {
                    return AddFeedResult.connectionError()
                }

                return AddFeedResult.feedNotFound()
            }

            if (feeds.size > 1) {
                val choices = feeds.map {
                    FeedOption(feedURL = it.feedURL.toString(), title = it.name)
                }

                return AddFeedResult.MultipleChoices(choices)
            } else {
                val resultFeed = feeds.first()
                upsertFeed(resultFeed, title = title)

                val feed = feedRecords.find(id = resultFeed.feedURL.toString())

                return if (feed != null) {
                    upsertFolders(feed, folderTitles)
                    saveArticles(resultFeed.items, cutoffDate = null, feed = feed)

                    AddFeedResult.Success(feed)
                } else {
                    AddFeedResult.saveFailure()
                }
            }
        } catch (e: UnknownHostException) {
            CapyLog.error(tag("find"), e)
            return AddFeedResult.networkError()
        }
    }

    override suspend fun updateFeed(
        feed: Feed,
        title: String,
        folderTitles: List<String>,
    ): Result<Feed> {
        feedRecords.update(
            feedID = feed.id,
            title = title,
        )

        val taggingIDsToDelete = taggingRecords.findFeedTaggingsToDelete(
            feed = feed,
            excludedTaggingNames = folderTitles
        )

        upsertFolders(feed, folderTitles = folderTitles)

        taggingRecords.deleteTaggings(taggingIDsToDelete)

        val updatedFeed =
            feedRecords.find(feed.id) ?: return Result.failure(Throwable("Feed not found"))

        return Result.success(updatedFeed)
    }

    override suspend fun updateFolder(oldTitle: String, newTitle: String): Result<Unit> {
        // no-op
        return Result.success(Unit)
    }

    override suspend fun createPage(url: String): Result<Unit> {
        throw UnsupportedOperationException()
    }


    override suspend fun deletePage(articleID: String): Result<Unit> {
        database.articlesQueries.deletePageByID(articleID)
        return Result.success(Unit)
    }

    override suspend fun addStar(articleIDs: List<String>): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun removeStar(articleIDs: List<String>): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun addSavedSearch(articleID: String, savedSearchID: String): Result<Unit> {
        return Result.failure(UnsupportedOperationException("Labels not supported"))
    }

    override suspend fun removeSavedSearch(articleID: String, savedSearchID: String): Result<Unit> {
        return Result.failure(UnsupportedOperationException("Labels not supported"))
    }

    override suspend fun createSavedSearch(name: String): Result<String> {
        return Result.failure(UnsupportedOperationException("Labels not supported"))
    }

    override suspend fun markRead(articleIDs: List<String>): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun markUnread(articleIDs: List<String>): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun removeFeed(feed: Feed): Result<Unit> {
        val ids = taggingRecords.findFeedTaggingsToDelete(feed = feed)
        taggingRecords.deleteTaggings(ids)

        return Result.success(Unit)
    }

    override suspend fun removeFolder(folderTitle: String): Result<Unit> {
        // no-op
        return Result.success(Unit)
    }

    private suspend fun refreshFeeds(
        feeds: List<Feed>,
        cutoffDate: ZonedDateTime?,
        onProgress: () -> Unit = {},
    ) {
        // The moment this pass began, taken once for every channel it covers and before the first
        // fetch: every article the pass brings arrives at or after it. The mark itself is committed
        // for the whole pass in one call at the end (see `commitRefreshPass`), so a pass that finds
        // no news leaves the issue where it was.
        val passStartedAt = nowUTC().toInstant().toEpochMilli()

        val gate = Semaphore(MAX_CONCURRENT_FETCHES)
        // 0.5.50: the channels this pass covers. The mark is committed once, after the last channel
        // has answered, instead of once per channel: `commitRefreshPass` asks the articles table
        // which channels really brought something (`feedsArrivedSince`), and asking that 56 times
        // for the same pass was a full scan of the articles table per channel.
        val coveredFeedIDs = Collections.synchronizedList(mutableListOf<String>())
        // 0.5.50: "the list may re-read itself now" — at most once every second and a half, so a
        // pass over 56 channels does not restart the pager 56 times.
        val progress = RefreshProgressThrottle()

        coroutineScope {
            feeds.forEach { feed ->
                launch {
                    gate.withPermit {
                        coveredFeedIDs.add(feed.id)

                        refreshFeedWithDeadline(feed = feed, cutoffDate = cutoffDate)

                        // Even a channel that timed out may have stored what it parsed before the
                        // deadline; the list re-reads the database, not the fetch result, so it
                        // shows whatever is there.
                        if (progress.shouldNotify()) {
                            onProgress()
                        }
                    }
                }
            }
        }

        // One write for the whole pass. `commitRefreshPass` keeps the mark of the channels the pass
        // brought nothing to (see `arrivedFeedIDsSince`), so passing every covered channel is the
        // same as passing the productive ones — and it costs one query instead of one per channel.
        markPass(feedIDs = coveredFeedIDs.toList(), passStartedAt = passStartedAt)
    }

    private suspend fun refreshArticleFilter(
        cutoffDate: ZonedDateTime?,
        onProgress: () -> Unit = {},
    ) {
        val feeds = feedRecords.feeds().firstOrNull()?.filterNot { it.isReadLater } ?: return

        refreshFeeds(feeds, cutoffDate = cutoffDate, onProgress = onProgress)
    }

    private suspend fun refreshFolderFilter(
        filter: ArticleFilter.Folders,
        cutoffDate: ZonedDateTime?,
        onProgress: () -> Unit = {},
    ) {
        val folder = feedRecords.findFolder(title = filter.folderTitle) ?: return

        refreshFeeds(folder.feeds, cutoffDate = cutoffDate, onProgress = onProgress)
    }

    private suspend fun refreshFeedFilter(
        filter: ArticleFilter.Feeds,
        cutoffDate: ZonedDateTime?,
    ) {
        val feed = feedRecords.find(id = filter.feedID) ?: return

        val passStartedAt = nowUTC().toInstant().toEpochMilli()

        try {
            refreshFeedWithDeadline(feed = feed, cutoffDate = cutoffDate)
        } finally {
            markPass(feedIDs = listOf(feed.id), passStartedAt = passStartedAt)
        }
    }

    /**
     * The pass mark of a channel: the moment the pass that covered it began, written only when the
     * pass really brought that channel at least one new article. A pass that came back with nothing
     * leaves the mark of the last pass that did bring something, so the issue the owner is reading
     * does not turn empty.
     */
    private fun markPass(feedIDs: List<String>, passStartedAt: Long) {
        commitPass(feedIDs, passStartedAt)
    }

    /**
     * 0.5.50: one channel, with a deadline. A channel that has not answered in
     * [channelTimeoutMillis] is cut off and the pass moves on; nothing is written for it, so its
     * conditional GET stays where it was and the next pass fetches it in full.
     *
     * The deadline is measured on [Dispatchers.IO] on purpose: the fetch and the conditional-GET
     * read switch dispatchers anyway, and a deadline taken on the caller's dispatcher would fire
     * the moment such a switch suspends — under a test scheduler that means the first database
     * read, not the network.
     */
    private suspend fun refreshFeedWithDeadline(
        feed: Feed,
        cutoffDate: ZonedDateTime?,
    ) {
        val outcome = withContext(Dispatchers.IO) {
            withTimeoutOrNull(channelTimeoutMillis) {
                refreshFeed(feed = feed, cutoffDate = cutoffDate)
            }
        }

        if (outcome == null) {
            CapyLog.warn(
                "refresh_feed_timeout",
                mapOf("id" to feed.id, "timeout_ms" to channelTimeoutMillis.toString())
            )
        }
    }

    private suspend fun refreshFeed(
        feed: Feed,
        cutoffDate: ZonedDateTime?,
    ) {
        try {
            val conditionalGet = feedRecords.findConditionalGet(feed.id)

            val result = fetchFeed(feed = feed, conditionalGet = conditionalGet)
                .getOrElse { throw it }

            val refreshedAt = nowUTC().toEpochSecond()
            val channel = result.channel

            if (channel == null) {
                feedRecords.updateConditionalGet(
                    feedID = feed.id,
                    conditionalGet = conditionalGet,
                    refreshedAt = refreshedAt,
                )
                CapyLog.debug("refresh_feed_skip", mapOf("id" to feed.id))
                return
            }

            val itunesImageURL = channel.itunesChannelData?.image

            if (itunesImageURL != null) {
                database.feedsQueries.updateItunesImage(
                    itunesImageURL = itunesImageURL,
                    feedID = feed.id,
                )
            }

            saveArticles(channel.items, cutoffDate = cutoffDate, feed = feed)

            feedRecords.updateConditionalGet(
                feedID = feed.id,
                conditionalGet = result.conditionalGet,
                refreshedAt = refreshedAt,
            )

            CapyLog.debug("refresh_feed_complete", mapOf("id" to feed.id))
        } catch (e: CancellationException) {
            // 0.5.50: the channel deadline (`withTimeoutOrNull`) and a cancelled pass must reach the
            // caller — `DefaultFeedFinder.fetch` catches Throwable and hands the cancellation back
            // as a failed Result, so without this rethrow a timed-out channel looked like a feed
            // that answered with nothing.
            throw e
        } catch (e: Throwable) {
            CapyLog.error("refresh", e)
        }
    }

    /**
     * 0.5.50: one fetch, with one more try when the name could not be resolved. The ten
     * `UnknownHostException`s a pass reported were a name resolver waking up or a radio coming
     * back from sleep — the same channel answered a moment later, and the retry saves it a whole
     * pass. Anything else (a 404, a broken feed, a cancellation) is not retried.
     */
    private suspend fun fetchFeed(
        feed: Feed,
        conditionalGet: ConditionalGetInfo,
    ): Result<RssChannelResult> {
        val first = feedFinder.fetch(url = feed.feedURL, conditionalGet = conditionalGet)

        if (first.exceptionOrNull() !is UnknownHostException) {
            return first
        }

        CapyLog.debug("refresh_feed_retry", mapOf("id" to feed.id, "reason" to "unknown_host"))

        delay(UNKNOWN_HOST_RETRY_DELAY_MILLIS)

        return feedFinder.fetch(url = feed.feedURL, conditionalGet = conditionalGet)
    }

    private fun saveArticles(
        items: List<RssItem>,
        feed: Feed,
        cutoffDate: ZonedDateTime?,
        updatedAt: ZonedDateTime = nowUTC()
    ) {
        val filters = filterKeywords()
        val cleaner = IncomingFilterSettings.from(preferences)
        val now = updatedAt.toEpochSecond()
        // Arrival stamp of the whole batch: every article saved by this refresh gets the same
        // value, which is what the journal issue is cut by (see `journalCurrentBatch`).
        val fetchedAt = updatedAt.toInstant().toEpochMilli()

        val rows = items.map { item ->
            IncomingRow(
                parsedItem = ParsedItem(item, siteURL = feed.siteURL),
                item = item,
                publishedAt = published(item.pubDate, fallback = updatedAt).toEpochSecond(),
            )
        }

        val ageCutoff = if (cleaner.maxAgeDays > 0) {
            now - cleaner.maxAgeDays * SECONDS_PER_DAY
        } else {
            0L
        }

        val titlesCutoff = if (ageCutoff > 0L) {
            ageCutoff
        } else {
            now - IncomingFilterSettings.DEFAULT_LOOKBACK_DAYS * SECONDS_PER_DAY
        }

        val knownTitles = if (cleaner.enabled) {
            database.articlesQueries
                .titlesSince(feedID = feed.id, publishedSince = titlesCutoff)
                .executeAsList()
                .map { TitleNormalizer.normalize(it.title.orEmpty()) }
                .toMutableSet()
        } else {
            mutableSetOf()
        }

        database.transactionWithErrorHandling {
            var candidates = rows

            if (cleaner.enabled) {
                candidates = IncomingFilter.dropOlderThan(
                    items = candidates,
                    cutoffEpochSec = ageCutoff,
                    publishedAt = { it.publishedAt },
                )
                candidates = IncomingFilter.dedupeByTitle(
                    items = candidates,
                    knownTitles = knownTitles,
                    title = { it.parsedItem.title },
                )
                candidates = IncomingFilter.capPerSync(
                    items = candidates,
                    max = cleaner.maxPerSync,
                )
            }

            // 0.5.51: the quota buckets this batch lands in — one channel, the days of the
            // articles it stores — are ranked inside this same transaction, so a new
            // article is visible the moment it is stored, not at the end of the pass.
            val quotaBuckets = mutableMapOf<String, MutableSet<Long>>()

            candidates.forEach { row ->
                val parsedItem = row.parsedItem
                val item = row.item
                val publishedAt = row.publishedAt
                val title = if (cleaner.enabled) {
                    IncomingFilter.truncateTitle(parsedItem.title, cleaner.titleMaxLength)
                } else {
                    parsedItem.title
                }

                val withinCutoff = cutoffDate == null || publishedAt > cutoffDate.toEpochSecond()
                val blocked = containsFilteredText(title, parsedItem, filters)

                if (parsedItem.id != null && withinCutoff && !blocked) {
                    val enclosureType = parsedItem.enclosures.firstOrNull()?.type

                    val quotaDay = quotaDayFor(publishedAt = publishedAt)
                    quotaBuckets.getOrPut(feed.id) { mutableSetOf() }.add(quotaDay)

                    database.articlesQueries.create(
                        id = parsedItem.id,
                        feed_id = feed.id,
                        title = title,
                        author = item.author,
                        content_html = parsedItem.contentHTML,
                        url = parsedItem.url,
                        summary = item.summary,
                        extracted_content_url = null,
                        image_url = parsedItem.imageURL,
                        published_at = publishedAt,
                        fetched_at = fetchedAt,
                        enclosure_type = enclosureType,
                        quota_day = quotaDay,
                    )

                    articleRecords.createStatus(
                        articleID = parsedItem.id,
                        updatedAt = updatedAt,
                        read = false
                    )

                    parsedItem.enclosures.forEach {
                        enclosureRecords.create(
                            url = it.url.toString(),
                            type = it.type,
                            articleID = parsedItem.id,
                            itunesDurationSeconds = it.itunesDurationSeconds?.toString(),
                            itunesImage = it.itunesImage,
                        )
                    }
                }
            }

            FeedQuotaRecords(database).recomputeInsertedBuckets(quotaBuckets)
        }
    }

    private fun filterKeywords(): Set<String> {
        val own = preferences.filterKeywords.get()
        val junk = if (preferences.cleanerDefaultKeywords.get()) junkKeywords else emptyList()

        return own + junk
    }

    private fun containsFilteredText(
        title: String,
        parsedItem: ParsedItem,
        filters: Set<String>
    ): Boolean {
        return filters.any { keyword ->
            title.contains(keyword, ignoreCase = true) ||
                    parsedItem.summary.orEmpty().contains(keyword, ignoreCase = true) ||
                    parsedItem.contentHTML.orEmpty().contains(keyword, ignoreCase = true)
        }
    }

    private fun upsertFeed(
        feed: ParserFeed,
        title: String?,
    ) {
        val feedURL = feed.feedURL.toString()

        val feedTitle = if (title.isNullOrBlank()) {
            feed.name
        } else {
            title
        }

        database.feedsQueries.upsert(
            id = feedURL,
            subscription_id = feedURL,
            title = feedTitle,
            feed_url = feedURL,
            site_url = feed.siteURL?.toString(),
            favicon_url = feed.faviconURL?.toString(),
            priority = null,
            itunes_image_url = feed.itunesImageURL,
            read_later = false,
        )
    }

    private fun upsertFolders(feed: Feed, folderTitles: List<String>?) {
        folderTitles ?: return

        database.transactionWithErrorHandling {
            folderTitles.forEach { folderTitle ->
                taggingRecords.upsert(
                    id = "${feed.id}:$folderTitle",
                    feedID = feed.id,
                    name = folderTitle
                )
            }
        }
    }

    companion object {
        private fun tag(path: String) = "$TAG.$path"

        private const val TAG = "local"

        private const val MAX_CONCURRENT_FETCHES = 8

        private const val SECONDS_PER_DAY = 86_400L
    }
}

/**
 * 0.5.50: the ceiling on one channel inside a pass. A pass over 56 channels used to wait for the
 * slowest one before the list re-read itself; a channel that has not answered in eight seconds is
 * left to the next pass — nothing is written for it (its conditional GET stays where it was, so
 * the next pass fetches it in full) and the pass moves on.
 */
internal const val CHANNEL_TIMEOUT_MILLIS = 8_000L

/** 0.5.50: how long a pass waits before trying a channel whose name did not resolve again. */
internal const val UNKNOWN_HOST_RETRY_DELAY_MILLIS = 300L

/** 0.5.50: at most one "the list may re-read itself" per this many milliseconds. */
internal const val REFRESH_PROGRESS_THROTTLE_MILLIS = 1_500L

/**
 * 0.5.50: the throttle on the progress callback of a pass. The first channel that answers lets the
 * list re-read itself at once, the following ones are let through only when a second and a half has
 * passed since the last time — 56 channels answering in four seconds re-read the list three times
 * instead of 56.
 *
 * The clock is injectable so a test can move it without waiting.
 */
internal class RefreshProgressThrottle(
    private val intervalMillis: Long = REFRESH_PROGRESS_THROTTLE_MILLIS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private var lastAt: Long? = null

    /** @return true when the caller may notify now; the first call always may. */
    fun shouldNotify(): Boolean = synchronized(this) {
        val now = clock()
        val last = lastAt

        if (last != null && now - last < intervalMillis) {
            return false
        }

        lastAt = now

        true
    }
}

internal val RssItem.contentHTML: String?
    get() {
        val currentContent = content.orEmpty().ifBlank {
            description.orEmpty()
        }

        if (currentContent.isBlank()) {
            return null
        }

        return currentContent
    }

internal val RssItem.summary: String?
    get() = description?.let {
        if (it.isBlank()) {
            return null
        }

        return ContentFormatter.summary(it)
    }

private data class IncomingRow(
    val parsedItem: ParsedItem,
    val item: RssItem,
    val publishedAt: Long,
)
