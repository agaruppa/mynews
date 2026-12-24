package com.capyreader.app.ui.articles

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.quotaDayFor
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
 * The owner's rule: an article he saves for later is in the reading list at once, without a restart
 * and without pulling the list — the list reads the saved addresses as a watched query, so the page
 * the save writes is what the next emission carries.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ReadLaterLiveTest {
    private lateinit var driver: AndroidSqliteDriver
    private lateinit var database: Database
    private lateinit var records: ArticleRecords

    @Before
    fun setUp() {
        val application: Application = RuntimeEnvironment.getApplication()

        driver = AndroidSqliteDriver(
            schema = Database.Schema,
            context = application,
            name = "read-later-live-${UUID.randomUUID()}.db",
        )

        database = Database(driver)

        records = ArticleRecords(database)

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

    @Test
    fun theListFollowsTheDatabase() = runBlocking {
        val save = launch(Dispatchers.IO) {
            delay(WAIT_MILLIS)

            saveForLater(url = "https://example.com/saved")
        }

        val addresses = withTimeout(TIMEOUT_MILLIS) {
            records.readLaterURLsFlow().take(2).toList()
        }

        save.cancel()

        assertTrue("the list starts empty", addresses.first().isEmpty())
        assertEquals(
            "the saved address is on the next emission, with no refresh of the list",
            listOf("https://example.com/saved"),
            addresses.last(),
        )
    }

    private fun saveForLater(url: String) {
        database.articlesQueries.create(
            id = "page-1",
            feed_id = READ_LATER_FEED_ID,
            title = "Saved page",
            author = null,
            content_html = "<div>Body</div>",
            extracted_content_url = null,
            url = url,
            summary = "Excerpt",
            image_url = null,
            published_at = System.currentTimeMillis() / 1000,
            quota_day = quotaDayFor(publishedAt = System.currentTimeMillis() / 1000),
            enclosure_type = null,
            fetched_at = System.currentTimeMillis(),
        )

        database.articlesQueries.createStatus(
            article_id = "page-1",
            updated_at = System.currentTimeMillis() / 1000,
            read = false,
        )
    }

    private companion object {
        /** The feed the saved pages are written into — `feeds.read_later = 1`. */
        const val READ_LATER_FEED_ID = "read-later"

        /** The save is written while the flow waits for its second emission. */
        const val WAIT_MILLIS = 500L

        /** The wait for that emission, which fails the test rather than hanging it. */
        const val TIMEOUT_MILLIS = 10_000L
    }
}
