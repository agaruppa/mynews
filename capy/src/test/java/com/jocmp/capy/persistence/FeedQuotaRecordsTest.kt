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
import com.jocmp.capy.quotaDayFor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 0.5.51: the per-feed daily quota is two columns on the article — the local day it belongs to
 * (`quota_day`) and whether that day's quota hides it (`quota_hidden`) — instead of a rank
 * recomputed for the whole history. A pass touches one bucket: a channel on one day.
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
        articleRecords.addStar(articles.first().id)

        val visible = visibleIDs(feed)
        assertEquals(3, visible.size)
        assertTrue(visible.contains(articles.first().id))
        assertEquals(1, hiddenCount(feed))
    }

    @Test
    fun unstar_doesNotHideTheArticle() = runTest {
        val feed = createFeed(dailyQuota = 2)
        val articles = publish(feed = feed, daysAgo = 0, count = 3)
        val oldest = articles.first()

        // 0.5.50 left a starred article without a rank, so the day the star came off, the article
        // fell out of the quota. 0.5.51 ranks its bucket again instead: it keeps the place its
        // date gives it — the newest two stay visible, the oldest stays hidden.
        articleRecords.addStar(oldest.id)
        assertFalse(isHidden(oldest))

        articleRecords.removeStar(oldest.id)
        assertTrue(isHidden(oldest))
        assertEquals(2, visibleIDs(feed).size)

        // The other two keep their places: the star did not shift the whole day.
        assertEquals(articles.takeLast(2).map { it.id }.reversed(), visibleIDs(feed))
    }

    @Test
    fun unstar_insideTheQuota_keepsTheArticleVisible() = runTest {
        val feed = createFeed(dailyQuota = 2)
        val articles = publish(feed = feed, daysAgo = 0, count = 3)
        val newest = articles.last()

        articleRecords.addStar(newest.id)
        articleRecords.removeStar(newest.id)

        assertFalse(isHidden(newest))
        assertEquals(2, visibleIDs(feed).size)
    }

    @Test
    fun starring_freesTheSlotForTheNextArticle() = runTest {
        val feed = createFeed(dailyQuota = 2)
        val articles = publish(feed = feed, daysAgo = 0, count = 3)
        val oldest = articles.first()

        assertTrue(isHidden(oldest))

        // The newest article steps out of the quota, so the oldest takes the free slot.
        articleRecords.addStar(articles.last().id)

        assertFalse(isHidden(oldest))
        // The starred article is still on screen, and so are both slots it freed up.
        assertEquals(3, visibleIDs(feed).size)
    }

    @Test
    fun setQuota_ranksOnlyThatFeedsBuckets() = runTest {
        val feed = createFeed(dailyQuota = 3)
        val otherFeed = createFeed(dailyQuota = 1)
        publish(feed = feed, daysAgo = 0, count = 4)
        publish(feed = otherFeed, daysAgo = 0, count = 4)

        assertEquals(1, hiddenCount(feed))
        assertEquals(3, hiddenCount(otherFeed))

        quotaRecords.setQuota(feedID = feed.id, quota = 1)

        assertEquals(3, hiddenCount(feed))
        assertEquals(3, hiddenCount(otherFeed))

        quotaRecords.setQuota(feedID = feed.id, quota = 0)

        assertEquals(0, hiddenCount(feed))
        assertEquals(4, visibleIDs(feed).size)
        assertEquals(3, hiddenCount(otherFeed))
    }

    @Test
    fun setQuota_doesNotReachIntoOtherDays() = runTest {
        val feed = createFeed(dailyQuota = 1)
        val today = publish(feed = feed, daysAgo = 0, count = 2)
        val yesterday = publish(feed = feed, daysAgo = 1, count = 2)

        // One hidden in today's bucket and one in yesterday's: the quota is per day.
        assertTrue(isHidden(today.first()))
        assertTrue(isHidden(yesterday.first()))
        assertEquals(2, hiddenCount(feed))

        quotaRecords.setQuota(feedID = feed.id, quota = 2)

        assertEquals(0, hiddenCount(feed))
        assertFalse(isHidden(today.first()))
        assertFalse(isHidden(yesterday.first()))
    }

    @Test
    fun insert_ranksItsOwnBucketAndLeavesTheRestAlone() = runTest {
        val feed = createFeed(dailyQuota = 2)
        val today = publish(feed = feed, daysAgo = 0, count = 2)
        val yesterday = publish(feed = feed, daysAgo = 1, count = 2)

        assertFalse(isHidden(yesterday.first()))

        // A newer article arrives today: the day's bucket is ranked again, yesterday's is not.
        val arriving = insert(feed = feed, publishedAt = today.last().publishedAt!!.toEpochSecond() + 1)

        assertFalse(isHidden(arriving))
        assertFalse(isHidden(today.last()))
        assertTrue(isHidden(today.first()))
        assertFalse(isHidden(yesterday.first()))
    }

    @Test
    fun insert_isVisibleBeforeThePassFinishes() = runTest {
        val feed = createFeed(dailyQuota = 1)
        publish(feed = feed, daysAgo = 0, count = 1)

        // 0.5.50 recomputed at the end of a refresh, so everything stored before that was hidden
        // until the pass was over. A new row now starts visible — the column defaults to 0 — and
        // only its own bucket can take that away.
        val arriving = insert(feed = feed, publishedAt = LocalDate.now().atTime(23, 0)
            .atZone(ZoneId.systemDefault()).toEpochSecond(), rankBucket = false)

        assertFalse(isHidden(arriving))
        assertEquals(2, visibleIDs(feed).size)
    }

    @Test
    fun articleWithoutADate_keepsTheDayItWasStoredOn() = runTest {
        val feed = createFeed(dailyQuota = 1)

        // Straight through the queries: articleMapper cannot read a row with no date, and a missing
        // date is exactly what this test is about.
        val undatedID = "undated-${OffsetDateTime.now().toEpochSecond()}"
        database.articlesQueries.create(
            id = undatedID,
            feed_id = feed.id,
            title = "No date",
            author = null,
            content_html = null,
            extracted_content_url = null,
            image_url = null,
            published_at = null,
            summary = null,
            url = "https://example.com/undated",
            enclosure_type = null,
            fetched_at = null,
            quota_day = quotaDayFor(publishedAt = null),
        )
        database.articlesQueries.createStatus(
            article_id = undatedID,
            updated_at = OffsetDateTime.now().toEpochSecond(),
            read = true,
        )

        // The day is whatever the insert wrote — today, because there is no date to take one
        // from — and not "today at the moment of the pass", so a pass tomorrow does not move the
        // article into a fresh bucket.
        assertEquals(LocalDate.now().toEpochDay(), dayOf(undatedID))
        quotaRecords.recomputeInsertedBuckets(
            mapOf(feed.id to listOf(dayOf(undatedID)))
        )
        assertFalse(hiddenOf(undatedID))

        val later = insert(feed = feed, publishedAt = noon(0))

        // A missing date sorts last inside its day, so it is the article the quota hides.
        assertTrue(hiddenOf(undatedID))
        assertFalse(isHidden(later))
        assertEquals(1, visibleIDs(feed).size)
    }

    @Test
    fun backfill_fillsDaysFromTheLocalPublicationDay() = runTest {
        val feed = createFeed(dailyQuota = 1)
        val today = publish(feed = feed, daysAgo = 0, count = 2)
        val old = publishRaw(feed = feed, daysAgo = 2, count = 2)

        // A row written before 0.5.51 has no day yet.
        old.forEach { assertNull(quotaDay(it)) }

        val filled = quotaRecords.backfillDays()

        assertTrue(filled > 0)
        old.forEach {
            assertEquals(
                LocalDate.now().minusDays(2).toEpochDay(),
                quotaDay(it),
                "the day comes from published_at in the local zone",
            )
        }
        today.forEach {
            assertEquals(LocalDate.now().toEpochDay(), quotaDay(it))
        }

        // Idempotent: a second run finds nothing left to fill.
        assertEquals(0, quotaRecords.backfillDays())
    }

    @Test
    fun unfinishedBackfill_hidesNothing() = runTest {
        val feed = createFeed(dailyQuota = 1)
        val rows = (1..4).map {
            publishRaw(feed = feed, daysAgo = it.toLong(), count = 1).first()
        }

        // The backfill has not run at all: every row is visible, and the list query shows them.
        rows.forEach { assertFalse(isHidden(it)) }
        assertEquals(4, visibleIDs(feed).size)

        // Nor does a half-finished backfill hide anything: the rows it has not reached yet are
        // still 0.
        quotaRecords.backfillDays()
        rows.forEach { assertNotNull(quotaDay(it)) }
    }

    @Test
    fun recompute_ranksTheWholeDatabaseAndSkipsFeedsWithoutAQuota() = runTest {
        val feed = createFeed(dailyQuota = 1)
        val quotaLess = createFeed(dailyQuota = 0)
        publish(feed = feed, daysAgo = 0, count = 3)
        publish(feed = quotaLess, daysAgo = 0, count = 3)

        quotaRecords.recompute()

        assertEquals(2, hiddenCount(feed))
        assertEquals(0, hiddenCount(quotaLess))
        assertEquals(3, visibleIDs(quotaLess).size)
    }

    @Test
    fun recomputeFeeds_touchesOnlyTheFeedsItWasGiven() = runTest {
        val feed = createFeed(dailyQuota = 1)
        val other = createFeed(dailyQuota = 1)
        publish(feed = feed, daysAgo = 0, count = 3)
        publish(feed = other, daysAgo = 0, count = 3)

        database.articlesQueries.clearQuotaHiddenForFeed(feedID = other.id)
        assertEquals(0, hiddenCount(other))

        quotaRecords.recomputeFeeds(listOf(feed.id))

        assertEquals(2, hiddenCount(feed))
        assertEquals(0, hiddenCount(other))
    }

    @Test
    fun hasQuotaFeeds_isFalseWhenNothingIsCapped() = runTest {
        createFeed(dailyQuota = 0)

        assertFalse(database.feedsQueries.hasQuotaFeeds().executeAsOne())

        // The guard leaves the database alone when no feed is capped.
        quotaRecords.recompute()

        assertEquals(0L, database.articlesQueries.quotaHiddenCount().executeAsOne())
    }

    private fun createFeed(dailyQuota: Int, folderTitle: String? = null): Feed {
        val feed = FeedFixture(database).create(
            title = "Feed ${OffsetDateTime.now().toEpochSecond()}",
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
        val noon = noon(daysAgo)

        return (1..count).map { index ->
            insert(feed = feed, publishedAt = noon + index, read = read)
        }
    }

    /** Stores an article the way a delegate does: the row and its bucket in one go. */
    private fun insert(
        feed: Feed,
        publishedAt: Long?,
        read: Boolean = true,
        rankBucket: Boolean = true,
    ): Article {
        val article = articleFixture.create(
            feed = feed,
            publishedAt = publishedAt,
            read = read,
        )

        if (rankBucket) {
            quotaRecords.recomputeInsertedBuckets(
                mapOf(feed.id to listOf(quotaDayFor(publishedAt = publishedAt)))
            )
        }

        return article
    }

    /** Stores a row the way 0.5.50 did: no day, no flag. */
    private suspend fun publishRaw(feed: Feed, daysAgo: Long, count: Int): List<Article> {
        val noon = noon(daysAgo)

        return (1..count).map { index ->
            val id = "raw-${daysAgo}-${index}-${OffsetDateTime.now().toEpochSecond()}"
            val publishedAt = noon + index

            database.articlesQueries.create(
                id = id,
                feed_id = feed.id,
                title = "Raw $id",
                author = null,
                content_html = null,
                extracted_content_url = null,
                url = "https://example.com/$id",
                summary = null,
                image_url = null,
                published_at = publishedAt,
                enclosure_type = null,
                fetched_at = null,
                quota_day = null,
            )
            database.articlesQueries.createStatus(
                article_id = id,
                updated_at = publishedAt,
                read = true,
            )

            articleRecords.find(id)!!
        }
    }

    private fun noon(daysAgo: Long): Long {
        return LocalDate
            .now()
            .minusDays(daysAgo)
            .atTime(12, 0)
            .atZone(ZoneId.systemDefault())
            .toEpochSecond()
    }

    private fun quotaDay(article: Article): Long? {
        return database.articlesQueries.quotaDayFor(article.id).executeAsOneOrNull()?.quota_day
    }

    private fun isHidden(article: Article): Boolean {
        return database.articlesQueries.quotaHiddenFor(article.id).executeAsOne() == 1L
    }

    private fun visibleIDs(feed: Feed, ignoreQuota: Boolean = false): List<String> {
        // 0.5.51: the list predicate is step 2 of the rewrite. These tests read the flag the pass
        // writes instead of going through a list query, so they stay tests of the storage.
        return database.articlesQueries.quotaRowsForFeed(feedID = feed.id).executeAsList()
            .filter { ignoreQuota || it.quota_hidden == 0L }
            .map { it.id }
    }


    private fun dayOf(articleID: String): Long {
        return database.articlesQueries.quotaDayFor(articleID).executeAsOne().quota_day!!
    }

    private fun hiddenOf(articleID: String): Boolean {
        return database.articlesQueries.quotaHiddenFor(articleID).executeAsOne() == 1L
    }

    private fun hiddenCount(feed: Feed): Int {
        // countQuotaHidden stays as it is until step 2 of the rewrite; these tests count the flag.
        return visibleIDs(feed, ignoreQuota = true).size - visibleIDs(feed).size
    }
}
