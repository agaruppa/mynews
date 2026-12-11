package com.capyreader.app.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ML Kit takes about five thousand characters in one request, so a long block is sent in pieces. The
 * pieces have to add up to the block itself, and a cut must land on a boundary the reader would
 * recognise rather than in the middle of a word.
 */
class MlKitChunkingTest {
    @Test
    fun shortTextIsOneChunk() {
        assertEquals(listOf("Short text."), textChunks("Short text."))
    }

    @Test
    fun longTextIsSplitIntoPiecesUnderTheLimit() {
        val text = (1..2000).joinToString(separator = " ") { "word$it" }

        val chunks = textChunks(text = text, limit = 1000)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 1000 })
        assertEquals(text, chunks.joinToString(separator = ""))
    }

    @Test
    fun piecesEndAtSentenceThenWordBoundaries() {
        val text = "Первое предложение. Второе предложение. Третье."

        val chunks = textChunks(text = text, limit = 20)

        assertTrue(chunks.all { it.length <= 20 })
        assertEquals(text, chunks.joinToString(separator = ""))
        assertTrue(chunks.dropLast(1).all { it.endsWith(" ") })
    }

    @Test
    fun textWithoutSpacesIsCutAtTheLimit() {
        val text = "а".repeat(250)

        val chunks = textChunks(text = text, limit = 100)

        assertEquals(3, chunks.size)
        assertEquals(text, chunks.joinToString(separator = ""))
    }

    @Test
    fun aTextOverTwoThousandCharactersIsCutIntoPiecesAndJoinsBackWithoutLosingAWord() {
        // P8a, requirement C: a long text is sent in pieces on sentence boundaries and the pieces
        // add up to the text itself — no word lost, no word glued to its neighbour.
        val sentences = (1..200).map { "Sentence number $it of the story." }
        val text = sentences.joinToString(separator = " ")

        assertTrue(text.length > 2000)

        val chunks = textChunks(text)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= MAX_TRANSLATION_CHUNK })
        assertEquals(text, chunks.joinToString(separator = ""))
        assertEquals(text.split(" "), chunks.joinToString(separator = "").split(" "))
        assertTrue(chunks.dropLast(1).all { it.endsWith(" ") })
    }

    @Test
    fun defaultLimitStaysUnderTheMlKitCeiling() {
        assertTrue(MAX_TRANSLATION_CHUNK <= 4000)

        val text = "а".repeat(MAX_TRANSLATION_CHUNK * 2)

        assertEquals(2, textChunks(text).size)
    }
}
