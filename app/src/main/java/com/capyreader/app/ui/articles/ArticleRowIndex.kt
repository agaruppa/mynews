package com.capyreader.app.ui.articles

/**
 * The article index a row draws, or null when the paging snapshot no longer holds it.
 *
 * [positions] is measured once per composition from the paging snapshot of that moment (see
 * [positionsVisibleForNotes]), while a row is read again later, when the list measures it: this call
 * is [position] in the list against [itemCount], the size of the snapshot right now. A translation
 * pass, a refresh or a page arriving replaces the snapshot in between, and a row whose index fell
 * off the end used to index the snapshot blindly — `articles[81]` over a snapshot of 81 items closes
 * the app with `IndexOutOfBoundsException: Index: 81, Size: 81`. Every read of a row goes through
 * this check, so a row the snapshot no longer holds draws as a placeholder instead.
 */
internal fun drawnRowIndex(positions: List<Int>, position: Int, itemCount: Int): Int? {
    val index = positions.getOrNull(position) ?: return null

    return index.takeIf { it in 0 until itemCount }
}
