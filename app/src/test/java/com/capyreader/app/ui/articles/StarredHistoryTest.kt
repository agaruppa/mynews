package com.capyreader.app.ui.articles

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.quotaDayFor
import java.time.ZonedDateTime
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
 * P14fix2: «Отмеченные» is the owner's own set of deliberate marks, so it looks through the whole
 * history — a starred article stays visible there after it has been read and has left the list for
 * the archive. The list under the other statuses keeps the issue of the last refresh.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StarredHistoryTest {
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
            name = "p14fix2-starred-${UUID.randomUUID()}.db",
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

    /** The read and starred article of the previous issue is in «Отмеченные». */
    @Test
    fun aReadStarredArticleStaysInTheStarredList() {
        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 1_000)
        addArticle(id = "starred-old", fetchedAtMillis = 2_000)

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 3_000)
        addArticle(id = "fresh", fetchedAtMillis = 4_000)

        records.updateStatus(
            articleID = "starred-old",
            updatedAt = ZonedDateTime.parse("2026-11-22T10:00:00Z"),
            read = true,
            starred = true,
        )

        assertEquals(
            listOf("starred-old"),
            starredList(wholeHistory = showsWholeHistory(null, ArticleStatus.STARRED)),
        )

        assertTrue(
            "without the whole history a read starred article of the previous issue is invisible",
            starredList(wholeHistory = false).isEmpty(),
        )
    }

    /** The plain list is unchanged by the rule: «Все» still shows only the issue of the last pass. */
    @Test
    fun thePlainListStillShowsTheLastIssueOnly() {
        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 1_000)
        addArticle(id = "old", fetchedAtMillis = 2_000)

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 3_000)
        addArticle(id = "fresh", fetchedAtMillis = 4_000)

        assertTrue(!showsWholeHistory(query = null, status = ArticleStatus.ALL))

        assertEquals(
            listOf("fresh"),
            records.byStatus.all(
                status = ArticleStatus.ALL,
                query = null,
                limit = 100,
                offset = 0,
                sortOrder = SortOrder.NEWEST_FIRST,
                wholeHistory = showsWholeHistory(null, ArticleStatus.ALL),
            ).executeAsList().map { it.id },
        )
    }

    private fun starredList(wholeHistory: Boolean): List<String> =
        records.byStatus.all(
            status = ArticleStatus.STARRED,
            query = null,
            limit = 100,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            wholeHistory = wholeHistory,
        ).executeAsList().map { it.id }

    private fun addArticle(id: String, fetchedAtMillis: Long) {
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
                published_at = fetchedAtMillis / 1000,
                quota_day = quotaDayFor(publishedAt = fetchedAtMillis / 1000),
                enclosure_type = null,
                fetched_at = fetchedAtMillis,
            )

            database.articlesQueries.createStatus(
                article_id = id,
                updated_at = fetchedAtMillis / 1000,
                read = false,
            )
        }
    }
}
