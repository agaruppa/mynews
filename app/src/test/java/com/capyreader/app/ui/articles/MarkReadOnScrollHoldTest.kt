package com.capyreader.app.ui.articles

import com.jocmp.capy.Article
import com.jocmp.capy.articles.SortOrder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL
import java.time.ZonedDateTime

/**
 * The scroll mark holds the rows BEFORE it writes the statuses. The owner's log on 0.5.34:
 *
 * ```
 * mark_read_on_scroll:marking count=3
 * mark_read_on_scroll:held added=3 held=3
 * mark_read_on_scroll:collect scrolledPastIndex=-1 highWaterMark=2 itemCount=7   ← was 10
 * ```
 *
 * The write invalidates the list query and the pager reloads the page on its own dispatcher, so a
 * hold placed after the write was read too late and the marked rows fell out of the list.
 */
class MarkReadOnScrollHoldTest {
    private fun article(id: String, day: Int, read: Boolean = false) = Article(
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

    /** Newest first: d, c, b, a. */
    private val d = article("d", 4)
    private val c = article("c", 3)
    private val b = article("b", 2)
    private val a = article("a", 1)

    @Test
    fun `the rows are held before the status write, so the reload the write triggers keeps them`() =
        runTest {
            val held = mutableListOf<Article>()
            val events = mutableListOf<String>()
            var pageAfterReload: List<Article> = emptyList()

            val result = holdThenMarkRead(
                articleIDs = listOf(c.id, b.id),
                hold = { ids ->
                    val previous = held.toList()
                    held += ids.map { id -> article(id, day = 3).copy(read = true) }
                    events += "hold"
                    previous
                },
                restore = { previous ->
                    held.clear()
                    held += previous
                    events += "restore"
                },
                markRead = { ids ->
                    events += "write"
                    // The write commits and invalidates the query: the pager reloads right here,
                    // before markAllRead returns to the caller — exactly the race of 0.5.34.
                    pageAfterReload = mergeHeldArticles(
                        page = listOf(d, a),
                        held = held.toList(),
                        sortOrder = SortOrder.NEWEST_FIRST,
                        isHead = true,
                    )
                    assertEquals(listOf(c.id, b.id), ids)
                    Result.success(Unit)
                },
            )

            assertTrue(result.isSuccess)
            assertEquals(listOf("hold", "write"), events)
            assertEquals(listOf("d", "c", "b", "a"), pageAfterReload.map { it.id })
            assertTrue(pageAfterReload.filter { it.id in setOf(c.id, b.id) }.all { it.read })
        }

    @Test
    fun `a failed write puts the held rows back and holds nothing new`() = runTest {
        val before = listOf(d)
        val held = before.toMutableList()
        var restoredTo: List<Article>? = null

        val result = holdThenMarkRead(
            articleIDs = listOf(c.id),
            hold = { ids ->
                val previous = held.toList()
                held += ids.map { article(it, day = 3).copy(read = true) }
                previous
            },
            restore = { previous ->
                restoredTo = previous
                held.clear()
                held += previous
            },
            markRead = { Result.failure(IllegalStateException("database is locked")) },
        )

        assertTrue(result.isFailure)
        assertEquals(before, restoredTo)
        assertEquals(listOf(d.id), held.map { it.id })
    }

    @Test
    fun `nothing to hold still writes the statuses and restores nothing`() = runTest {
        var restored = false
        var written: List<String> = emptyList()

        val result = holdThenMarkRead(
            articleIDs = emptyList(),
            hold = { emptyList() },
            restore = { restored = true },
            markRead = { ids ->
                written = ids
                Result.success(Unit)
            },
        )

        assertTrue(result.isSuccess)
        assertEquals(emptyList<String>(), written)
        assertFalse(restored)
    }
}
