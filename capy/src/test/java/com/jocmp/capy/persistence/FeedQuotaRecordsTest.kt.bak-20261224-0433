package com.jocmp.capy.persistence

import com.jocmp.capy.Article
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.Feed
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.ArticleFixture
import com.jocmp.capy.fixtures.FeedFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The per-feed daily quota: a rank per (feed, local publication date), starred articles outside it.
 */
class FeedQuotaRecordsTest {
    private lateinit var database: Database
    private lateinit var articleRecords: ArticleRecords
    private lateinit var quotaRecords: FeedQuotaRecords
    private lateinit var articleFixture: ArticleFixture

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("777")
        articleRecords = ArticleRecords(database)
        quotaRecords = FeedQuotaRecords(database)
        articleFixture = ArticleFixture(database)
    }

    @Test
    fun rank_keepsTheNewestArticlesOfTheDay() = runTest {
        val feed = createFeed(dailyQuota = 3)
        val articles = publish(feed = feed, daysAgo = 0, count = 5)

        quotaRecords.recompute()

        val visible = visibleIDs(feed)
        assertEquals(3, visible.size)
        assertEquals(articles.takeLast(3).map { it.id }.reversed(), visible)
        assertEquals(5, visibleIDs(feed, ignoreQuota = true).size)
        assertEquals(2, hiddenCount(feed))
    }

    @Test
    fun rank_starredArticlesDoNotUseUpTheQuota() = runTest {
        val feed = createFeed(dailyQuota = 2)
        val articles = publish(feed = feed, daysAgo = 0, count = 4)
        // The oldest article would be rank 4 — well beyond the quota.
        database.articlesQueries.markStarred(
            articleID = articles.first().id,
            starred = true,
            lastUnstarredAt = null,
        )

        quotaRecords.recompute()

        val visible = visibleIDs(feed)
        assertEquals(3, visible.size)
        assertTrue(articles.first().id in visible)
        assertEquals(1, hiddenCount(feed))
    }

    @Test
    fun rank_countsEachLocalPublicationDaySeparately() = runTest {
        val feed = createFeed(dailyQuota = 10)
        publish(feed = feed, daysAgo = 1, count = 3)
        publish(feed = feed, daysAgo = 0, count = 7)

        quotaRecords.recompute()

        assertEquals(10, visibleIDs(feed).size)
        assertEquals(0, hiddenCount(feed))

        quotaRecords.setQuota(feedID = feed.id, quota = 5)

        // Yesterday keeps its own count: 3 articles, all within a quota of 5; today is capped at 5.
        assertEquals(8, visibleIDs(feed).size)
        assertEquals(2, hiddenCount(feed))
    }

    @Test
    fun rank_usesTheLocalTimeZoneOffset() {
        val feed = createFeed(dailyQuota = 1)
        // 2024-03-10T23:30Z and 2024-03-11T00:30Z: different UTC days, same day at UTC+1.
        val older = articleFixture.create(
            feed = feed,
            publishedAt = 1_710_113_400L,
        )
        val newer = articleFixture.create(
            feed = feed,
            publishedAt = 1_710_117_000L,
        )
        recomputeAt(tzOffsetSeconds = 0)
        assertEquals(setOf(older.id, newer.id), visibleIDs(feed).toSet())

        recomputeAt(tzOffsetSeconds = 3_600)
        assertEquals(listOf(newer.id), visibleIDs(feed))
    }

    @Test
    fun resetQuotaRanks_clearsEveryRankOfEveryFeed() = runTest {
        val feed = createFeed(dailyQuota = 1)
        val articles = publish(feed = feed, daysAgo = 0, count = 4)

        quotaRecords.recompute()
        assertEquals(1, visibleIDs(feed).size)

        database.articlesQueries.resetQuotaRanks()

        // Every rank is gone, not only the ones inside a window: an article the last pass ranked
        // must not keep a stale rank. Until the next pass nothing of a feed with a quota is
        // ranked, and an unranked article is not shown.
        articles.forEach { article ->
            assertNull(
                database.articlesQueries.findBy(articleID = article.id).executeAsOne().quota_rank,
            )
        }
        assertEquals(0, visibleIDs(feed).size)
        assertEquals(4, hiddenCount(feed))
    }

    @Test
    fun feedWithoutQuota_hidesNothing() = runTest {
        val feed = createFeed(dailyQuota = 0)
        publish(feed = feed, daysAgo = 0, count = 6)

        quotaRecords.recompute()

        assertEquals(6, visibleIDs(feed).size)
        assertEquals(0, hiddenCount(feed))
    }

    @Test
    fun setQuota_acceptsAnyNumberUpTo999() = runTest {
        val feed = createFeed(dailyQuota = 0)
        publish(feed = feed, daysAgo = 0, count = 30)

        quotaRecords.setQuota(feedID = feed.id, quota = 25)

        assertEquals(25, visibleIDs(feed).size)
        assertEquals(5, hiddenCount(feed))
    }

    @Test
    fun setQuota_zeroClearsTheRanks() = runTest {
        val feed = createFeed(dailyQuota = 3)
        val articles = publish(feed = feed, daysAgo = 0, count = 5)

        quotaRecords.recompute()
        assertEquals(3, visibleIDs(feed).size)

        quotaRecords.setQuota(feedID = feed.id, quota = 0)

        articles.forEach { article ->
            assertNull(
                database.articlesQueries.findBy(articleID = article.id).executeAsOne().quota_rank,
            )
        }

        assertEquals(5, visibleIDs(feed).size)
        assertEquals(0, hiddenCount(feed))
    }

    @Test
    fun quotaIsPerFeed_andSumsUpInAFolder() = runTest {
        val capped = createFeed(dailyQuota = 2, folderTitle = "News")
        val open = createFeed(dailyQuota = 0, folderTitle = "News")
        publish(feed = capped, daysAgo = 0, count = 4)
        publish(feed = open, daysAgo = 0, count = 4)

        quotaRecords.recompute()

        assertEquals(2, visibleIDs(capped).size)
        assertEquals(4, visibleIDs(open).size)

        val folderFeedIDs = listOf(capped.id, open.id)
        val hidden = articleRecords
            .countQuotaHidden(ArticleFilter.Folders(folderTitle = "News", folderStatus = ArticleStatus.ALL))
            .first()

        assertEquals(2, hidden)
        assertEquals(6, folderCount(folderFeedIDs))
        assertEquals(8, folderCount(folderFeedIDs, ignoreQuota = true))
    }

    @Test
    fun quotaOfFive_holdsADayOfThirtyAndLeavesTheOtherDaysAlone() = runTest {
        val feed = createFeed(dailyQuota = 5)

        // Thirty articles over ten days, three a day: no day reaches the quota.
        (0L..9L).forEach { daysAgo -> publish(feed = feed, daysAgo = daysAgo, count = 3) }

        quotaRecords.recompute()

        assertEquals(30, visibleIDs(feed).size)
        assertEquals(0, hiddenCount(feed))
    }

    @Test
    fun quotaOfFive_keepsFiveOfThirtyArticlesPublishedTheSameDay() = runTest {
        val feed = createFeed(dailyQuota = 5)

        publish(feed = feed, daysAgo = 0, count = 30)

        quotaRecords.recompute()

        assertEquals(5, visibleIDs(feed).size)
        assertEquals(25, hiddenCount(feed))
    }

    @Test
    fun anArticleWithoutAPublicationDate_isRankedAndTakesASlot() = runTest {
        val feed = createFeed(dailyQuota = 5)
        // Yesterday is full, so a rank computed into that day would hide the undated article.
        publish(feed = feed, daysAgo = 1, count = 5)

        val undatedID = "undated-article"
        database.articlesQueries.create(
            id = undatedID,
            feed_id = feed.id,
            title = "No date",
            author = null,
            content_html = "<p>No date</p>",
            extracted_content_url = null,
            url = "https://example.com/undated",
            summary = "No date",
            image_url = null,
            published_at = null,
            enclosure_type = null,
            fetched_at = null,
        )
        database.articlesQueries.createStatus(
            article_id = undatedID,
            updated_at = 0L,
            read = true,
        )

        quotaRecords.recompute()

        // It counts as today's article: ranked number one of today, never unranked, so it takes a
        // slot instead of slipping past the quota as it did while it had no rank at all.
        assertEquals(
            1L,
            database.articlesQueries.findBy(articleID = undatedID).executeAsOne().quota_rank,
        )
        // Yesterday keeps its own five; today holds the undated article alone.
        assertEquals(6, folderCount(listOf(feed.id)))
    }

    @Test
    fun aStarredArticle_comesBackWithoutARecompute() = runTest {
        val feed = createFeed(dailyQuota = 1)
        val articles = publish(feed = feed, daysAgo = 0, count = 3)

        quotaRecords.recompute()
        assertEquals(1, visibleIDs(feed).size)

        // The oldest was pushed out of the quota. Starring it makes it visible at any quota, even
        // with the rank the last pass left on it.
        database.articlesQueries.markStarred(
            articleID = articles.first().id,
            starred = true,
            lastUnstarredAt = null,
        )

        val visible = visibleIDs(feed)
        assertEquals(2, visible.size)
        assertTrue(articles.first().id in visible)
        assertEquals(1, hiddenCount(feed))
    }

    @Test
    fun markingAnArticleRead_doesNotWidenTheListAndDropsTheBadge() = runTest {
        val feed = createFeed(dailyQuota = 2)
        val articles = publish(feed = feed, daysAgo = 0, count = 4, read = false)

        quotaRecords.recompute()

        val visibleBefore = visibleIDs(feed)
        assertEquals(2, visibleBefore.size)
        assertEquals(2, badge(feed))
        val shownBefore = visibleIDs(feed, ignoreQuota = true).size
        assertEquals(4, shownBefore)

        articleRecords.markAllRead(listOf(visibleBefore.first()))
        quotaRecords.recompute()

        assertEquals(2, visibleIDs(feed).size)
        assertEquals(1, badge(feed))
    }

    private suspend fun badge(feed: Feed): Long {
        return articleRecords
            .countAll(status = ArticleStatus.UNREAD)
            .first()[feed.id] ?: 0L
    }

    private fun folderCount(feedIDs: List<String>, ignoreQuota: Boolean = false): Long {
        return articleRecords.byFeed.count(
            feedIDs = feedIDs,
            status = ArticleStatus.ALL,
            query = null,
            since = OffsetDateTime.now(),
            priority = FeedPriority.CATEGORY,
            ignoreQuota = ignoreQuota,
        ).executeAsOne()
    }

    private fun recomputeAt(tzOffsetSeconds: Long) {
        database.transaction {
            database.articlesQueries.resetQuotaRanks()
            database.articlesQueries.updateQuotaRanks(tzOffsetSeconds = tzOffsetSeconds)
        }
    }

    private fun createFeed(dailyQuota: Int, folderTitle: String? = null): Feed {
        val feed = FeedFixture(database).create(
            folderNames = listOfNotNull(folderTitle),
        )
        database.feedsQueries.updateDailyQuota(feedID = feed.id, quota = dailyQuota.toLong())
        return feed
    }

    /** Publishes [count] articles at local noon of the day [daysAgo] days ago, oldest first. */
    private fun publish(
        feed: Feed,
        daysAgo: Long,
        count: Int,
        read: Boolean = true,
    ): List<Article> {
        val noon = LocalDate
            .now()
            .minusDays(daysAgo)
            .atTime(12, 0)
            .atZone(ZoneId.systemDefault())
            .toEpochSecond()

        return (1..count).map { index ->
            articleFixture.create(
                feed = feed,
                publishedAt = noon + index,
                read = read,
            )
        }
    }

    private fun visibleIDs(feed: Feed, ignoreQuota: Boolean = false): List<String> {
        return articleRecords
            .byFeed
            .all(
                feedIDs = listOf(feed.id),
                status = ArticleStatus.ALL,
                query = null,
                since = OffsetDateTime.now(),
                limit = 100,
                sortOrder = SortOrder.NEWEST_FIRST,
                offset = 0,
                priority = FeedPriority.FEED,
                ignoreQuota = ignoreQuota,
            )
            .executeAsList()
            .map { it.id }
    }

    private suspend fun hiddenCount(feed: Feed): Long {
        return articleRecords
            .countQuotaHidden(
                ArticleFilter.Feeds(feedID = feed.id, folderTitle = null, feedStatus = ArticleStatus.ALL)
            )
            .first()
    }
}
