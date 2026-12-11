package com.jocmp.capy.translation

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The one chunker every engine uses: pieces never longer than the limit, cut on sentence boundaries,
 * and the pieces put back together are the text itself.
 */
class SentenceChunkerTest {
    @Test
    fun aShortTextIsOneChunk() {
        assertEquals(listOf("Short text."), SentenceChunker.chunk(text = "Short text."))
    }

    @Test
    fun aLongTextIsCutOnSentenceBoundaries() {
        val text = (1..400).joinToString(separator = " ") { "Sentence number $it of the story." }

        val chunks = SentenceChunker.chunk(text = text, limit = 500)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 500 })
        assertEquals(text, chunks.joinToString(separator = ""))
        assertTrue(chunks.dropLast(1).all { it.trimEnd().endsWith(".") })
    }

    @Test
    fun aSentenceLongerThanTheLimitIsCutAtASpace() {
        val text = (1..300).joinToString(separator = " ") { "word$it" }

        val chunks = SentenceChunker.chunk(text = text, limit = 200)

        assertTrue(chunks.all { it.length <= 200 })
        assertEquals(text, chunks.joinToString(separator = ""))
        assertTrue(chunks.dropLast(1).all { it.endsWith(" ") })
    }

    @Test
    fun aTextWithoutSpacesIsCutAtTheLimit() {
        val text = "а".repeat(250)

        val chunks = SentenceChunker.chunk(text = text, limit = 100)

        assertEquals(3, chunks.size)
        assertEquals(text, chunks.joinToString(separator = ""))
    }

    @Test
    fun theGoogleLimitIsThreeThousandFiveHundred() {
        assertEquals(3_500, SentenceChunker.MAX_CHARS)

        val text = "ab ".repeat(2_000)

        val chunks = SentenceChunker.chunk(text = text)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= SentenceChunker.MAX_CHARS })
        assertEquals(text, chunks.joinToString(separator = ""))
    }

    @Test
    fun anEmptyTextIsNoPieceOfWork() {
        assertEquals(listOf(""), SentenceChunker.chunk(text = ""))
    }
}
