package com.capyreader.app.ui.articles

import com.jocmp.capy.Article
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL
import java.time.ZonedDateTime

/**
 * The owner's rule: "Список для чтения" holds what he saved for later, matched to the articles by
 * address. Nothing about the age of an article takes it out of the list, and nothing on this side
 * asks about a quota — the candidates the list is built from read the whole history with the daily
 * quota ignored (`readLaterCandidates`), and [readLaterArticles] only keeps the saved addresses.
 */
class ReadLaterLogicTest {
    @Test
    fun `a saved article older than thirty days is in the list`() {
        val old = article(id = "old", published = "2026-10-01T09:00:00Z")

        val list = readLaterArticles(
            candidates = listOf(old),
            savedURLs = listOf("https://example.com/old"),
        )

        assertEquals("a saved article does not expire", listOf("old"), list.map { it.id })
    }

    @Test
    fun `an old article that was not saved is not in the list`() {
        val saved = article(id = "saved", published = "2026-10-01T09:00:00Z")
        val other = article(id = "other", published = "2026-10-02T09:00:00Z")

        val list = readLaterArticles(
            candidates = listOf(saved, other),
            savedURLs = listOf("https://example.com/saved"),
        )

        assertEquals(listOf("saved"), list.map { it.id })
    }

    @Test
    fun `a saved address with no article left is not invented`() {
        val list = readLaterArticles(
            candidates = listOf(article(id = "other")),
            savedURLs = listOf("https://example.com/gone"),
        )

        assertTrue(list.isEmpty())
    }

    @Test
    fun `the saved page and the article it was saved from are one entry`() {
        val article = article(id = "article")
        val page = article(id = "page", readLater = true)

        val list = readLaterArticles(
            candidates = listOf(page, article),
            savedURLs = listOf("https://example.com/article"),
            savedPageFeedIDs = setOf(READ_LATER_FEED_ID),
        )

        assertEquals(
            "the channel's article is the row of the list, the saved page is its fallback",
            listOf("article"),
            list.map { it.id },
        )
    }

    @Test
    fun `only the saved page is left when its article is gone`() {
        val page = article(id = "page", url = "https://example.com/article", readLater = true)

        val list = readLaterArticles(
            candidates = listOf(page),
            savedURLs = listOf("https://example.com/article"),
            savedPageFeedIDs = setOf(READ_LATER_FEED_ID),
        )

        assertEquals(listOf("page"), list.map { it.id })
    }

    @Test
    fun `the address is compared without its trailing slash`() {
        val candidate = article(id = "candidate", url = "https://example.com/candidate/")

        val list = readLaterArticles(
            candidates = listOf(candidate),
            savedURLs = listOf("https://example.com/candidate"),
        )

        assertEquals(listOf("candidate"), list.map { it.id })
    }

    @Test
    fun `the list is ordered by publication date, newest first`() {
        val older = article(id = "older", published = "2026-10-01T09:00:00Z")
        val newer = article(id = "newer", published = "2026-11-20T09:00:00Z")

        val list = readLaterArticles(
            candidates = listOf(older, newer),
            savedURLs = listOf("https://example.com/older", "https://example.com/newer"),
        )

        assertEquals(listOf("newer", "older"), list.map { it.id })
    }

    @Test
    fun `nothing saved is an empty list`() {
        val candidate = article(id = "candidate")

        assertTrue(readLaterArticles(listOf(candidate), emptyList()).isEmpty())
        assertTrue(readLaterArticles(emptyList(), listOf("https://example.com/candidate")).isEmpty())
    }

    private companion object {
        /** The feed the saved pages are written into — `feeds.read_later = 1`. */
        const val READ_LATER_FEED_ID = "read-later"
    }

    private fun article(
        id: String,
        title: String = "Title $id",
        published: String = "2026-11-20T09:00:00Z",
        url: String = "https://example.com/$id",
        readLater: Boolean = false,
    ) = Article(
        id = id,
        feedID = if (readLater) READ_LATER_FEED_ID else "A",
        title = title,
        author = null,
        contentHTML = "",
        url = URL(url),
        summary = "",
        imageURL = null,
        updatedAt = ZonedDateTime.parse(published),
        publishedAt = ZonedDateTime.parse(published),
        read = false,
        starred = false,
        feedName = if (readLater) "Saved for Later" else "Feed A",
        isReadLater = readLater,
    )
}
