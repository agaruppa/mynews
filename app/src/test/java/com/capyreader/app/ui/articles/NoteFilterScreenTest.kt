package com.capyreader.app.ui.articles

import com.jocmp.capy.Article
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What the screen draws: the note filter drops the rows themselves from the plain list, the journal
 * and the magazine grid, an all-hidden load comes back whole, and the way back is offered by the one
 * function both the row menu and the reader's menu ask.
 */
class NoteFilterScreenTest {
    private val now: ZonedDateTime = ZonedDateTime.parse("2026-11-22T09:00:00Z")

    private fun article(
        id: String = "1",
        summary: String = "",
    ) = Article(
        id = id,
        feedID = "feed",
        title = "A note",
        author = null,
        contentHTML = "",
        url = null,
        summary = summary,
        imageURL = null,
        updatedAt = now,
        publishedAt = now,
        read = false,
        starred = false,
    )

    private fun note(id: String, length: Int) = article(id = id, summary = "<p>${"я".repeat(length)}</p>")

    private val shortNotes = NoteFilterSettings(
        hideShort = true,
        threshold = ShortNoteThreshold.EIGHT_HUNDRED,
    )

    @Test
    fun `the plain list drops the position of a hidden note`() {
        val load = listOf(note("long", 900), note("short", 10), note("long2", 900))

        assertEquals(listOf(0, 2), visibleNotePositions(load, shortNotes))
    }

    @Test
    fun `the journal drops a hidden row`() {
        val issue = listOf(
            JournalRow(article = note("long", 900), themeName = ""),
            JournalRow(article = note("short", 10), themeName = ""),
        )

        val drawn = issue.filterHiddenNotes(shortNotes) { row: JournalRow -> row.article }

        assertEquals(listOf("long"), drawn.map { it.article.id })
    }

    @Test
    fun `a load with every note hidden comes back whole`() {
        val load = listOf(note("short", 10), note("shorter", 5))

        assertEquals(listOf(0, 1), visibleNotePositions(load, shortNotes))

        val issue = load.map { JournalRow(article = it, themeName = "") }
        assertEquals(2, issue.filterHiddenNotes(shortNotes) { row: JournalRow -> row.article }.size)
    }

    @Test
    fun `a placeholder keeps its position`() {
        val load = listOf<Article?>(note("long", 900), null, note("short", 10))

        assertEquals(listOf(0, 1), visibleNotePositions(load, shortNotes))
    }

    @Test
    fun `the note the reader draws offers the way back`() {
        val hidden = note("short", 10)

        // The reader always has the article at hand, so the row filter has nothing to drop here.
        assertEquals(NoteFilterMenuEntry.SHOW_AGAIN, noteFilterMenuEntry(shortNotes, hidden))
        assertEquals(
            NoteFilterMenuEntry.HIDE_LIKE_THIS,
            noteFilterMenuEntry(NoteFilterSettings(), note("medium", 300)),
        )
        assertNull(
            "a note no offered length would hide offers nothing",
            noteFilterMenuEntry(NoteFilterSettings(), note("long", 900)),
        )
    }
}
