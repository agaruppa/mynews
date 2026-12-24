package com.jocmp.capy.persistence

import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.RandomUUID
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.common.TimeHelpers.nowUTC
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.FeedFixture
import com.jocmp.capy.quotaDayFor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M6's local search: the `LIKE` predicate now reaches `content_html`, but only from three
 * characters on — a two-letter query stays a title/summary search so it does not scan every body.
 */
class SearchQueryTest {
    private lateinit var database: Database
    private lateinit var articles: ArticleRecords

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("search")
        articles = ArticleRecords(database)
    }

    private fun createArticle(title: String, summary: String, body: String) {
        val id = RandomUUID.generate()
        val feed = FeedFixture(database).create(feedURL = "https://example.com/$id")
        val now = nowUTC().toEpochSecond()

        database.articlesQueries.create(
            id = id,
            feed_id = feed.id,
            title = title,
            author = "Writer",
            content_html = body,
            extracted_content_url = null,
            image_url = null,
            published_at = now,
            quota_day = quotaDayFor(publishedAt = now),
            summary = summary,
            url = "https://example.com/$id",
            enclosure_type = null,
            fetched_at = null,
        )
        database.articlesQueries.createStatus(
            article_id = id,
            updated_at = now,
            read = false,
        )
    }

    private fun search(query: String): List<String> = articles.byStatus.all(
        status = ArticleStatus.ALL,
        query = query,
        limit = 50,
        offset = 0,
        sortOrder = SortOrder.NEWEST_FIRST,
    ).executeAsList().map { it.id }

    @Test
    fun shortQueryDoesNotSearchTheBody() {
        createArticle(title = "Roofing", summary = "A short note", body = "membrane welding details")

        assertTrue(search("me").isEmpty())
    }

    @Test
    fun threeCharacterQueryFindsTheBody() {
        createArticle(title = "Roofing", summary = "A short note", body = "membrane welding details")

        assertEquals(1, search("mem").size)
    }

    @Test
    fun titleAndSummaryStaySearchableBelowTheThreshold() {
        createArticle(title = "Roof report", summary = "TPO walkway", body = "unrelated text")

        assertEquals(1, search("tp").size)
        assertEquals(1, search("roof").size)
    }

    @Test
    fun bodySearchIgnoresCaseAtAnyLength() {
        createArticle(title = "Roofing", summary = "Note", body = "Membrane welding")

        assertEquals(1, search("MEMBRANE").size)
    }

    @Test
    fun savedQueryCountsUnreadFromTheBody() = runTest {
        createArticle(title = "Roofing", summary = "Note", body = "membrane welding details")
        createArticle(title = "Other", summary = "Note", body = "nothing to see")

        SavedSearchRecords(database).upsert(id = "saved-1", name = "Membrane", query = "membrane")

        val counts = articles
            .countAllBySavedSearch(status = ArticleStatus.UNREAD)
            .first { it.containsKey("saved-1") }

        assertEquals(1L, counts["saved-1"])
    }
}
