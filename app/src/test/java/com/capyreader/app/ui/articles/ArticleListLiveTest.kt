package com.capyreader.app.ui.articles

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.capyreader.app.ui.archive.archiveArticles
import com.capyreader.app.ui.archive.normalizeArticleURL
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.quotaDayFor
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
 * P14fix: the list holds the unread articles of the last issue only — the archive is its
 * complement. Every check here reads the list the way the screen does (`byStatus.all`, the query
 * behind both renderers and the sidebar badge) and the archive the way the archive screen does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ArticleListLiveTest {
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
            name = "p14fix-${UUID.randomUUID()}.db",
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

        database.feedsQueries.upsert(
            id = ReadLaterFeedID,
            subscription_id = "subscription-read-later",
            title = "Read Later",
            feed_url = "https://example.com/pages.xml",
            site_url = "https://example.com",
            favicon_url = null,
            priority = null,
            itunes_image_url = null,
            read_later = true,
        )

        feedID = "feed-1"
    }

    @After
    fun tearDown() {
        driver.close()
    }

    /**
     * The owner's rule: reading an article no longer takes it out of the list — the article keeps
     * its place while the day of grace after its channel's pass has not passed, and it is not in
     * the archive either.
     */
    @Test
    fun aReadArticleKeepsItsPlaceWhileTheDayOfGraceLasts() {
        val now = System.currentTimeMillis()

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = now - HOUR_MILLIS)
        addArticle(
            id = "article-old",
            publishedAtMillis = now - 2 * HOUR_MILLIS,
            fetchedAtMillis = now - 2 * HOUR_MILLIS,
        )
        addArticle(
            id = "article-new",
            publishedAtMillis = now - HOUR_MILLIS / 2,
            fetchedAtMillis = now - HOUR_MILLIS / 2,
        )

        assertEquals(listOf("article-new", "article-old"), list())

        records.markAllRead(articleIDs = listOf("article-old"))

        assertEquals(
            "a read article stays in the list until its day has passed",
            listOf("article-new", "article-old"),
            list(),
        )
        assertTrue("the day of grace has not passed", archive().isEmpty())
    }

    /** The same article, a day and an hour after its channel's pass: the archive takes it. */
    @Test
    fun aDisplacedArticleGoesToTheArchiveAfterTheDayOfGrace() {
        val now = System.currentTimeMillis()

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = now - 25 * HOUR_MILLIS)
        addArticle(
            id = "article-old",
            publishedAtMillis = now - 26 * HOUR_MILLIS,
            fetchedAtMillis = now - 26 * HOUR_MILLIS,
        )
        addArticle(
            id = "article-new",
            publishedAtMillis = now - 24 * HOUR_MILLIS,
            fetchedAtMillis = now - 24 * HOUR_MILLIS,
        )

        assertEquals(listOf("article-new"), list())
        assertEquals(listOf("article-old"), archive())
    }

    /**
     * A refresh moves the previous issue into the archive whole — unread articles included — and
     * the list keeps the issue of the last pass only.
     */
    @Test
    fun afterARefreshOnlyTheLastPassStaysInTheList() {
        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 1_000)
        addArticle(id = "article-first-pass", publishedAtMillis = 1_700_000_000_000, fetchedAtMillis = 2_000)

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 3_000)
        addArticle(id = "article-second-pass", publishedAtMillis = 1_700_000_100_000, fetchedAtMillis = 4_000)

        assertEquals(listOf("article-second-pass"), list())

        val archive = archive()
        assertTrue("the unread article of the previous issue is archived", "article-first-pass" in archive)
        assertFalse("the article of the last pass is not archived", "article-second-pass" in archive)
    }

    /** The journal issue and the plain list are the same set, with a per-feed limit and without. */
    @Test
    fun theJournalAndThePlainListShowTheSameArticles() {
        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 1_000)
        addArticle(id = "article-first-pass", publishedAtMillis = 1_700_000_000_000, fetchedAtMillis = 2_000)

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 3_000)
        addArticle(id = "article-second-pass", publishedAtMillis = 1_700_000_100_000, fetchedAtMillis = 4_000)
        addArticle(id = "article-third-pass", publishedAtMillis = 1_700_000_200_000, fetchedAtMillis = 4_000)

        val expected = listOf("article-third-pass", "article-second-pass")

        assertEquals(expected, list())
        assertEquals(expected, journal(perFeedLimit = DefaultJournalPerFeedLimit))
        assertEquals(expected, journal(perFeedLimit = 0))

        records.markAllRead(articleIDs = listOf("article-third-pass"))

        assertEquals(expected.drop(1), list())
        assertEquals(expected.drop(1), journal(perFeedLimit = DefaultJournalPerFeedLimit))
    }

    /** The feed badge counts the same articles the list shows, so the two never disagree. */
    @Test
    fun theUnreadBadgeCountsWhatTheListShows() {
        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 1_000)
        addArticle(id = "article-first-pass", publishedAtMillis = 1_700_000_000_000, fetchedAtMillis = 2_000)

        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = 3_000)
        addArticle(id = "article-second-pass", publishedAtMillis = 1_700_000_100_000, fetchedAtMillis = 4_000)
        addArticle(id = "article-third-pass", publishedAtMillis = 1_700_000_200_000, fetchedAtMillis = 4_000)

        assertEquals(2, list().size)
        assertEquals(2L, badge())

        records.markAllRead(articleIDs = listOf("article-third-pass"))

        assertEquals(1, list().size)
        assertEquals(1L, badge())
    }

    /**
     * The defect this fixes: a refresh every few minutes used to move the deadline with it, so no
     * article ever reached its day, the archive stayed empty and the list kept the whole history.
     * The day is counted from the article's own arrival now, so a pass five minutes old neither
     * holds the article of yesterday back nor pushes out the article of two hours.
     */
    @Test
    fun theArchiveFillsUpEvenWhenTheRefreshRunsEveryFewMinutes() {
        val now = System.currentTimeMillis()

        // The pass of five minutes ago brought an article, so its mark is a mark: since 0.5.43 a
        // pass that brings nothing writes none, and since 0.5.44 a mark that no article backs is
        // read as no mark at all.
        addArticle(
            id = "article-fresh",
            publishedAtMillis = now - 60_000L,
            fetchedAtMillis = now - 60_000L,
        )
        records.commitRefreshPass(feedIDs = listOf(feedID), startedAtMillis = now - FIVE_MINUTES_MILLIS)
        addArticle(
            id = "article-young",
            publishedAtMillis = now - 2 * HOUR_MILLIS,
            fetchedAtMillis = now - 2 * HOUR_MILLIS,
        )
        addArticle(
            id = "article-old",
            publishedAtMillis = now - 26 * HOUR_MILLIS,
            fetchedAtMillis = now - 25 * HOUR_MILLIS,
        )

        assertEquals(
            "the article of two hours keeps its place beside the one the pass brought",
            listOf("article-fresh", "article-young"),
            list(),
        )
        assertEquals(
            "the article of yesterday reaches the archive under a pass of five minutes",
            listOf("article-old"),
            archive(),
        )
    }

    /**
     * The read-later list is a feed of its own (`feeds.read_later`), and the day of grace is the
     * list's rule: a page saved yesterday and read since stays in the read-later feed, and a saved
     * page is never archived.
     */
    @Test
    fun theReadLaterFeedKeepsItsPagesWhateverTheirAge() {
        val now = System.currentTimeMillis()

        records.startRefreshPass(
            feedIDs = listOf(feedID, ReadLaterFeedID),
            startedAtMillis = now - FIVE_MINUTES_MILLIS,
        )
        addArticle(
            id = "saved-page",
            publishedAtMillis = now - 30 * HOUR_MILLIS,
            fetchedAtMillis = now - 30 * HOUR_MILLIS,
            read = true,
            feedID = ReadLaterFeedID,
        )

        assertEquals(
            "a saved page does not disappear after its day",
            listOf("saved-page"),
            readLater(),
        )
        assertTrue("a saved page is never archived", archive().isEmpty())
    }

    /**
     * The defect 0.5.43 fixes, end to end and through the real query: a refresh that brought nothing
     * used to move the pass mark past every arrival stamp, so the journal showed an empty issue while
     * the sidebar still counted hundreds of unread rows. The boundary is the start of the last pass
     * that BROUGHT articles to the channel, so a pass with no news leaves the issue exactly as it
     * was and the owner keeps seeing his unread articles.
     */
    @Test
    fun aPassThatBringsNothingLeavesTheJournalIssueAsItWas() {
        val now = System.currentTimeMillis()

        addArticle(
            id = "article-first",
            publishedAtMillis = now - 2 * HOUR_MILLIS,
            fetchedAtMillis = now - HOUR_MILLIS,
        )
        addArticle(
            id = "article-second",
            publishedAtMillis = now - 90 * 60_000L,
            fetchedAtMillis = now - HOUR_MILLIS,
        )

        // The pass that brought these two began an hour ago.
        records.commitRefreshPass(feedIDs = listOf(feedID), startedAtMillis = now - HOUR_MILLIS)

        val issue = journal(perFeedLimit = 3)
        assertEquals(listOf("article-second", "article-first"), issue)

        // The next pass over the same channel comes back with nothing at all.
        records.commitRefreshPass(feedIDs = listOf(feedID), startedAtMillis = now - FIVE_MINUTES_MILLIS)

        assertEquals(
            "the mark stays at the start of the last pass that brought articles",
            now - HOUR_MILLIS,
            records.refreshPassMarks()[feedID],
        )
        assertEquals("an empty pass does not empty the issue", issue, journal(perFeedLimit = 3))
        assertEquals(listOf("article-second", "article-first"), list())
    }

    /** A pass that does bring articles is cut by the limit exactly as before. */
    @Test
    fun aPassThatBringsArticlesIsCutByTheLimit() {
        val now = System.currentTimeMillis()

        (1..5).forEach { index ->
            addArticle(
                id = "article-$index",
                publishedAtMillis = now - index * 10 * 60_000L,
                fetchedAtMillis = now - FIVE_MINUTES_MILLIS,
            )
        }

        records.commitRefreshPass(feedIDs = listOf(feedID), startedAtMillis = now - HOUR_MILLIS)

        assertEquals(5, list().size)
        assertEquals(
            listOf("article-1", "article-2", "article-3"),
            journal(perFeedLimit = 3),
        )
    }

    /**
     * The residue 0.5.44 clears, end to end and through the real queries: 0.5.42 wrote a pass mark
     * for a refresh that found nothing, and that row survived the upgrade to 0.5.43. A mark that no
     * article backs is not a mark, so the owner who upgrades sees his unread articles at once: the
     * channel's history stays in the list and in the badge (here three days after it arrived, past
     * the day of grace the list otherwise leans on), the journal shows its issue under the per-feed
     * limit, and nothing is pushed into the archive.
     */
    @Test
    fun aMarkLeftByAnEmptyPassOfThePreviousVersionIsNotAMark() {
        val now = System.currentTimeMillis()

        (1..5).forEach { index ->
            addArticle(
                id = "article-$index",
                publishedAtMillis = now - index * 10 * 60_000L,
                fetchedAtMillis = now - 3 * DAY_MILLIS,
            )
        }

        // The raw write 0.5.42 made at the start of a pass that came back with nothing.
        records.startRefreshPass(feedIDs = listOf(feedID), startedAtMillis = now - FIVE_MINUTES_MILLIS)

        assertEquals(
            "a mark nothing backs does not hide the channel's articles from the list",
            5,
            list().size,
        )
        assertEquals(5L, badge())
        assertEquals(
            "the issue is the whole channel, capped by the per-feed limit",
            listOf("article-1", "article-2", "article-3"),
            journal(perFeedLimit = 3),
        )
        assertTrue("a mark nothing backs does not send the history to the archive", archive().isEmpty())
    }

    /**
     * A pass over one channel never touches another channel: the empty pass over the quiet channel
     * leaves its batch where it was, and the busy channel's batch stays its own.
     */
    @Test
    fun anEmptyPassOverOneChannelLeavesAnotherChannelsIssueAlone() {
        val now = System.currentTimeMillis()

        database.feedsQueries.upsert(
            id = "feed-2",
            subscription_id = "subscription-2",
            title = "Quiet Channel",
            feed_url = "https://example.com/quiet.xml",
            site_url = "https://example.com",
            favicon_url = null,
            priority = null,
            itunes_image_url = null,
            read_later = false,
        )

        addArticle(
            id = "quiet-article",
            publishedAtMillis = now - 90 * 60_000L,
            fetchedAtMillis = now - HOUR_MILLIS,
            feedID = "feed-2",
        )
        addArticle(
            id = "busy-article",
            publishedAtMillis = now - 2 * HOUR_MILLIS,
            fetchedAtMillis = now - HOUR_MILLIS,
        )

        // One pass over both channels brought these two articles.
        records.commitRefreshPass(
            feedIDs = listOf(feedID, "feed-2"),
            startedAtMillis = now - HOUR_MILLIS,
        )

        // The next pass covers the quiet channel only and brings nothing.
        records.commitRefreshPass(feedIDs = listOf("feed-2"), startedAtMillis = now - FIVE_MINUTES_MILLIS)

        assertEquals(setOf("quiet-article", "busy-article"), records.journalCurrentBatch().keys)
        assertEquals(
            listOf("quiet-article", "busy-article"),
            journal(perFeedLimit = 3),
        )
    }

    /** The list under the given status, as the screen's pager reads it. */
    private fun list(status: ArticleStatus = ArticleStatus.ALL): List<String> =
        records.byStatus.all(
            status = status,
            query = null,
            limit = 100,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            since = OffsetDateTime.now(),
        ).executeAsList().map { it.id }

    /** The journal issue, built the way the journal renderer builds it. */
    private fun journal(perFeedLimit: Int): List<String> {
        val articles = records.byStatus.all(
            status = ArticleStatus.ALL,
            query = null,
            limit = JournalWindowLimit,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            since = OffsetDateTime.now(),
        ).executeAsList()

        return journalIssue(
            articles = articles,
            perFeedLimit = perFeedLimit,
            currentBatch = records.journalCurrentBatch(),
        ).map { it.article.id }
    }

    /** The archive, read the way the archive screen reads it. */
    private fun archive(): List<String> {
        val candidates = records.byStatus.all(
            status = ArticleStatus.ALL,
            query = null,
            limit = 1000,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            wholeHistory = true,
        ).executeAsList()

        return archiveArticles(
            articles = candidates,
            currentBatch = records.journalCurrentBatch().keys,
            passMarks = records.refreshPassMarks(),
            readLaterURLs = records.readLaterURLs().mapNotNull(::normalizeArticleURL).toSet(),
        ).map { it.id }
    }

    /** The read-later feed's own list, as the screen reads a feed: no window, no whole history. */
    private fun readLater(): List<String> =
        records.byFeed.all(
            feedIDs = listOf(ReadLaterFeedID),
            status = ArticleStatus.ALL,
            since = OffsetDateTime.now(),
            limit = 100,
            sortOrder = SortOrder.NEWEST_FIRST,
            offset = 0,
            priority = FeedPriority.FEED,
        ).executeAsList().map { it.id }

    /** The feed badge the sidebar draws for this channel. */
    private fun badge(): Long = runBlocking {
        records.countAll(status = ArticleStatus.UNREAD).first()[feedID] ?: 0L
    }

    private fun addArticle(
        id: String,
        publishedAtMillis: Long,
        fetchedAtMillis: Long? = null,
        read: Boolean = false,
        feedID: String = this.feedID,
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
                fetched_at = fetchedAtMillis ?: publishedAtMillis,
            )

            database.articlesQueries.createStatus(
                article_id = id,
                updated_at = publishedAtMillis / 1000,
                read = read,
            )
        }
    }

    private companion object {
        /** The feed the saved pages are written into — `feeds.read_later = 1`. */
        const val ReadLaterFeedID = "read-later"

        /** One hour in epoch millis — the unit the pass marks and the arrival stamps are kept in. */
        const val HOUR_MILLIS: Long = 3_600_000L

        /** A pass that has just run: five minutes ago, the frequent refresh the owner's rule must survive. */
        const val FIVE_MINUTES_MILLIS: Long = 300_000L

        /** A day in epoch millis — the day of grace the list gives an article it displaced. */
        const val DAY_MILLIS: Long = 24 * HOUR_MILLIS
    }
}
