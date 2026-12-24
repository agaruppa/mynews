package com.jocmp.capy.persistence

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.common.TimeHelpers
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.ArticleFixture
import com.jocmp.capy.fixtures.FeedFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 0.5.52: the quota predicate is no longer a bind parameter. Every list and count query exists twice
 * — with `articles.quota_hidden = 0` and without any quota condition — and Kotlin picks one by the
 * quotaBypass flag. These tests pin the choice, the D5 footer status, the D8 priority rule and the
 * D6 mark-all-read range.
 */
class QuotaQueryVariantTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also {
        Database.Schema.create(it)
    }
    private val database = Database(driver)
    private val feedFixture = FeedFixture(database)
    private val articleFixture = ArticleFixture(database)
    private val articleRecords = ArticleRecords(database)
    private val feedQuotaRecords = FeedQuotaRecords(database)

    private fun exec(sql: String, arg: String) {
        driver.execute(null, sql, 1) { bindString(0, arg) }
    }

    private fun countOf(sql: String): Long =
        driver.executeQuery(null, sql, { c -> c.next(); QueryResult.Value(c.getLong(0) ?: 0L) }, 0).value

    /** A channel with a daily quota of [quota] and [count] articles published today. */
    private fun quotaFeed(quota: Int, count: Int, read: Int = 0): Pair<String, List<String>> {
        val feed = feedFixture.create()
        val now = TimeHelpers.nowUTC().toEpochSecond()
        val ids = (0 until count).map { index ->
            articleFixture.create(
                feed = feed,
                read = index < read,
                publishedAt = now - index,
                // fetched_at is compared against SQLite's own `now` in the recency clause, so it
                // must come from the wall clock rather than from TimeHelpers (which other tests
                // replace with a fixed clock).
                fetchedAt = System.currentTimeMillis(),
            ).id
        }
        feedQuotaRecords.setQuota(feedID = feed.id, quota = quota)

        return feed.id to ids
    }

    private fun byFeed(
        feedID: String,
        ignoreQuota: Boolean,
        status: ArticleStatus = ArticleStatus.ALL,
    ) = articleRecords.byFeed.all(
        feedIDs = listOf(feedID),
        status = status,
        query = null,
        since = java.time.OffsetDateTime.now().minusYears(5),
        limit = 100,
        sortOrder = SortOrder.NEWEST_FIRST,
        offset = 0,
        priority = FeedPriority.FEED,
        ignoreQuota = ignoreQuota,
        wholeHistory = true,
    ).executeAsList()

    @Test
    fun listQuery_quotaVariant_hidesTheRest_noQuotaVariant_showsEverything() {
        val (feedID, _) = quotaFeed(quota = 2, count = 4)

        assertEquals(2, byFeed(feedID = feedID, ignoreQuota = false).size)
        assertEquals(4, byFeed(feedID = feedID, ignoreQuota = true).size)

        val counted = articleRecords.byFeed.count(
            feedIDs = listOf(feedID),
            status = ArticleStatus.ALL,
            query = null,
            since = java.time.OffsetDateTime.now().minusYears(5),
            priority = FeedPriority.FEED,
            ignoreQuota = false,
            wholeHistory = true,
        ).executeAsOne()
        val countedAll = articleRecords.byFeed.count(
            feedIDs = listOf(feedID),
            status = ArticleStatus.ALL,
            query = null,
            since = java.time.OffsetDateTime.now().minusYears(5),
            priority = FeedPriority.FEED,
            ignoreQuota = true,
            wholeHistory = true,
        ).executeAsOne()

        assertEquals(2L, counted)
        assertEquals(4L, countedAll)
    }

    @Test
    fun countQuotaHidden_countsUnderTheListStatus() = runBlocking {
        // 4 unread, quota 2: two are hidden and both are unread.
        val (feedID, ids) = quotaFeed(quota = 2, count = 4)

        val visibleIDs = byFeed(feedID = feedID, ignoreQuota = false).map { it.id }.toSet()
        val hiddenID = ids.first { it !in visibleIDs }

        val unread = ArticleFilter.Feeds(feedID = feedID, folderTitle = null, feedStatus = ArticleStatus.UNREAD)
        val all = ArticleFilter.Feeds(feedID = feedID, folderTitle = null, feedStatus = ArticleStatus.ALL)

        assertEquals(2L, articleRecords.countQuotaHidden(unread).first(), "hidden/unread before")
        assertEquals(2L, articleRecords.countQuotaHidden(all).first(), "hidden/all before")

        // Read one of the hidden ones: it leaves the Unread footer and stays in the All footer.
        articleRecords.markAllRead(listOf(hiddenID))

        assertEquals(1L, articleRecords.countQuotaHidden(unread).first(), "hidden/unread after")
        assertEquals(2L, articleRecords.countQuotaHidden(all).first(), "hidden/all after")
    }

    @Test
    fun badgeAndList_useTheSamePriorityRule() {
        val listed = feedFixture.create()
        val excluded = feedFixture.create()
        exec("UPDATE feeds SET priority = 'category' WHERE id = ?", excluded.id)

        val now = TimeHelpers.nowUTC().toEpochSecond()
        articleFixture.create(feed = listed, read = false, publishedAt = now, fetchedAt = now * 1000)
        articleFixture.create(feed = excluded, read = false, publishedAt = now, fetchedAt = now * 1000)

        val list = articleRecords.byStatus.all(
            status = ArticleStatus.ALL,
            query = null,
            limit = 100,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            since = null,
            ignoreQuota = false,
            wholeHistory = true,
            priority = FeedPriority.IMPORTANT,
        ).executeAsList()
        val badge = articleRecords.byStatus.count(
            status = ArticleStatus.ALL,
            query = null,
            since = null,
            ignoreQuota = false,
            wholeHistory = true,
            priority = FeedPriority.IMPORTANT,
        ).executeAsOne()

        // The Articles stream draws main/important and its badge counts the same set.
        assertEquals(1, list.size)
        assertEquals(list.size.toLong(), badge)
        assertTrue(list.all { it.feedID == listed.id })

        // Under FeedPriority.FEED the same pair stays in step too, now including the category feed.
        val feedList = articleRecords.byStatus.all(
            status = ArticleStatus.ALL,
            query = null,
            limit = 100,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            since = null,
            ignoreQuota = false,
            wholeHistory = true,
            priority = FeedPriority.FEED,
        ).executeAsList()
        val feedBadge = articleRecords.byStatus.count(
            status = ArticleStatus.ALL,
            query = null,
            since = null,
            ignoreQuota = false,
            wholeHistory = true,
            priority = FeedPriority.FEED,
        ).executeAsOne()

        assertEquals(2, feedList.size)
        assertEquals(feedList.size.toLong(), feedBadge)
    }

    @Test
    fun unreadArticleIDs_withBypass_coversTheHiddenOnes() {
        val (feedID, _) = quotaFeed(quota = 2, count = 4)
        val filter = ArticleFilter.Feeds(feedID = feedID, folderTitle = null, feedStatus = ArticleStatus.UNREAD)

        val visible = articleRecords.unreadArticleIDs(
            filter = filter,
            range = MarkRead.All,
            sortOrder = SortOrder.NEWEST_FIRST,
            query = null,
            since = null,
            ignoreQuota = false,
            wholeHistory = true,
            priority = FeedPriority.FEED,
        )
        val everything = articleRecords.unreadArticleIDs(
            filter = filter,
            range = MarkRead.All,
            sortOrder = SortOrder.NEWEST_FIRST,
            query = null,
            since = null,
            ignoreQuota = true,
            wholeHistory = true,
            priority = FeedPriority.FEED,
        )

        assertEquals(2, visible.size)
        assertEquals(4, everything.size)

        // What mark-all-read does now: it takes the bypass set, so nothing survives under the quota.
        articleRecords.markAllRead(everything)
        assertEquals(
            0L,
            countOf("SELECT COUNT(*) FROM article_statuses WHERE read = 0"),
        )
    }
}
