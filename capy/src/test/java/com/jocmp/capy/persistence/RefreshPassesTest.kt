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
 * The journal issue is cut per channel, and the boundary is the start of the last pass over that
 * channel that actually brought it articles: a pass over one channel must not push the other
 * channels out of the issue, and a pass that brings nothing must not empty the channel it covered —
 * the defect 0.5.43 fixes.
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

        // One pass over both channels: a single stamp, and each channel brought its own article.
        val firstPass = 1_000L
        val firstBatchArticle = articleFixture.create(feed = first, fetchedAt = firstPass + 1)
        val secondBatchArticle = articleFixture.create(feed = second, fetchedAt = firstPass + 1)
        articleRecords.commitRefreshPass(
            feedIDs = listOf(first.id, second.id),
            startedAtMillis = firstPass,
        )

        assertEquals(
            setOf(firstBatchArticle.id, secondBatchArticle.id),
            articleRecords.journalCurrentBatch().keys,
        )

        // The next pass covers the second channel only — the first channel was not refreshed — and
        // it brings that channel a new article.
        val secondPass = 5_000L
        val secondLaterArticle = articleFixture.create(feed = second, fetchedAt = secondPass + 1)
        articleRecords.commitRefreshPass(feedIDs = listOf(second.id), startedAtMillis = secondPass)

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

    /**
     * The defect: a pass that comes back with nothing used to move the mark of the channel it
     * covered, so that channel's part of the issue turned empty while the sidebar still counted its
     * unread articles. The mark now stays at the last pass that brought something.
     */
    @Test
    fun aPassThatBringsNothingLeavesTheChannelBatchAsItWas() {
        val quiet = feedFixture.create(feedURL = "https://example.com/quiet")
        val busy = feedFixture.create(feedURL = "https://example.com/busy")

        val quietArticle = articleFixture.create(feed = quiet, fetchedAt = 1_001L)
        val busyArticle = articleFixture.create(feed = busy, fetchedAt = 1_001L)
        articleRecords.commitRefreshPass(
            feedIDs = listOf(quiet.id, busy.id),
            startedAtMillis = 1_000L,
        )

        // A second pass over the quiet channel brings nothing at all: no article arrived at or
        // after the moment it began.
        articleRecords.commitRefreshPass(feedIDs = listOf(quiet.id), startedAtMillis = 9_000L)

        val batch = articleRecords.journalCurrentBatch().keys

        assertTrue(
            batch.contains(quietArticle.id),
            "the channel whose pass brought nothing keeps its batch — the issue is not empty",
        )
        assertTrue(batch.contains(busyArticle.id), "the untouched channel keeps its batch")
        assertEquals(
            1_000L,
            articleRecords.refreshPassMarks()[quiet.id],
            "the mark stays at the start of the last pass that brought articles",
        )
    }

    /** A pass that does bring an article moves the boundary, and the previous batch falls out. */
    @Test
    fun aPassThatBringsArticlesMovesTheBoundary() {
        val feed = feedFixture.create(feedURL = "https://example.com/feed")

        val first = articleFixture.create(feed = feed, fetchedAt = 2_000L)
        articleRecords.commitRefreshPass(feedIDs = listOf(feed.id), startedAtMillis = 1_000L)
        assertEquals(setOf(first.id), articleRecords.journalCurrentBatch().keys)

        val second = articleFixture.create(feed = feed, fetchedAt = 4_000L)
        articleRecords.commitRefreshPass(feedIDs = listOf(feed.id), startedAtMillis = 3_000L)

        assertEquals(setOf(second.id), articleRecords.journalCurrentBatch().keys)
        assertEquals(3_000L, articleRecords.refreshPassMarks()[feed.id])
    }

    /**
     * The residue 0.5.44 clears: version 0.5.42 wrote a pass mark for a refresh that brought
     * nothing, and that row survived the upgrade to 0.5.43, which stopped writing such marks. A mark
     * that no article backs is not a mark — the channel is in the issue in full and the archive is
     * not given its history. The row is still in the table; it is the read side that ignores it.
     */
    @Test
    fun aMarkThatNoArticleBacksIsNotAMark() {
        val feed = feedFixture.create(feedURL = "https://example.com/stale")

        val older = articleFixture.create(feed = feed, fetchedAt = 1_001L)
        val newer = articleFixture.create(feed = feed, fetchedAt = 1_002L)

        // The raw write 0.5.42 made at the start of a pass that came back with nothing: a stamp past
        // every arrival in the channel.
        articleRecords.startRefreshPass(feedIDs = listOf(feed.id), startedAtMillis = 9_000L)

        assertEquals(
            setOf(older.id, newer.id),
            articleRecords.journalCurrentBatch().keys,
            "a mark nothing backs is read as no mark: the channel is in the issue in full",
        )
        assertTrue(
            articleRecords.refreshPassMarks().isEmpty(),
            "the archive is not told about a mark nothing backs, so the history stays in the list",
        )
    }

    /**
     * A channel that never brought anything — never refreshed in this database, or only ever
     * refreshed with an empty result — is the current issue in full, the same rule the list queries
     * follow for a channel with no mark. The per-feed limit of the issue still caps how much of it
     * the journal shows.
     */
    @Test
    fun aChannelWithNoMarkIsInTheIssueInFull() {
        val feed = feedFixture.create(feedURL = "https://example.com/unmarked")
        val article = articleFixture.create(feed = feed, fetchedAt = 1_001L)

        assertEquals(setOf(article.id), articleRecords.journalCurrentBatch().keys)
        assertTrue(articleRecords.refreshPassMarks().isEmpty())
    }
}
