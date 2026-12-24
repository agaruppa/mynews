package com.capyreader.app.ui.articles

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.quotaDayFor
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The owner's list: "Список для чтения", read the way the screen reads it — the candidates from
 * `ArticleRecords.readLaterCandidates` (the whole history, the daily quota ignored) and then [readLaterArticles]
 * over them. Every check here goes through the real database, so the day of grace, the archive cut
 * and the per-channel quota are the ones the application itself applies.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ReadLaterQuotaTest {
    private lateinit var driver: AndroidSqliteDriver
    private lateinit var database: Database
    private lateinit var records: ArticleRecords

    @Before
    fun setUp() {
        val application: Application = RuntimeEnvironment.getApplication()

        driver = AndroidSqliteDriver(
            schema = Database.Schema,
            context = application,
            name = "read-later-${UUID.randomUUID()}.db",
        )

        database = Database(driver)

        records = ArticleRecords(database)

        database.feedsQueries.upsert(
            id = CHANNEL_FEED_ID,
            subscription_id = "subscription-channel",
            title = "Channel",
            feed_url = "https://example.com/feed.xml",
            site_url = "https://example.com",
            favicon_url = null,
            priority = null,
            itunes_image_url = null,
            read_later = false,
        )

        database.feedsQueries.upsert(
            id = READ_LATER_FEED_ID,
            subscription_id = "subscription-read-later",
            title = "Read Later",
            feed_url = "https://example.com/pages.xml",
            site_url = "https://example.com",
            favicon_url = null,
            priority = null,
            itunes_image_url = null,
            read_later = true,
        )
    }

    @After
    fun tearDown() {
        driver.close()
    }

    /**
     * A saved article of thirty-five days is in the list: the day of grace and the archive cut are
     * rules of an issue, and the owner's own list is not an issue.
     */
    @Test
    fun aSavedArticleOfThirtyFiveDaysIsInTheList() {
        val now = System.currentTimeMillis()
        val old = now - 35 * DAY_MILLIS

        addArticle(id = "article-old", feedID = CHANNEL_FEED_ID, publishedAtMillis = old)
        addArticle(
            id = "page-old",
            feedID = READ_LATER_FEED_ID,
            publishedAtMillis = old,
            url = urlOf("article-old"),
        )
        // The pass an hour ago brought a fresh article, so its mark is a mark: since 0.5.43 a pass
        // that brings nothing writes none, and since 0.5.44 a mark that no article backs is read as
        // no mark at all.
        addArticle(
            id = "article-fresh",
            feedID = CHANNEL_FEED_ID,
            publishedAtMillis = now - MINUTE_MILLIS,
        )
        records.commitRefreshPass(
            feedIDs = listOf(CHANNEL_FEED_ID, READ_LATER_FEED_ID),
            startedAtMillis = now - HOUR_MILLIS,
        )

        assertFalse(
            "the day of grace has run out, the article left the plain list",
            "article-old" in plainList(),
        )
        assertEquals("the saved article is one entry of the list", listOf("article-old"), readLater())
    }

    /** An old article nobody saved is not in the list, however old it is. */
    @Test
    fun anOldArticleThatWasNotSavedIsNotInTheList() {
        val now = System.currentTimeMillis()

        addArticle(
            id = "article-old",
            feedID = CHANNEL_FEED_ID,
            publishedAtMillis = now - 35 * DAY_MILLIS,
        )

        assertTrue(readLater().isEmpty())
    }

    /**
     * The quota is a rule of an issue, not of the reading list: ten saved articles of a channel
     * limited to five a day are ten entries in the list, while the plain list shows the five the
     * limit allows.
     */
    @Test
    fun theDailyQuotaDoesNotCutTheList() {
        // Noon of the current UTC day: every article below falls into one calendar day of the
        // quota's own reckoning, so the ranks are 1..10 whatever the clock of the machine is.
        val baseMillis = LocalDate.now(ZoneOffset.UTC)
            .atTime(12, 0)
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()

        database.feedsQueries.updateDailyQuota(feedID = CHANNEL_FEED_ID, quota = QUOTA.toLong())

        (1..SAVED_ARTICLES).forEach { index ->
            val publishedAtMillis = baseMillis - index * MINUTE_MILLIS
            val id = "article-$index"

            addArticle(
                id = id,
                feedID = CHANNEL_FEED_ID,
                publishedAtMillis = publishedAtMillis,
            )
            addArticle(
                id = "page-$index",
                feedID = READ_LATER_FEED_ID,
                publishedAtMillis = publishedAtMillis,
                url = urlOf(id),
            )
        }

        database.articlesQueries.recomputeAllQuotaBuckets()

        val plain = plainList().filter { it.startsWith("article-") }

        assertEquals(
            "the channel's own list is cut by its daily quota",
            QUOTA,
            plain.size,
        )
        assertEquals(
            "ten saved articles of a channel limited to five a day are ten entries",
            SAVED_ARTICLES,
            readLater().size,
        )
        assertFalse("the quota hid nothing from the list", readLater().any { it.startsWith("page-") })
    }

    /** The list under its own rule: the candidates the screen reads, filtered by the saved addresses. */
    private fun readLater(): List<String> {
        val candidates = records.readLaterCandidates().executeAsList()

        return readLaterArticles(
            candidates = candidates,
            savedURLs = database.articlesQueries.readLaterURLs().executeAsList(),
            savedPageFeedIDs = database.feedsQueries.findReadLaterFeedID().executeAsList().toSet(),
        ).map { it.id }
    }

    /**
     * The plain list, read the way the screen reads it: the issue of the last pass, the day of
     * grace, and the per-channel daily quota applied.
     */
    private fun plainList(): List<String> = records.byStatus.all(
        status = ArticleStatus.ALL,
        query = null,
        limit = 1000,
        offset = 0,
        sortOrder = SortOrder.NEWEST_FIRST,
    ).executeAsList().map { it.id }

    private fun urlOf(id: String): String = "https://example.com/$id"

    private fun addArticle(
        id: String,
        feedID: String,
        publishedAtMillis: Long,
        url: String = urlOf(id),
    ) {
        database.transaction {
            database.articlesQueries.create(
                id = id,
                feed_id = feedID,
                title = "Headline $id",
                author = null,
                content_html = "<div>Body of $id</div>",
                extracted_content_url = null,
                url = url,
                summary = "Excerpt of $id",
                image_url = null,
                published_at = publishedAtMillis / 1000,
                quota_day = quotaDayFor(publishedAt = publishedAtMillis / 1000),
                enclosure_type = null,
                fetched_at = publishedAtMillis,
            )

            database.articlesQueries.createStatus(
                article_id = id,
                updated_at = publishedAtMillis / 1000,
                read = false,
            )
        }
    }

    private companion object {
        const val CHANNEL_FEED_ID = "feed-1"

        /** The feed the saved pages are written into — `feeds.read_later = 1`. */
        const val READ_LATER_FEED_ID = "read-later"

        const val HOUR_MILLIS: Long = 3_600_000L
        const val MINUTE_MILLIS: Long = 60_000L
        const val DAY_MILLIS: Long = 24 * HOUR_MILLIS

        /** The channel's daily limit in the quota test. */
        const val QUOTA = 5

        /** How many articles of that channel the owner saved. */
        const val SAVED_ARTICLES = 10
    }
}
