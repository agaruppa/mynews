package com.capyreader.app.ui.articles

/**
 * The index the end-of-list rule marks read, or null when the rule has nothing to do.
 *
 * 0.5.46: mark-read-on-scroll used to mark only the row that had just left the top of the list
 * (`firstVisibleItemIndex - 1`). The last screen of articles never leaves the top, so the last
 * rows of a list — and of the magazine grid, which uses the very same rule — stayed unread no
 * matter how far the reader scrolled; the footer existed only to give the list room to keep
 * scrolling. The rule closes that gap: once the list cannot move forward any more, the remainder
 * up to the last row is marked, on the same high-water mark.
 *
 * A list that never scrolled is left alone. [firstVisibleItemIndex] stays at zero for a list that
 * fits the screen, and a short list must not be marked read just because there is nothing to
 * scroll: the reader has not read it.
 */
fun endOfListMarkIndex(
    itemCount: Int,
    canScrollForward: Boolean,
    firstVisibleItemIndex: Int,
    highWaterMark: Int,
): Int? {
    if (canScrollForward) return null
    if (itemCount <= 0) return null
    if (firstVisibleItemIndex <= 0) return null

    val lastIndex = itemCount - 1

    if (highWaterMark >= lastIndex) return null

    return lastIndex
}
