package com.capyreader.app.ui.archive

import com.capyreader.app.preferences.ArchiveRetention
import com.capyreader.app.ui.articles.TranslatedLines
import com.capyreader.app.ui.articles.toItem
import com.jocmp.capy.Article
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL
import java.time.Instant
import java.time.ZonedDateTime

/**
 * The owner's rule: a refresh marks the previous issue read instead of sending it to the archive at
 * once, and the archive takes a displaced article only after the day of [ARCHIVE_GRACE_HOURS] — a
 * day counted from the article's own arrival (`fetchedAt`), never from the channel's pass mark —
 * and never an article the owner starred or saved to the read-later list.
 *
 * The archive is a view over the rows the list already holds, so these tests work on articles: an
 * article that arrived before its channel's last refresh pass is displaced, and its arrival stamp
 * is the moment its day starts. The pass mark only says who is displaced: it is passed as "a pass
 * that has just run" wherever the test is about the day itself.
 */
class ArchiveLogicTest {
    private val now = Instant.parse("2026-11-22T12:00:00Z")

    @Test
    fun `a displaced article is not archived while its own day lasts`() {
        val displaced = article(id = "displaced", fetchedHoursAgo = 2)

        val archive = archiveArticles(
            articles = listOf(displaced),
            currentBatch = emptySet(),
            passMarks = passJustRan(),
            now = now,
        )

        assertTrue("the article is younger than its day", archive.isEmpty())
    }

    @Test
    fun `a displaced article is archived a day after it arrived, however recent the pass`() {
        val displaced = article(id = "displaced", fetchedHoursAgo = 25)

        val archive = archiveArticles(
            articles = listOf(displaced),
            currentBatch = emptySet(),
            passMarks = passJustRan(),
            now = now,
        )

        assertEquals(
            "a pass every few minutes must not hold the archive back",
            listOf("displaced"),
            archive.map { it.id },
        )
    }

    @Test
    fun `a starred article is never archived`() {
        val starred = article(id = "starred", starred = true, fetchedHoursAgo = 25)

        val archive = archiveArticles(
            articles = listOf(starred),
            currentBatch = emptySet(),
            passMarks = passJustRan(),
            now = now,
        )

        assertTrue("the owner asked to keep it", archive.isEmpty())
    }

    @Test
    fun `an article saved to the read later list is never archived`() {
        val saved = article(id = "saved", url = "https://example.com/saved", fetchedHoursAgo = 25)
        val other = article(id = "other", url = "https://example.com/other", fetchedHoursAgo = 25)

        val archive = archiveArticles(
            articles = listOf(saved, other),
            currentBatch = emptySet(),
            passMarks = passJustRan(),
            now = now,
            readLaterURLs = setOf("https://example.com/saved"),
        )

        assertEquals(listOf("other"), archive.map { it.id })
    }

    @Test
    fun `the saved address is compared without its trailing slash`() {
        val saved = article(id = "saved", url = "https://example.com/saved/", fetchedHoursAgo = 25)

        val archive = archiveArticles(
            articles = listOf(saved),
            currentBatch = emptySet(),
            passMarks = passJustRan(),
            now = now,
            readLaterURLs = setOfNotNull(normalizeArticleURL("https://example.com/saved/")),
        )

        assertTrue(archive.isEmpty())
    }

    @Test
    fun `a read article stays out of the archive while its day has not passed`() {
        val read = article(id = "read", read = true, fetchedHoursAgo = 2)

        val archive = archiveArticles(
            articles = listOf(read),
            currentBatch = emptySet(),
            passMarks = passJustRan(),
            now = now,
        )

        assertTrue("reading no longer archives an article at once", archive.isEmpty())
    }

    @Test
    fun `the current issue is never archived, whatever its age`() {
        val fresh = article(id = "fresh", read = true, fetchedHoursAgo = 25)
        val old = article(id = "old", fetchedHoursAgo = 25 * 365)

        val archive = archiveArticles(
            articles = listOf(fresh, old),
            currentBatch = setOf(fresh.id, old.id),
            passMarks = passJustRan(),
            now = now,
        )

        assertTrue(archive.isEmpty())
    }

    @Test
    fun `the previous issue goes to the archive whole, unread articles included`() {
        val newUnread = article(
            id = "new-unread",
            published = "2026-11-21T09:00:00Z",
            fetchedHoursAgo = 1,
        )
        val oldUnread = article(
            id = "old-unread",
            published = "2026-11-20T09:00:00Z",
            fetchedHoursAgo = 25,
        )

        val archive = archiveArticles(
            articles = listOf(newUnread, oldUnread),
            currentBatch = setOf(newUnread.id),
            passMarks = passJustRan(),
            now = now,
        )

        assertEquals(listOf("old-unread"), archive.map { it.id })
    }

    @Test
    fun `a channel that was never refreshed keeps its articles in the list`() {
        val article = article(id = "a1", fetchedHoursAgo = 25)

        val archive = archiveArticles(
            articles = listOf(article),
            currentBatch = emptySet(),
            passMarks = emptyMap(),
            now = now,
        )

        assertTrue(archive.isEmpty())
    }

    @Test
    fun `the archive is ordered by publication date, newest first`() {
        val older = article(
            id = "older",
            published = "2026-11-01T09:00:00Z",
            fetchedHoursAgo = 25,
        )
        val newer = article(
            id = "newer",
            published = "2026-11-20T09:00:00Z",
            fetchedHoursAgo = 25,
        )

        val archive = archiveArticles(
            articles = listOf(older, newer),
            currentBatch = emptySet(),
            passMarks = passJustRan(),
            now = now,
        )

        assertEquals(listOf("newer", "older"), archive.map { it.id })
    }

    @Test
    fun `search ignores case in the original headline`() {
        val hit = article(id = "hit", title = "Flat Roof Leak")
        val miss = article(id = "miss", title = "Boiler Service")

        val found = archiveSearch(listOf(hit, miss), emptyMap(), "flat roof")

        assertEquals(listOf("hit"), found.map { it.id })
    }

    @Test
    fun `search finds an article by its translated headline`() {
        val hit = article(id = "hit", title = "Flat Roof Leak")
        val miss = article(id = "miss", title = "Boiler Service")
        val translated = mapOf(
            "hit" to hit.toItem(TranslatedLines(title = "Протечка плоской кровли"))
        )

        val found = archiveSearch(listOf(hit, miss), translated, "кровли")

        assertEquals(listOf("hit"), found.map { it.id })
    }

    @Test
    fun `an empty search returns the whole archive and a miss returns nothing`() {
        val first = article(id = "first")
        val second = article(id = "second")

        assertEquals(
            listOf("first", "second"),
            archiveSearch(listOf(first, second), emptyMap(), "  ").map { it.id },
        )
        assertTrue(archiveSearch(listOf(first, second), emptyMap(), "nothing like it").isEmpty())
    }

    @Test
    fun `seven days removes the old article and keeps the fresh one`() {
        val old = article(
            id = "old",
            published = "2026-11-01T09:00:00Z",
            fetchedHoursAgo = 25,
        )
        val fresh = article(
            id = "fresh",
            published = "2026-11-20T09:00:00Z",
            fetchedHoursAgo = 25,
        )

        val expired = archiveExpired(listOf(old, fresh), ArchiveRetention.WEEK, now)

        assertEquals(listOf("old"), expired.map { it.id })
    }

    @Test
    fun `never removes nothing`() {
        val old = article(
            id = "old",
            published = "2020-01-01T09:00:00Z",
            fetchedHoursAgo = 25,
        )

        val expired = archiveExpired(
            archive = listOf(old),
            retention = ArchiveRetention.NEVER,
            now = now,
        )

        assertTrue(expired.isEmpty())
    }

    @Test
    fun `the retention takes an unread article of the archive as well`() {
        val oldUnread = article(
            id = "old-unread",
            published = "2026-10-01T09:00:00Z",
            fetchedHoursAgo = 25,
        )
        val archive = archiveArticles(
            articles = listOf(oldUnread),
            currentBatch = emptySet(),
            passMarks = passJustRan(),
            now = now,
        )

        val expired = archiveExpired(archive, ArchiveRetention.MONTH, now)

        assertEquals(listOf("old-unread"), expired.map { it.id })
    }

    /** A pass over channel A that began five minutes before [now] — after every article below it. */
    private fun passJustRan(): Map<String, Long> = mapOf("A" to now.minusSeconds(300L).toEpochMilli())

    /** An arrival stamp [hours] before [now], in the epoch millis the stamps are kept in. */
    private fun hoursAgo(hours: Long): Long = now.minusSeconds(hours * 3600L).toEpochMilli()

    private fun article(
        id: String,
        title: String = "Title $id",
        published: String = "2026-11-20T09:00:00Z",
        read: Boolean = false,
        starred: Boolean = false,
        url: String = "https://example.com/$id",
        fetchedHoursAgo: Long = 25,
    ) = Article(
        id = id,
        feedID = "A",
        title = title,
        author = null,
        contentHTML = "",
        url = URL(url),
        summary = "",
        imageURL = null,
        updatedAt = ZonedDateTime.parse(published),
        publishedAt = ZonedDateTime.parse(published),
        read = read,
        starred = starred,
        feedName = "Feed A",
        fetchedAt = hoursAgo(fetchedHoursAgo),
    )
}
