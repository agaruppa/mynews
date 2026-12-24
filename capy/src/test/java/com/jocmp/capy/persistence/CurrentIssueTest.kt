package com.jocmp.capy.persistence

import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.ArticleFixture
import com.jocmp.capy.fixtures.FeedFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The reading journal ("what arrived in the current issue") is derived from
 * `refresh_passes` plus the arrival stamps of the articles behind each mark.
 *
 * These tests pin the three rules that keep the journal and the counters
 * honest after the marks stopped being a correlated `NOT EXISTS` per article:
 *
 * - a mark that no article backs is not a mark,
 * - an empty pass changes nothing,
 * - a pass that brings articles pushes the previous batch out of the issue,
 *   no matter whether the mark is written before or after its articles arrive.
 */
class CurrentIssueTest {
    private lateinit var database: Database
    private lateinit var articleRecords: ArticleRecords
    private lateinit var feedFixture: FeedFixture
    private lateinit var articleFixture: ArticleFixture

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("777")
        articleRecords = ArticleRecords(database)
        feedFixture = FeedFixture(database)
        articleFixture = ArticleFixture(database)
    }

    @Test
    fun aMarkThatNoArticleBacksIsNotAMark() {
        val feed = feedFixture.create()
        val first = articleFixture.create(feed = feed, fetchedAt = 1_001L)
        val second = articleFixture.create(feed = feed, fetchedAt = 1_002L)

        articleRecords.startRefreshPass(listOf(feed.id), 9_000L)

        assertEquals(
            setOf(first.id, second.id),
            articleRecords.journalCurrentBatch().keys,
            "a mark ahead of every arrival stamp must not hide the articles",
        )
    }

    @Test
    fun anEmptyPassLeavesTheIssueAlone() {
        val feed = feedFixture.create()
        val article = articleFixture.create(feed = feed, fetchedAt = 2_000L)

        articleRecords.commitRefreshPass(listOf(feed.id), 1_000L)
        assertEquals(setOf(article.id), articleRecords.journalCurrentBatch().keys)

        articleRecords.commitRefreshPass(listOf(feed.id), 9_000L)

        assertEquals(
            setOf(article.id),
            articleRecords.journalCurrentBatch().keys,
            "a pass that brought nothing must not empty the journal",
        )
    }

    @Test
    fun aNewPassPushesThePreviousBatchOut() {
        val feed = feedFixture.create()
        val previous = articleFixture.create(feed = feed, fetchedAt = 1_000L)

        articleRecords.commitRefreshPass(listOf(feed.id), 1_000L)
        val current = articleFixture.create(feed = feed, fetchedAt = 2_000L)
        articleRecords.commitRefreshPass(listOf(feed.id), 2_000L)

        val journal = articleRecords.journalCurrentBatch()

        assertTrue(journal.containsKey(current.id), "the new arrival is in the issue")
        assertFalse(journal.containsKey(previous.id), "the previous batch is archive")
    }

    @Test
    fun aMarkWrittenBeforeItsArticlesStillPushesThePreviousBatchOut() {
        val feed = feedFixture.create()
        val previous = articleFixture.create(feed = feed, fetchedAt = 1_000L)

        articleRecords.commitRefreshPass(listOf(feed.id), 1_000L)
        articleRecords.startRefreshPass(listOf(feed.id), 3_000L)
        val current = articleFixture.create(feed = feed, fetchedAt = 4_000L)

        val journal = articleRecords.journalCurrentBatch()

        assertTrue(journal.containsKey(current.id))
        assertFalse(
            journal.containsKey(previous.id),
            "the mark became backed when the arrival stamp overtook it",
        )
    }

    @Test
    fun anArticleWithNoArrivalStampStaysInTheIssue() {
        val feed = feedFixture.create()
        val dated = articleFixture.create(feed = feed, fetchedAt = 2_000L)
        articleRecords.commitRefreshPass(listOf(feed.id), 1_000L)

        val undated = articleFixture.create(feed = feed, fetchedAt = null)

        assertFalse(
            articleRecords.journalCurrentBatch().containsKey(undated.id),
            "the journal is sorted by arrival stamp, an undated article has none",
        )
        assertTrue(articleRecords.journalCurrentBatch().containsKey(dated.id))
    }

    @Test
    fun theCounterCountsOnlyTheCurrentIssue() = runBlocking {
        val feed = feedFixture.create()
        val previous = articleFixture.create(feed = feed, fetchedAt = 1_000L, read = false)
        val current = articleFixture.create(feed = feed, fetchedAt = 2_000L, read = false)

        articleRecords.commitRefreshPass(listOf(feed.id), 2_000L)

        val counts = articleRecords.countAll(status = ArticleStatus.UNREAD).first()

        assertEquals(
            1,
            counts[feed.id],
            "the badge counts what the list shows: the current issue only",
        )
        assertTrue(articleRecords.journalCurrentBatch().containsKey(current.id))
        assertFalse(articleRecords.journalCurrentBatch().containsKey(previous.id))
    }

    @Test
    fun theBadgeFollowsTheJournalWhenTheMarkMoves() = runBlocking {
        val feed = feedFixture.create()
        articleFixture.create(feed = feed, fetchedAt = 1_000L, read = false)
        articleRecords.commitRefreshPass(listOf(feed.id), 1_000L)

        val second = articleFixture.create(feed = feed, fetchedAt = 2_000L, read = false)
        articleRecords.commitRefreshPass(listOf(feed.id), 2_000L)

        assertEquals(1, articleRecords.countAll(status = ArticleStatus.UNREAD).first()[feed.id])
        assertTrue(articleRecords.journalCurrentBatch().containsKey(second.id))
    }
}
