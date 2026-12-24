package com.jocmp.capy.accounts.local

import com.jocmp.capy.AccountPreferences
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.InMemoryDataStore
import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.FeedFixture
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.persistence.FeedRecords
import com.jocmp.capy.rssItemFixture
import com.jocmp.feedfinder.FeedFinder
import com.jocmp.rssparser.model.ConditionalGetInfo
import com.jocmp.rssparser.model.RssChannel
import com.jocmp.rssparser.model.RssChannelResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Before
import org.junit.Test
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.measureTimeMillis
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 0.5.50: a pass over many channels — the pass mark is committed once, the channels answer into a
 * throttled progress callback, a channel that never answers is cut off at its deadline, and a
 * channel whose name did not resolve is tried once more.
 *
 * The in-memory database is one JDBC connection shared by every coroutine of the pass, so a test
 * that checks what was stored keeps to a single channel; the tests about many channels check the
 * seams instead (the commits and the fetches), which do not depend on the database.
 */
class RefreshPassTest {
    private val accountID = "777"
    private val httpClient = mockk<OkHttpClient>()
    private lateinit var database: Database
    private lateinit var feedFinder: FeedFinder
    private lateinit var feedFixture: FeedFixture
    private lateinit var accountPreferences: AccountPreferences

    /** Every pass commit the delegate makes: the feed IDs and the stamp it was given. */
    private val commits = mutableListOf<Pair<List<String>, Long>>()

    @Before
    fun setup() {
        mockkObject(CapyLog)

        accountPreferences = AccountPreferences(InMemoryDataStore())
        accountPreferences.cleanerMaxAgeDays.set(0)

        every { CapyLog.warn(any(), any()) }.returns(Unit)
        every { CapyLog.error(any(), any()) }.returns(Unit)
        every { CapyLog.info(any(), any()) }.returns(Unit)
        every { CapyLog.debug(any(), any()) }.returns(Unit)

        database = InMemoryDatabaseProvider.build(accountID)
        feedFixture = FeedFixture(database)
        feedFinder = mockk()
    }

    private fun delegate(channelTimeoutMillis: Long = CHANNEL_TIMEOUT_MILLIS) = LocalAccountDelegate(
        database = database,
        httpClient = httpClient,
        feedFinder = feedFinder,
        preferences = accountPreferences,
        channelTimeoutMillis = channelTimeoutMillis,
        commitPass = { feedIDs, startedAt -> commits.add(feedIDs to startedAt) },
    )

    private fun channelResult(link: String, title: String): RssChannelResult {
        val channel = RssChannel(
            title = title,
            link = link,
            items = listOf(
                rssItemFixture(
                    title = title,
                    link = "$link/article",
                    pubDate = "Mon, 17 Jun 2024 16:41:38 GMT",
                )
            ),
            description = null,
            image = null,
            itunesChannelData = null,
            lastBuildDate = null,
            updatePeriod = null,
        )

        return RssChannelResult(channel = channel, conditionalGet = ConditionalGetInfo.EMPTY)
    }

    private fun storedFeedIDs(): List<String> = ArticleRecords(database).byStatus.all(
        status = ArticleStatus.UNREAD,
        limit = 100,
        offset = 0,
        sortOrder = SortOrder.NEWEST_FIRST,
    ).executeAsList().map { it.feedID }

    @Test
    fun passOverManyChannelsCommitsThePassMarkOnce() = runTest {
        val urls = (1..6).map { "https://example.com/feed-$it" }
        urls.forEach { url -> feedFixture.create(feedID = url, feedURL = url) }

        val fetches = ConcurrentHashMap<String, Int>()

        urls.forEach { url ->
            coEvery { feedFinder.fetch(url = url, conditionalGet = any()) } coAnswers {
                fetches.merge(url, 1, Int::plus)

                Result.success(channelResult(link = url, title = "Feed $url"))
            }
        }

        val delegate = delegate()

        delegate.refresh(ArticleFilter.default())

        // Every channel of the pass was fetched...
        assertEquals(urls.toSet(), fetches.keys)

        // ...and the pass mark was written once for the whole pass, carrying every channel it
        // covered: `commitRefreshPass` keeps the marks of the channels the pass brought nothing to,
        // so the caller does not have to know which ones brought something.
        assertEquals(1, commits.size)
        assertEquals(urls.toSet(), commits.first().first.toSet())
        assertEquals(6, commits.first().first.size)
    }

    @Test
    fun progressIsCalledAtMostOncePerInterval() = runTest {
        val urls = (1..6).map { "https://example.com/feed-$it" }
        urls.forEach { url -> feedFixture.create(feedID = url, feedURL = url) }

        urls.forEach { url ->
            coEvery { feedFinder.fetch(url = url, conditionalGet = any()) }
                .returns(Result.success(channelResult(link = url, title = "Feed $url")))
        }

        var progressCalls = 0
        val delegate = delegate()

        delegate.refresh(ArticleFilter.default(), onProgress = { progressCalls++ })

        // Six channels answered in a few milliseconds: the first one notifies, the rest fall inside
        // the 1.5 s interval and are dropped. Without the throttle this would be six.
        assertEquals(1, progressCalls)
    }

    @Test
    fun aChannelThatNeverAnswersIsCutOffAtItsDeadline() = runTest {
        val slow = "https://example.com/slow"
        val fast = "https://example.com/fast"
        feedFixture.create(feedID = slow, feedURL = slow)
        feedFixture.create(feedID = fast, feedURL = fast)

        val attempts = ConcurrentHashMap<String, Int>()

        coEvery { feedFinder.fetch(url = slow, conditionalGet = any()) } coAnswers {
            attempts.merge(slow, 1, Int::plus)

            // A channel that hangs: no answer, no failure, just the socket sitting there.
            delay(30_000)

            Result.success(channelResult(link = slow, title = "Slow"))
        }

        coEvery { feedFinder.fetch(url = fast, conditionalGet = any()) } coAnswers {
            attempts.merge(fast, 1, Int::plus)

            Result.success(channelResult(link = fast, title = "Fast"))
        }

        // A short deadline so the test does not sit for eight seconds: the point is that the pass
        // ends at the deadline instead of at the hanging channel.
        val delegate = delegate(channelTimeoutMillis = 200L)

        val elapsed = measureTimeMillis {
            delegate.refresh(ArticleFilter.default())
        }

        // The pass ended at the deadline, not when the slow channel finally answered thirty seconds
        // later. Had the timeout been swallowed by `refreshFeed`'s catch, this would have taken
        // thirty seconds.
        assertTrue(elapsed < 5_000, "the pass waited for the slow channel: $elapsed ms")

        // Both channels were tried; the one that answered was not held back by the one that did not.
        assertEquals(1, attempts[fast])
        assertEquals(1, attempts[slow])

        // Nothing was written for the channel that timed out — no conditional GET, so the next pass
        // fetches it in full.
        assertNull(FeedRecords(database).findConditionalGet(slow).etag)
        assertNull(FeedRecords(database).findConditionalGet(slow).lastModified)
    }

    @Test
    fun aChannelWhoseNameDidNotResolveIsTriedOnceMore() = runTest {
        val flaky = "https://example.com/flaky"
        feedFixture.create(feedID = flaky, feedURL = flaky)

        var attempts = 0

        coEvery { feedFinder.fetch(url = flaky, conditionalGet = any()) } coAnswers {
            attempts += 1

            if (attempts == 1) {
                Result.failure(UnknownHostException("example.com"))
            } else {
                Result.success(channelResult(link = flaky, title = "Flaky"))
            }
        }

        val delegate = delegate()

        val elapsed = measureTimeMillis {
            delegate.refresh(ArticleFilter.default())
        }

        // Tried once more, and the second try stored its article.
        assertEquals(2, attempts)
        assertEquals(listOf(flaky), storedFeedIDs())

        // The retry waited before its second try — the pass took at least the retry delay.
        assertTrue(elapsed >= UNKNOWN_HOST_RETRY_DELAY_MILLIS, "retry did not wait: $elapsed ms")
    }

    @Test
    fun aChannelThatKeepsFailingIsNotTriedAThirdTime() = runTest {
        val dead = "https://example.com/dead"
        feedFixture.create(feedID = dead, feedURL = dead)

        var attempts = 0

        coEvery { feedFinder.fetch(url = dead, conditionalGet = any()) } coAnswers {
            attempts += 1

            Result.failure(UnknownHostException("example.com"))
        }

        val delegate = delegate()

        delegate.refresh(ArticleFilter.default())

        assertEquals(2, attempts)
        assertTrue(storedFeedIDs().isEmpty())
        assertNull(FeedRecords(database).findConditionalGet(dead).etag)
    }

    @Test
    fun aPassThatBringsNothingStillCommitsOnce() = runTest {
        val url = "https://example.com/quiet"
        feedFixture.create(feedID = url, feedURL = url)

        coEvery { feedFinder.fetch(url = url, conditionalGet = any()) }.returns(
            Result.success(
                RssChannelResult(channel = null, conditionalGet = ConditionalGetInfo.EMPTY)
            )
        )

        val delegate = delegate()

        delegate.refresh(ArticleFilter.default())

        assertEquals(1, commits.size)
        assertEquals(listOf(url), commits.first().first)
        assertTrue(storedFeedIDs().isEmpty())
    }
}
