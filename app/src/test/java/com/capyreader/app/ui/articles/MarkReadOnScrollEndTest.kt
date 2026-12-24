package com.capyreader.app.ui.articles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The end-of-list rule of mark-read-on-scroll: the list that can no longer move forward marks the
 * remainder up to its last row, on the same high-water mark.
 */
class MarkReadOnScrollEndTest {
    @Test
    fun `the end of a scrolled list marks its last row`() {
        assertEquals(
            29,
            endOfListMarkIndex(
                itemCount = 30,
                canScrollForward = false,
                firstVisibleItemIndex = 26,
                highWaterMark = 25,
            )
        )
    }

    @Test
    fun `a list that can still move forward marks nothing`() {
        assertNull(
            endOfListMarkIndex(
                itemCount = 30,
                canScrollForward = true,
                firstVisibleItemIndex = 12,
                highWaterMark = 11,
            )
        )
    }

    @Test
    fun `a list that never scrolled marks nothing`() {
        // A short list fits the screen: canScrollForward is false from the first frame, and the
        // reader has not read a single row of it.
        assertNull(
            endOfListMarkIndex(
                itemCount = 3,
                canScrollForward = false,
                firstVisibleItemIndex = 0,
                highWaterMark = -1,
            )
        )
    }

    @Test
    fun `an empty list marks nothing`() {
        assertNull(
            endOfListMarkIndex(
                itemCount = 0,
                canScrollForward = false,
                firstVisibleItemIndex = 4,
                highWaterMark = 3,
            )
        )
    }

    @Test
    fun `the same end is not marked twice`() {
        assertNull(
            endOfListMarkIndex(
                itemCount = 30,
                canScrollForward = false,
                firstVisibleItemIndex = 26,
                highWaterMark = 29,
            )
        )
    }

    @Test
    fun `a short grid that scrolled past its first row marks the last card`() {
        // The magazine grid with two cards: one row of cards plus the footer, so the list cannot
        // move forward while the second card is still the last thing the reader has seen.
        assertEquals(
            1,
            endOfListMarkIndex(
                itemCount = 2,
                canScrollForward = false,
                firstVisibleItemIndex = 1,
                highWaterMark = -1,
            )
        )
    }
}
