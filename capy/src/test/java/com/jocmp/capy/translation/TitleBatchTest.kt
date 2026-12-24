package com.jocmp.capy.translation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 0.5.31: a batch of list lines travels as one title plus one paragraph per line, and comes back
 * the same way. The text of a headline is never markup — a `&` or a `<` in it has to be the
 * character it was, or the cache would hold a line the list never shows.
 */
class TitleBatchTest {
    @Test
    fun `every line after the first is one paragraph`() {
        val html = TitleBatch.html(listOf("Second headline", "Третий заголовок"))

        assertEquals("<p>Second headline</p><p>Третий заголовок</p>", html)
        assertEquals(listOf("Second headline", "Третий заголовок"), TitleBatch.parts(html, 2))
    }

    @Test
    fun `a line of characters that look like markup comes back as it was`() {
        val lines = listOf("AT&T buys <b>Bell</b>", "5 > 3 & 2 < 4")

        val html = TitleBatch.html(lines)

        assertEquals(listOf("AT&T buys <b>Bell</b>", "5 > 3 & 2 < 4"), TitleBatch.parts(html, 2))
    }

    @Test
    fun `an answer with another number of paragraphs is no answer at all`() {
        val html = TitleBatch.html(listOf("One", "Two"))

        assertNull(TitleBatch.parts(html, 3))
        assertNull(TitleBatch.parts(html, 1))
    }

    @Test
    fun `nothing to read back for a batch of one`() {
        assertEquals(emptyList(), TitleBatch.parts("", 0))
    }
}
