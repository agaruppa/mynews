package com.capyreader.app.translation

import com.jocmp.capy.translation.HtmlSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P8a, requirement A: the body is translated by its text nodes, not by its block tags. An article
 * whose text lives in `div`s, whose lines are split by `<br>`, or which arrives as a plain-text
 * summary has to yield more than the title, every word of it has to reach an engine, and the answer
 * has to go back into the same node so that the markup and the images of the article survive.
 */
class HtmlBodySegmentsTest {
    @Test
    fun `a body in divs with br lines gives one segment per text node`() {
        val html = "<div class=\"lead\">First line of the story.<br>" +
            "Second line of the story.<br>Third line of the story.</div>"

        val segments = HtmlSegments.parse(html = html, title = "Title")

        val body = segments.segments.filter { it.index != HtmlSegments.TITLE_INDEX }

        assertEquals(3, body.size)
        assertEquals(
            listOf(
                "First line of the story.",
                "Second line of the story.",
                "Third line of the story.",
            ),
            body.map { it.html },
        )
    }

    @Test
    fun `every text of a div body reaches the engine and comes back into its own node`() {
        val html = "<div>First line of the story.<br>Second line of the story.</div>"

        val segments = HtmlSegments.parse(html = html, title = "Title")

        val translations = segments.segments
            .filter { it.index != HtmlSegments.TITLE_INDEX }
            .associate { it.index to "ПЕРЕВОД ${it.html}" }

        val merged = segments.merge(translations)

        assertTrue(merged.html.contains("ПЕРЕВОД First line of the story."))
        assertTrue(merged.html.contains("ПЕРЕВОД Second line of the story."))
        // The <br> that splits the lines is still there.
        assertTrue(merged.html.contains("<br>"))
        assertTrue(merged.html.startsWith("<div>"))
    }

    @Test
    fun `the markup and the pictures of the body are untouched`() {
        val html = "<div><p>Above the picture</p>" +
            "<img src=\"https://example.com/photo.jpg\">" +
            "<p>Below <a href=\"https://example.com/full\">the picture</a></p></div>"

        val segments = HtmlSegments.parse(html = html)

        val merged = segments.merge(
            segments.segments.associate { it.index to "ПЕРЕВОД ${it.html}" }
        )

        assertTrue(merged.html.contains("<img src=\"https://example.com/photo.jpg\">"))
        assertTrue(merged.html.contains("<a href=\"https://example.com/full\">"))
        assertTrue(merged.html.contains("ПЕРЕВОД Above the picture"))
        assertTrue(merged.html.contains("ПЕРЕВОД Below"))
        assertTrue(merged.html.contains("ПЕРЕВОД the picture"))
    }

    @Test
    fun `a plain text summary is one body segment`() {
        val segments = HtmlSegments.parse(html = "A summary without a single tag.", title = "Title")

        assertEquals(2, segments.segments.size)
        assertEquals("A summary without a single tag.", segments.segments.last().html)
    }
}
