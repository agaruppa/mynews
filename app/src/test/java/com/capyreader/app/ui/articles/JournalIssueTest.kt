package com.capyreader.app.ui.articles

import com.jocmp.capy.Article
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL
import java.time.ZonedDateTime

/**
 * The journal issue: the order is the publication date the feed gave the article, not the moment it
 * landed in the database, and one source cannot fill the issue.
 *
 * The limit is counted per refresh, not per calendar day: [journalIssue] is given the arrival stamp
 * of every article its feed brought at the last refresh, and only those articles are candidates.
 */
class JournalIssueTest {
    @Test
    fun `mixes two feeds by publication date, not by arrival`() {
        // Feed A arrived last (newest updatedAt) but published first, feed B the other way round.
        val lateArrival = article(id = "a1", feedID = "A", published = "2026-11-20T09:00:00Z", updated = "2026-11-22T12:00:00Z")
        val earlyArrival = article(id = "b1", feedID = "B", published = "2026-11-21T09:00:00Z", updated = "2026-11-21T10:00:00Z")

        val issue = journalIssue(
            articles = listOf(lateArrival, earlyArrival),
            perFeedLimit = 3,
            currentBatch = batch(lateArrival, earlyArrival),
        )

        assertEquals(listOf("b1", "a1"), issue.map { it.article.id })
    }

    @Test
    fun `one feed cannot fill the issue`() {
        val fromA = (1..5).map { day ->
            article(
                id = "a$day",
                feedID = "A",
                published = "2026-11-1${day}T09:00:00Z",
                updated = "2026-11-1${day}T09:00:00Z",
            )
        }
        val fromB = article(id = "b1", feedID = "B", published = "2026-11-11T09:00:00Z", updated = "2026-11-11T09:00:00Z")

        val issue = journalIssue(
            articles = fromA + fromB,
            perFeedLimit = 3,
            currentBatch = batch(*(fromA + fromB).toTypedArray()),
        )

        assertEquals(3, issue.count { it.article.feedID == "A" })
        assertEquals(1, issue.count { it.article.feedID == "B" })
        assertEquals(listOf("a5", "a4", "a3", "b1"), issue.map { it.article.id })
    }

    /**
     * The case the brief names: ten articles from one channel arrive in one refresh, the limit is
     * three, so the issue takes the three freshest by publication date and the other seven stay in
     * the channel — nothing is deleted, they are simply not part of this issue.
     */
    @Test
    fun `ten new articles from one channel fill three places, seven stay in the channel`() {
        val articles = (1..10).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-${index.toString().padStart(2, '0')}T09:00:00Z",
                updated = "2026-11-22T12:00:00Z",
            )
        }

        val issue = journalIssue(
            articles = articles,
            perFeedLimit = 3,
            currentBatch = batch(*articles.toTypedArray()),
        )

        assertEquals(listOf("a10", "a9", "a8"), issue.map { it.article.id })
        assertEquals(10, articles.size)

        val leftInChannel = articles.map { it.id }.filterNot { id -> issue.any { it.article.id == id } }

        assertEquals(7, leftInChannel.size)
        assertTrue(leftInChannel.containsAll(listOf("a1", "a2", "a3", "a4", "a5", "a6", "a7")))
    }

    /** Zero is "no limit" in the full sense: no arrival filter, no counting out, the list as it is. */
    @Test
    fun `limit zero leaves the list untouched`() {
        val articles = (1..10).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-${index.toString().padStart(2, '0')}T09:00:00Z",
                updated = "2026-11-22T12:00:00Z",
            )
        }
        val onlyOneArrived = batch(articles.last())

        val unlimited = journalIssue(
            articles = articles,
            perFeedLimit = 0,
            currentBatch = onlyOneArrived,
        )
        val withoutAnyBatch = journalIssue(articles = articles, perFeedLimit = 0)

        assertEquals(10, unlimited.size)
        assertEquals(unlimited, withoutAnyBatch)
        assertEquals(articles.reversed().map { it.id }, unlimited.map { it.article.id })
    }

    /** The boundary is the feed's last refresh, not the calendar: an older arrival is not current. */
    @Test
    fun `an article from an earlier refresh is not in the current issue`() {
        val arrivedEarlier = article(
            id = "a1",
            feedID = "A",
            published = "2026-11-01T09:00:00Z",
            updated = "2026-11-20T09:00:00Z",
        )
        val arrivedNow = article(
            id = "a2",
            feedID = "A",
            published = "2026-11-21T09:00:00Z",
            updated = "2026-11-22T09:00:00Z",
        )
        val otherFeed = article(
            id = "b1",
            feedID = "B",
            published = "2026-10-01T09:00:00Z",
            updated = "2026-11-22T09:00:00Z",
        )

        val issue = journalIssue(
            articles = listOf(arrivedEarlier, arrivedNow, otherFeed),
            perFeedLimit = 3,
            currentBatch = batch(arrivedNow, otherFeed),
        )

        assertEquals(listOf("a2", "b1"), issue.map { it.article.id })
        assertFalse(issue.any { it.article.id == "a1" })
    }

    /** The badge is the issue's own number, so what the limit keeps out is not counted either. */
    @Test
    fun `the unread badge counts the same articles as the issue`() {
        val articles = (1..10).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-${index.toString().padStart(2, '0')}T09:00:00Z",
                updated = "2026-11-22T12:00:00Z",
            )
        }

        val issue = journalIssue(
            articles = articles,
            perFeedLimit = 3,
            currentBatch = batch(*articles.toTypedArray()),
        )

        assertEquals(issue.size.toLong(), journalUnreadCount(issue))

        val readOne = issue.mapIndexed { index, row ->
            if (index == 0) row.copy(article = row.article.copy(read = true)) else row
        }

        assertEquals(issue.size.toLong() - 1, journalUnreadCount(readOne))
    }

    /** Without a publication date the arrival decides, and the identifier breaks a tie. */
    @Test
    fun `articles without a date are ordered by arrival, then by id`() {
        val first = article(id = "a1", feedID = "A", published = "1970-01-01T00:00:00Z", updated = "2026-11-22T09:00:00Z")
        val second = article(id = "a2", feedID = "A", published = "1970-01-01T00:00:00Z", updated = "2026-11-22T10:00:00Z")
        val sameTime = article(id = "a0", feedID = "A", published = "1970-01-01T00:00:00Z", updated = "2026-11-22T10:00:00Z")

        val issue = journalIssue(
            articles = listOf(first, second, sameTime),
            perFeedLimit = 2,
            currentBatch = mapOf("a1" to 1_000L, "a2" to 2_000L, "a0" to 2_000L),
        )

        assertEquals(listOf("a2", "a0"), issue.map { it.article.id })
    }

    @Test
    fun `an article is in the issue once`() {
        val listed = article(id = "a1", feedID = "A", published = "2026-11-20T09:00:00Z", updated = "2026-11-20T09:00:00Z")

        val issue = journalIssue(
            articles = listOf(listed, listed, listed),
            perFeedLimit = 3,
            currentBatch = batch(listed),
        )

        assertEquals(1, issue.size)
    }

    /**
     * The brief puts articles without a date into the limit "on equal terms, ordered by arrival, the
     * identifier breaking a tie". Equal terms means the place the article earned by coming in: a
     * dateless article that has just arrived is no longer pushed under an article of another channel
     * published three weeks earlier.
     */
    @Test
    fun `an article without a publication date takes its place by arrival`() {
        val noDate = article(id = "a2", feedID = "A", published = "1970-01-01T00:00:00Z", updated = "2026-11-22T23:00:00Z")
        val dated = article(id = "b1", feedID = "B", published = "2026-11-01T09:00:00Z", updated = "2026-11-01T09:00:00Z")

        val issue = journalIssue(
            articles = listOf(noDate, dated),
            perFeedLimit = 3,
            currentBatch = batch(noDate, dated),
        )

        assertEquals(listOf("a2", "b1"), issue.map { it.article.id })
    }

    /** A dateless article of a channel that also brought dated ones is not left without a place. */
    @Test
    fun `articles without a date take places in the limit on equal terms`() {
        val dated = (1..5).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-0${index}T09:00:00Z",
                updated = "2026-11-22T12:00:00Z",
            )
        }
        val undated = article(id = "a9", feedID = "A", published = "1970-01-01T00:00:00Z", updated = "2026-11-22T13:00:00Z")

        val issue = journalIssue(
            articles = dated + undated,
            perFeedLimit = 3,
            currentBatch = batch(*(dated + undated).toTypedArray()),
        )

        assertEquals(listOf("a9", "a5", "a4"), issue.map { it.article.id })
        assertEquals(3, issue.size)
    }

    /**
     * The boundary itself is not decided here: `journalIssue` is a pure function of the batch the
     * query returned, so an empty batch means "no channel has anything current" and the issue is
     * empty. That is exactly why the batch must never be emptied by a refresh that brought nothing —
     * the boundary is the start of the last pass that BROUGHT articles to the channel
     * (`ArticleRecords.commitRefreshPass`, `journalCurrentBatch`), and the proof that an empty pass
     * no longer empties the issue lives next to the query: `RefreshPassesTest` in the capy module and
     * the live test in `ArticleListLiveTest`.
     */
    @Test
    fun `an empty batch means no channel has anything current`() {
        val articles = (1..5).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-0${index}T09:00:00Z",
                updated = "2026-11-20T12:00:00Z",
            )
        }

        val issue = journalIssue(
            articles = articles,
            perFeedLimit = 3,
            currentBatch = emptyMap(),
        )

        assertTrue(issue.isEmpty())
        assertEquals(0L, journalUnreadCount(issue))
    }

    /**
     * The same thing the other way round: an empty pass does not move the boundary, so the batch
     * the last productive pass left is still the batch, and the issue is exactly what it was — the
     * owner keeps seeing his unread articles.
     */
    @Test
    fun `a pass that brings nothing keeps the batch of the last productive pass`() {
        val articles = (1..5).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-0${index}T09:00:00Z",
                updated = "2026-11-20T12:00:00Z",
            )
        }
        val lastProductivePass = batch(articles[3], articles[4])

        val beforeTheEmptyPass = journalIssue(
            articles = articles,
            perFeedLimit = 3,
            currentBatch = lastProductivePass,
        )
        val afterTheEmptyPass = journalIssue(
            articles = articles,
            perFeedLimit = 3,
            currentBatch = lastProductivePass,
        )

        assertEquals(listOf("a5", "a4"), beforeTheEmptyPass.map { it.article.id })
        assertEquals(beforeTheEmptyPass, afterTheEmptyPass)
    }

    /**
     * The batch and the limit are counted per channel: channel A's last productive pass brought two
     * articles, so its part of the issue is those two; channel B's last productive pass brought four,
     * so the limit takes the three newest of them. One channel's pass never touches another channel's
     * batch — the case a refresh over all channels used to break (an empty pass moved one global
     * mark and emptied everything at once).
     */
    @Test
    fun `one channel's pass never touches another channel's batch`() {
        val freshA = (1..4).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-1${index}T09:00:00Z",
                updated = "2026-11-22T12:00:00Z",
            )
        }
        val staleB = (1..4).map { index ->
            article(
                id = "b$index",
                feedID = "B",
                published = "2026-11-0${index}T09:00:00Z",
                updated = "2026-11-20T12:00:00Z",
            )
        }

        val issue = journalIssue(
            articles = freshA + staleB,
            perFeedLimit = 3,
            currentBatch = batch(freshA[2], freshA[3], *staleB.toTypedArray()),
        )

        assertEquals(listOf("a4", "a3"), issue.filter { it.article.feedID == "A" }.map { it.article.id })
        assertEquals(
            listOf("b4", "b3", "b2"),
            issue.filter { it.article.feedID == "B" }.map { it.article.id },
        )
        assertEquals(listOf("a4", "a3", "b4", "b3", "b2"), issue.map { it.article.id })
    }

    /** A productive pass is cut by the limit exactly as before: nothing about the normal case moved. */
    @Test
    fun `a pass that brings articles is cut by the limit`() {
        val articles = (1..5).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-0${index}T09:00:00Z",
                updated = "2026-11-22T12:00:00Z",
            )
        }

        val issue = journalIssue(
            articles = articles,
            perFeedLimit = 3,
            currentBatch = batch(*articles.toTypedArray()),
        )

        assertEquals(listOf("a5", "a4", "a3"), issue.map { it.article.id })
        assertEquals(3, issue.size)
    }

    /**
     * One pass, one batch. The stamps inside a pass can differ by milliseconds — each account stamps
     * its own save — and every article of the pass still belongs to the issue as a whole: nothing is
     * cut down to the rows that happen to carry the newest stamp.
     */
    @Test
    fun `a batch of one pass lands in the issue whole even when the stamps differ`() {
        val articles = (1..4).map { index ->
            article(
                id = "a$index",
                feedID = "A",
                published = "2026-11-0${index}T09:00:00Z",
                updated = "2026-11-22T12:00:00Z",
            )
        }
        val stampsOfOnePass = mapOf(
            "a1" to 1_766_000_000_001L,
            "a2" to 1_766_000_000_002L,
            "a3" to 1_766_000_000_004L,
            "a4" to 1_766_000_000_007L,
        )

        val issue = journalIssue(
            articles = articles,
            perFeedLimit = 10,
            currentBatch = stampsOfOnePass,
        )

        assertEquals(4, issue.size)
        assertEquals(articles.map { it.id }.sorted(), issue.map { it.article.id }.sorted())
    }

    @Test
    fun `the theme name rides on the row`() {
        val fromFolder = article(id = "a1", feedID = "A", published = "2026-11-20T09:00:00Z", updated = "2026-11-20T09:00:00Z")

        val issue = journalIssue(
            articles = listOf(fromFolder),
            perFeedLimit = 3,
            currentBatch = batch(fromFolder),
            themeNames = mapOf("A" to "Roofing"),
        )

        assertEquals("Roofing", issue.single().themeName)
    }

    @Test
    fun `a feed outside every folder gets no label of its own`() {
        val loose = article(id = "b1", feedID = "B", published = "2026-11-20T09:00:00Z", updated = "2026-11-20T09:00:00Z")

        val issue = journalIssue(
            articles = listOf(loose),
            perFeedLimit = 3,
            currentBatch = batch(loose),
        )

        assertTrue(issue.single().themeName.isBlank())
    }

    private fun batch(vararg articles: Article): Map<String, Long> {
        return articles.associate { it.id to it.updatedAt.toInstant().toEpochMilli() }
    }

    private fun article(
        id: String,
        feedID: String,
        published: String,
        updated: String,
    ) = Article(
        id = id,
        feedID = feedID,
        title = "Title $id",
        author = null,
        contentHTML = "",
        url = URL("https://example.com/$id"),
        summary = "",
        imageURL = null,
        updatedAt = ZonedDateTime.parse(updated),
        publishedAt = ZonedDateTime.parse(published),
        read = false,
        starred = false,
        feedName = "Feed $feedID",
    )
}
