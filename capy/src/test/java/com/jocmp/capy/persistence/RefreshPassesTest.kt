package com.jocmp.capy.persistence

import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.ArticleFixture
import com.jocmp.capy.fixtures.FeedFixture
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The journal issue is cut per channel: a pass over one channel must not push the other channels out
 * of the issue, and a pass that brings nothing empties only the channels it covered.
 */
class RefreshPassesTest {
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
    fun refreshingOneChannelKeepsTheOtherChannelsInTheIssue() {
        val first = feedFixture.create(feedURL = "https://example.com/first")
        val second = feedFixture.create(feedURL = "https://example.com/second")

        // One pass over both channels: a single stamp, written to each of the channels it covers.
        val firstPass = 1_000L
        articleRecords.startRefreshPass(
            feedIDs = listOf(first.id, second.id),
            startedAtMillis = firstPass,
        )

        val firstBatchArticle = articleFixture.create(feed = first, fetchedAt = firstPass + 1)
        val secondBatchArticle = articleFixture.create(feed = second, fetchedAt = firstPass + 1)

        assertEquals(
            setOf(firstBatchArticle.id, secondBatchArticle.id),
            articleRecords.journalCurrentBatch().keys,
        )

        // The next pass covers the second channel only — the first channel was not refreshed.
        val secondPass = 5_000L
        articleRecords.startRefreshPass(feedIDs = listOf(second.id), startedAtMillis = secondPass)
        val secondLaterArticle = articleFixture.create(feed = second, fetchedAt = secondPass + 1)

        val batch = articleRecords.journalCurrentBatch().keys

        assertTrue(
            batch.contains(firstBatchArticle.id),
            "the channel nobody refreshed keeps its batch in the issue",
        )
        assertTrue(batch.contains(secondLaterArticle.id), "the refreshed channel brings its new batch")
        assertFalse(
            batch.contains(secondBatchArticle.id),
            "the refreshed channel starts from its own new pass, not from the old one",
        )
    }

    @Test
    fun aPassThatBringsNothingEmptiesOnlyTheChannelsItCovered() {
        val quiet = feedFixture.create(feedURL = "https://example.com/quiet")
        val busy = feedFixture.create(feedURL = "https://example.com/busy")

        articleRecords.startRefreshPass(
            feedIDs = listOf(quiet.id, busy.id),
            startedAtMillis = 1_000L,
        )
        val quietArticle = articleFixture.create(feed = quiet, fetchedAt = 1_001L)
        val busyArticle = articleFixture.create(feed = busy, fetchedAt = 1_001L)

        // A second pass over the quiet channel brings nothing at all.
        articleRecords.startRefreshPass(feedIDs = listOf(quiet.id), startedAtMillis = 9_000L)

        val batch = articleRecords.journalCurrentBatch().keys

        assertFalse(batch.contains(quietArticle.id), "the covered channel's issue is empty")
        assertTrue(batch.contains(busyArticle.id), "the untouched channel keeps its batch")
    }
}
