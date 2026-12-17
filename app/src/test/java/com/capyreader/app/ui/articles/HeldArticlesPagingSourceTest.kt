package com.capyreader.app.ui.articles

import com.jocmp.capy.Article
import com.jocmp.capy.articles.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.net.URL
import java.time.ZonedDateTime

/**
 * The open list keeps the rows the scroll marked read. The query drops them the moment they are
 * read, and the row vanishing under the reader's finger moved every card below it — the jump the
 * owner reported on 0.5.32 (`mark_read_on_scroll:boundary index=0` → `itemCount=11 → 10`).
 */
class HeldArticlesPagingSourceTest {
    private fun article(id: String, day: Int, read: Boolean = true) = Article(
        id = id,
        feedID = "feed",
        title = id,
        author = null,
        contentHTML = "",
        url = URL("https://example.com/$id"),
        summary = "",
        imageURL = null,
        updatedAt = ZonedDateTime.parse("2026-12-${day.toString().padStart(2, '0')}T10:00:00Z"),
        publishedAt = ZonedDateTime.parse("2026-12-${day.toString().padStart(2, '0')}T10:00:00Z"),
        read = read,
        starred = false,
    )

    /** Newest first: c, b, a. */
    private val c = article("c", 3)
    private val b = article("b", 2)
    private val a = article("a", 1)

    @Test
    fun `a row marked read stays at the head of the list instead of disappearing`() {
        val merged = mergeHeldArticles(
            page = listOf(b, a),
            held = listOf(c),
            sortOrder = SortOrder.NEWEST_FIRST,
            isHead = true,
        )

        assertEquals(listOf("c", "b", "a"), merged.map { it.id })
    }

    @Test
    fun `a row held in the middle of the page keeps its place`() {
        val merged = mergeHeldArticles(
            page = listOf(c, a),
            held = listOf(b),
            sortOrder = SortOrder.NEWEST_FIRST,
            isHead = true,
        )

        assertEquals(listOf("c", "b", "a"), merged.map { it.id })
    }

    @Test
    fun `a row the page still has is not drawn twice`() {
        val merged = mergeHeldArticles(
            page = listOf(c, b, a),
            held = listOf(c, b),
            sortOrder = SortOrder.NEWEST_FIRST,
            isHead = true,
        )

        assertEquals(listOf("c", "b", "a"), merged.map { it.id })
    }

    @Test
    fun `the last row of the list stays when the query returns nothing`() {
        val merged = mergeHeldArticles(
            page = emptyList(),
            held = listOf(c),
            sortOrder = SortOrder.NEWEST_FIRST,
            isHead = true,
        )

        assertEquals(listOf("c"), merged.map { it.id })
    }

    @Test
    fun `a page further down does not pull the held head in front of it`() {
        val merged = mergeHeldArticles(
            page = listOf(a),
            held = listOf(c),
            sortOrder = SortOrder.NEWEST_FIRST,
            isHead = false,
        )

        assertEquals(listOf("a"), merged.map { it.id })
    }

    @Test
    fun `oldest first keeps the same rule in the other direction`() {
        val merged = mergeHeldArticles(
            page = listOf(b, c),
            held = listOf(a),
            sortOrder = SortOrder.OLDEST_FIRST,
            isHead = true,
        )

        assertEquals(listOf("a", "b", "c"), merged.map { it.id })
    }

    @Test
    fun `nothing held leaves the page exactly as the query returned it`() {
        val page = listOf(b, a)

        assertSame(page, mergeHeldArticles(page, emptyList(), SortOrder.NEWEST_FIRST, true))
    }
}
