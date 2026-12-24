package com.jocmp.capy

import com.jocmp.capy.accounts.AutoDelete
import com.jocmp.capy.accounts.local.LocalAccountDelegate
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.AccountFixture
import com.jocmp.capy.fixtures.ArticleFixture
import com.jocmp.capy.fixtures.FeedFixture
import com.jocmp.capy.fixtures.FolderFixture
import com.jocmp.capy.persistence.FeedRecords
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 0.5.58: "Delete all subscriptions" empties the account of its feeds, folders and articles, and
 * leaves the account itself and its own preferences alone — unlike removing the account.
 */
class RemoveAllFeedsTest {
    @JvmField
    @Rule
    val folder = TemporaryFolder()

    private val accountID = "958"

    private lateinit var account: Account
    private lateinit var database: Database

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build(accountID)

        val delegate = LocalAccountDelegate(
            database = database,
            httpClient = mockk<OkHttpClient>(relaxed = true),
            preferences = AccountPreferences(InMemoryDataStore()),
        )

        account = AccountFixture.create(
            id = accountID,
            database = database,
            parentFolder = folder,
            accountDelegate = delegate,
        )
    }

    @Test
    fun `it removes every feed, folder and article and keeps the preferences`() = runTest {
        val feedFixture = FeedFixture(database)
        val articleFixture = ArticleFixture(database)
        val folderFixture = FolderFixture(database)

        val news = feedFixture.create(feedID = "news", title = "News")
        val blog = feedFixture.create(feedID = "blog", title = "Blog")

        folderFixture.create(name = "Daily", feed = news)
        folderFixture.create(name = "Weekly", feed = blog)

        articleFixture.create(id = "article-1", feed = news)
        articleFixture.create(id = "article-2", feed = blog)

        account.preferences.username.set("reader")
        account.preferences.url.set("https://reader.example.com")
        account.preferences.autoDelete.set(AutoDelete.DISABLED)

        assertEquals(Result.success(Unit), account.removeAllFeeds())

        assertTrue(account.allFeeds.first().isEmpty())
        assertTrue(account.feeds.first().isEmpty())
        assertTrue(account.folders.first().isEmpty())
        assertTrue(database.foldersQueries.all().executeAsList().isEmpty())
        assertTrue(database.taggingsQueries.findFeedIDs(folderTitle = "Daily").executeAsList().isEmpty())
        assertEquals(0L, database.articlesQueries.countArticles().executeAsOne())

        // the account and its own settings are not part of the deletion
        assertEquals("reader", account.preferences.username.get())
        assertEquals("https://reader.example.com", account.preferences.url.get())
        assertEquals(AutoDelete.DISABLED, account.preferences.autoDelete.get())
    }

    @Test
    fun `it keeps the saved pages feed`() = runTest {
        val feedFixture = FeedFixture(database)

        feedFixture.create(feedID = "news", title = "News")
        FeedRecords(database).upsert(
            feedID = "pages",
            subscriptionID = "pages",
            title = "Pages",
            feedURL = "https://pages.example.com/feed",
            siteURL = null,
            faviconURL = null,
            readLater = true,
        )

        assertEquals(Result.success(Unit), account.removeAllFeeds())

        assertEquals(listOf("Pages"), account.allFeeds.first().map { it.title })
    }
}
