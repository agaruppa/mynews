package com.capyreader.app.ui.articles

import com.jocmp.capy.Article
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleNoteFilterTest {
    private val now: ZonedDateTime = ZonedDateTime.parse("2026-11-22T09:00:00Z")

    private class FakeStore(var settings: NoteFilterSettings = NoteFilterSettings.default) : NoteFilterStore {
        override fun read(): NoteFilterSettings = settings

        override fun write(settings: NoteFilterSettings) {
            this.settings = settings
        }
    }

    private fun article(
        id: String = "1",
        contentHTML: String = "",
        summary: String = "",
    ) = Article(
        id = id,
        feedID = "feed",
        title = "A note",
        author = null,
        contentHTML = contentHTML,
        url = null,
        summary = summary,
        imageURL = null,
        updatedAt = now,
        publishedAt = now,
        read = false,
        starred = false,
    )

    /** A note of exactly [length] plain characters, laid out over three paragraphs. */
    private fun noteOfThreeLines(length: Int = 220): Article {
        val paragraphs = 3
        val separators = paragraphs - 1
        val base = (length - separators) / paragraphs
        val sizes = MutableList(paragraphs) { base }
        sizes[paragraphs - 1] = length - separators - base * separators

        val html = sizes.joinToString(separator = "") { count -> "<p>${"а".repeat(count)}</p>" }

        return article(id = "short", contentHTML = html)
    }

    @Test
    fun `a note of 220 characters in three lines survives the filter off and the 200 threshold`() {
        val note = noteOfThreeLines(220)

        assertEquals(220, note.noteTextLength())

        assertFalse(NoteFilterSettings.default.hides(note))
        assertFalse(NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.TWO_HUNDRED).hides(note))
        assertTrue(NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.FOUR_HUNDRED).hides(note))
        assertTrue(NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.EIGHT_HUNDRED).hides(note))
    }

    @Test
    fun `a note of two or three lines is not lost at the soft 200 threshold`() {
        val half = List(20) { "слово" }.joinToString(" ")
        val twoLines = article(contentHTML = "<p>$half</p><p>$half</p>")
        val settings = NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.TWO_HUNDRED)
        val length = twoLines.noteTextLength()

        assertTrue("a note of $length characters", length in 150..300)
        assertFalse(settings.hides(twoLines))
        assertEquals(listOf(twoLines), listOf(twoLines).filterHiddenNotes(settings))
    }

    @Test
    fun `an article of one image and a bare link has no text and is hidden by the no text switch`() {
        val pictureOnly = article(
            contentHTML = """
                <figure>
                    <img src="https://example.com/photo.jpg" alt="A photo of the site">
                    <figcaption>Photo: the crew</figcaption>
                </figure>
                <p><a href="https://example.com/story">https://example.com/story</a></p>
            """.trimIndent()
        )

        assertEquals(0, pictureOnly.noteTextLength())
        assertTrue(NoteFilterSettings(hideWithoutText = true).hides(pictureOnly))
        assertFalse(NoteFilterSettings.default.hides(pictureOnly))
    }

    @Test
    fun `the menu tap turns the switch on and the note leaves the list`() {
        val store = FakeStore()
        val actions = NoteFilterActions(store)
        val note = noteOfThreeLines(220)
        val long = article(id = "long", contentHTML = "<p>${"б".repeat(900)}</p>")
        val load = listOf(note, long)

        val previous = actions.hideLikeThis(note)

        assertNotNull(previous)
        assertTrue(store.settings.hideShort)
        assertEquals(ShortNoteThreshold.FOUR_HUNDRED, store.settings.threshold)
        assertEquals(listOf(long), load.filterHiddenNotes(store.settings))

        actions.undo(previous!!)

        assertEquals(NoteFilterSettings.default, store.settings)
        assertEquals(load, load.filterHiddenNotes(store.settings))
    }

    @Test
    fun `clearing the switch in the settings brings the note back`() {
        val store = FakeStore(NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.FOUR_HUNDRED))
        val note = noteOfThreeLines(220)
        val long = article(id = "long", contentHTML = "<p>${"б".repeat(900)}</p>")

        assertEquals(listOf(long), listOf(note, long).filterHiddenNotes(store.settings))

        store.settings = store.settings.copy(hideShort = false)

        assertEquals(listOf(note, long), listOf(note, long).filterHiddenNotes(store.settings))
    }

    @Test
    fun `show again takes the note back and the menu reports what to undo`() {
        val store = FakeStore()
        val actions = NoteFilterActions(store)
        val picture = article(id = "photo", contentHTML = "<img src=\"https://example.com/a.jpg\">")

        actions.hideLikeThis(picture)

        assertTrue(store.settings.hideWithoutText)
        assertTrue(actions.hides(picture))

        val previous = actions.showAgain(picture)

        assertNotNull(previous)
        assertFalse(store.settings.hideWithoutText)
        assertFalse(actions.hides(picture))
    }

    @Test
    fun `a note longer than the longest length cannot be hidden by the length switch`() {
        val actions = NoteFilterActions(FakeStore())
        val long = article(contentHTML = "<p>${"в".repeat(1200)}</p>")

        assertNull(actions.hideLikeThis(long))
        assertNull(NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.EIGHT_HUNDRED).thresholdHiding(1200))
    }

    @Test
    fun `eight notes - empty, short and the boundary itself - are dropped or kept`() {
        fun note(length: Int) = article(id = "n$length", summary = "<p>${"я".repeat(length)}</p>")

        val picture = article(id = "photo", summary = "<img src=\"https://example.com/a.jpg\">")

        // The length is the one the list already shows: the summary, never a fetch of the article.
        assertEquals(0, picture.noteTextLength())
        assertEquals(200, note(200).noteTextLength())

        val noText = NoteFilterSettings(hideWithoutText = true)
        val at200 = NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.TWO_HUNDRED)
        val at400 = NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.FOUR_HUNDRED)
        val at800 = NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.EIGHT_HUNDRED)

        // 1. A note of one picture and no text is hidden by its own switch.
        assertTrue("picture", noText.hides(picture))
        // 2. The length switch hides it as well: it has nought characters.
        assertTrue("picture by length", at200.hides(picture))
        // 3. One character under the picked length is short.
        assertTrue("199 at 200", at200.hides(note(199)))
        // 4. Exactly the picked length passes - the boundary itself is not short.
        assertFalse("200 at 200", at200.hides(note(200)))
        // 5. Two hundred and twenty characters pass at 200.
        assertFalse("220 at 200", at200.hides(note(220)))
        // 6. The same note is short at 400.
        assertTrue("220 at 400", at400.hides(note(220)))
        // 7. Exactly 400 passes at 400 and is short at 800.
        assertFalse("400 at 400", at400.hides(note(400)))
        assertTrue("400 at 800", at800.hides(note(400)))
        // 8. Exactly 800 passes at 800.
        assertFalse("800 at 800", at800.hides(note(800)))
    }

    @Test
    fun `a fresh install hides nothing at all`() {
        val settings = NoteFilterSettings.default

        assertFalse(settings.hideWithoutText)
        assertFalse(settings.hideShort)
        assertFalse(settings.isOn)
        assertEquals(ShortNoteThreshold.TWO_HUNDRED, settings.threshold)

        val load = listOf(
            article(id = "photo", summary = "<img src=\"https://example.com/a.jpg\">"),
            article(id = "one", summary = "<p>я</p>"),
            noteOfThreeLines(220),
        )

        load.forEach { assertFalse("hidden on a fresh install: ${it.id}", settings.hides(it)) }
        assertEquals(load, load.filterHiddenNotes(settings))
    }

    @Test
    fun `a hidden note stays in the load and opens by its own id`() {
        val hidden = noteOfThreeLines(220)
        val long = article(id = "long", summary = "<p>${"б".repeat(900)}</p>")
        val load = listOf(hidden, long)
        val settings = NoteFilterSettings(hideShort = true, threshold = ShortNoteThreshold.FOUR_HUNDRED)

        // The list drops it...
        assertEquals(listOf(long), load.filterHiddenNotes(settings))

        // ...the load it was drawn from is left whole, and the reader - which opens an article by
        // its id and never asks the filter - still has the note and its text to show.
        assertEquals(2, load.size)
        assertEquals(hidden, load.firstOrNull { it.id == hidden.id })
        assertEquals(220, load.first { it.id == hidden.id }.noteTextLength())
    }

    @Test
    fun `a load the filter would empty is shown whole`() {
        val picture = article(id = "photo", contentHTML = "<img src=\"https://example.com/a.jpg\">")

        assertEquals(listOf(picture), listOf(picture).filterHiddenNotes(NoteFilterSettings(hideWithoutText = true)))
        assertTrue(emptyList<Article>().filterHiddenNotes(NoteFilterSettings(hideWithoutText = true)).isEmpty())
    }
}
