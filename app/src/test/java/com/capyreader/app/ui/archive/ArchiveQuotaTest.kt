package com.capyreader.app.ui.archive

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.quotaDayFor
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * P14fix2: the archive is the previous issue whole — the channel's daily quota must not cut it, and
 * the archive has no window of its own.
 *
 * Every check reads the archive the way the archive screen does, through [archiveCandidates], so a
 * change to that one query is what these tests watch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ArchiveQuotaTest {
    private lateinit var driver: AndroidSqliteDriver
    private lateinit var database: Database
    private lateinit var records: ArticleRecords
    private lateinit var feedID: String

    @Before
    fun setUp() {
        val application: Application = RuntimeEnvironment.getApplication()

        driver = AndroidSqliteDriver(
            schema = Database.Schema,
            context = application,
            name = "p14fix2-${UUID.randomUUID()}.db",
        )

        database = Database(driver)

        records = ArticleRecords(database)

        database.feedsQueries.upsert(
            id = "feed-1",
            subscription_id = "subscription-1",
            title = "Channel",
            feed_url = "https://example.com/feed.xml",
            site_url = "https://example.com",
            favicon_url = null,
            priority = null,
            itunes_image_url = null,
            read_later = false,
        )

        feedID = "feed-1"
    }

    @After
    fun tearDown() {
        driver.close()
    }

    /**
     * A channel with a quota of one article a day still sends its whole previous issue to the
     * archive: the quota is the list's rule and the archive ignores it.
     */
    @Test
    fun theArchiveHoldsTheWholePreviousIssueUnderADailyQuota() {
        database.feedsQueries.updateDailyQuota(quota = 1, feedID = feedID)

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 1_000)
        addArticle(id = "old-1", publishedAtMillis = 1_700_000_000, fetchedAtMillis = 2_000)
        addArticle(id = "old-2", publishedAtMillis = 1_700_000_100, fetchedAtMillis = 2_000)
        addArticle(id = "old-3", publishedAtMillis = 1_700_000_200, fetchedAtMillis = 2_000)

        rankByQuota()

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 3_000)
        addArticle(id = "new-1", publishedAtMillis = 1_700_000_300, fetchedAtMillis = 4_000)

        rankByQuota()

        // The list, which counts under the quota, keeps one article of the channel...
        val underQuota = records.byStatus.all(
            status = ArticleStatus.ALL,
            query = null,
            limit = 100,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            wholeHistory = true,
        ).executeAsList().map { it.id }

        assertTrue("the quota is what the list counts under", "old-2" !in underQuota)

        // ...while the archive gets the previous issue whole: all three, quota or no quota.
        assertEquals(
            listOf("old-3", "old-2", "old-1"),
            archive(),
        )
    }

    /** There is no ceiling: the archive is the whole history, and the retention alone removes it. */
    @Test
    fun theArchiveHasNoWindowOfItsOwn() {
        repeat(ArchiveRowsAboveTheOldCeiling + 5) { index ->
            addArticle(
                id = "read-${index.toString().padStart(4, '0')}",
                publishedAtMillis = 1_700_000_000L + index,
                fetchedAtMillis = 2_000,
                read = true,
            )
        }

        val archive = records.archiveCandidates()

        assertEquals(ArchiveRowsAboveTheOldCeiling + 5, archive.size)
    }

    /** The archive screen's own reading: the candidates, then the archive rule over them. */
    private fun archive(): List<String> = archiveArticles(
        articles = records.archiveCandidates(),
        currentBatch = records.journalCurrentBatch().keys,
        passMarks = records.refreshPassMarks(),
    ).map { it.id }

    /** 0.5.51: the whole-database quota pass, the same statement a backfill ends with. */
    private fun rankByQuota() {
        database.articlesQueries.recomputeAllQuotaBuckets()
    }

    private fun addArticle(
        id: String,
        publishedAtMillis: Long,
        fetchedAtMillis: Long,
        read: Boolean = false,
    ) {
        database.transaction {
            database.articlesQueries.create(
                id = id,
                feed_id = feedID,
                title = "Headline $id",
                author = null,
                content_html = "<div>Body of $id</div>",
                extracted_content_url = null,
                url = "https://example.com/$id",
                summary = "Excerpt of $id",
                image_url = null,
                published_at = publishedAtMillis / 1000,
                quota_day = quotaDayFor(publishedAt = publishedAtMillis / 1000),
                enclosure_type = null,
                fetched_at = fetchedAtMillis,
            )

            database.articlesQueries.createStatus(
                article_id = id,
                updated_at = publishedAtMillis / 1000,
                read = read,
            )
        }
    }

    private companion object {
        /** The window the archive used to stop at (`ArchiveWindowLimit`); the archive has none now. */
        const val ArchiveRowsAboveTheOldCeiling = 1000
    }
}
