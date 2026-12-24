package com.capyreader.app.ui.articles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The list measures its rows against one paging snapshot and reads them against the snapshot that
 * is current later. A translation pass, a refresh or a page landing replaces it in between, and the
 * row whose index fell off the end used to close the app: the field crash of 0.5.10 was
 * `IndexOutOfBoundsException: Index: 81, Size: 81` read inside `LazyPagingItems.get`.
 */
class ArticleRowIndexTest {
    /** The rows measured when the snapshot held 82 articles, 0..81. */
    private val positions = (0 until 82).toList()

    /** The same snapshot after it lost its last article. */
    private val snapshot = (0 until 81).toList()

    @Test
    fun `a row the snapshot still holds keeps its article`() {
        assertEquals(0, drawnRowIndex(positions, 0, snapshot.size))
        assertEquals(80, drawnRowIndex(positions, 80, snapshot.size))
    }

    @Test
    fun `a row the snapshot lost draws as a placeholder instead of reading past the end`() {
        assertNull(drawnRowIndex(positions, 81, snapshot.size))

        // The read the list did before the fix, kept here as the reproduction: the same two facts,
        // the index measured over 82 rows and a snapshot of 81, indexed blindly. In the app the
        // snapshot is an ItemSnapshotList and the message was "Index: 81, Size: 81"; here the plain
        // backing list names the same numbers.
        val thrown = runCatching { snapshot[positions[81]] }.exceptionOrNull()

        assertTrue(thrown is IndexOutOfBoundsException)
        assertTrue(thrown?.message.orEmpty().contains("81"))
    }

    @Test
    fun `a shrunken snapshot still draws every row it has`() {
        val drawn = positions.indices.mapNotNull { drawnRowIndex(positions, it, snapshot.size) }

        assertEquals(81, drawn.size)
        assertEquals(snapshot, drawn)
    }

    @Test
    fun `a position outside the measured rows draws nothing`() {
        assertNull(drawnRowIndex(positions, 82, snapshot.size + 1))
        assertNull(drawnRowIndex(positions, -1, snapshot.size))
    }

    @Test
    fun `a snapshot that lost the article a filtered position points at draws nothing for it`() {
        // What the note filter measures: rows 0, 2 and 3 of four articles.
        val filtered = listOf(0, 2, 3)

        assertEquals(3, drawnRowIndex(filtered, 2, 4))
        assertNull(drawnRowIndex(filtered, 2, 3))
    }
}
