package com.jocmp.capy.accounts.local

import com.jocmp.capy.AccountDelegate
import com.jocmp.capy.AccountPreferences
import com.jocmp.capy.ArticleFilter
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
import com.jocmp.rssparser.model.RssItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import java.net.UnknownHostException
import java.time.ZonedDateTime
import com.jocmp.feedfinder.parser.Feed as ParserFeed

internal class LocalAccountDelegate(
    private val database: Database,
    private val httpClient: OkHttpClient,
    private val feedFinder: FeedFinder = DefaultFeedFinder(httpClient),
    private val preferences: AccountPreferences,
    private val junkKeywords: List<String> = emptyList(),
) : AccountDelegate {
    private val feedRecords = FeedRecords(database)
    private val articleRecords = ArticleRecords(database)
    private val taggingRecords = TaggingRecords(database)
    private val enclosureRecords = EnclosureRecords(database)

    override suspend fun refresh(filter: ArticleFilter, cutoffDate: ZonedDateTime?): Result<Unit> {
        when (filter) {
            is ArticleFilter.Feeds -> refreshFeedFilter(filter, cutoffDate = cutoffDate)
            is ArticleFilter.Folders -> refreshFolderFilter(filter, cutoffDate = cutoffDate)
            else -> refreshArticleFilter(cutoffDate)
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

    private suspend fun refreshFeeds(feeds: List<Feed>, cutoffDate: ZonedDateTime?) {
        // The moment this pass began, taken once for every channel it covers and before the first
        // fetch: every article the pass brings arrives at or after it. The mark itself is committed
        // per channel only when the pass really brought that channel something (see
        // `commitRefreshPass`), so a pass that finds no news leaves the issue where it was.
        val passStartedAt = nowUTC().toInstant().toEpochMilli()

        val gate = Semaphore(MAX_CONCURRENT_FETCHES)
        coroutineScope {
            feeds.forEach { feed ->
                launch {
                    gate.withPermit {
                        refreshFeed(feed, cutoffDate = cutoffDate, passStartedAt = passStartedAt)
                    }
                }
            }
        }
    }

    private suspend fun refreshArticleFilter(cutoffDate: ZonedDateTime?) {
        val feeds = feedRecords.feeds().firstOrNull()?.filterNot { it.isReadLater } ?: return

        refreshFeeds(feeds, cutoffDate = cutoffDate)
    }

    private suspend fun refreshFolderFilter(
        filter: ArticleFilter.Folders,
        cutoffDate: ZonedDateTime?
    ) {
        val folder = feedRecords.findFolder(title = filter.folderTitle) ?: return

        refreshFeeds(folder.feeds, cutoffDate = cutoffDate)
    }

    private suspend fun refreshFeedFilter(
        filter: ArticleFilter.Feeds,
        cutoffDate: ZonedDateTime?
    ) {
        val feed = feedRecords.find(id = filter.feedID) ?: return

        refreshFeed(
            feed = feed,
            cutoffDate = cutoffDate,
            passStartedAt = nowUTC().toInstant().toEpochMilli(),
        )
    }

    /**
     * The pass mark of a channel: the moment the pass that covered it began, written only when the
     * pass really brought that channel at least one new article. A pass that came back with nothing
     * leaves the mark of the last pass that did bring something, so the issue the owner is reading
     * does not turn empty.
     */
    private fun markPass(feedIDs: List<String>, passStartedAt: Long) {
        articleRecords.commitRefreshPass(
            feedIDs = feedIDs,
            startedAtMillis = passStartedAt,
        )
    }

    private suspend fun refreshFeed(
        feed: Feed,
        cutoffDate: ZonedDateTime?,
        passStartedAt: Long,
    ) {
        try {
            val conditionalGet = feedRecords.findConditionalGet(feed.id)

            val result = feedFinder.fetch(
                url = feed.feedURL,
                conditionalGet = conditionalGet,
            ).getOrElse { throw it }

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

            // The pass mark of this channel, committed only when the pass really brought it at
            // least one new article: a fetch that returned the same items (their arrival stamp is
            // kept) or only items the filters dropped leaves the mark of the last productive pass.
            markPass(feedIDs = listOf(feed.id), passStartedAt = passStartedAt)

            feedRecords.updateConditionalGet(
                feedID = feed.id,
                conditionalGet = result.conditionalGet,
                refreshedAt = refreshedAt,
            )

            CapyLog.debug("refresh_feed_complete", mapOf("id" to feed.id))
        } catch (e: Throwable) {
            CapyLog.error("refresh", e)
        }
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
