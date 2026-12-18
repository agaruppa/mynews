package com.capyreader.app.ui.articles

import com.jocmp.capy.Article

/**
 * The order a scroll mark works in: hold the rows, then write the statuses.
 *
 * The status write invalidates the list query and the pager reloads the page at once, on its own
 * dispatcher — before this coroutine gets another turn. Holding after the write (0.5.34 and
 * earlier) left that reload reading the previous held rows: the rows the scroll had just marked
 * were not in the page, and the list lost them under the reader's finger
 * (`mark_read_on_scroll:collect ... itemCount` 10 → 7, 16 → 9, 20 → 9).
 *
 * [hold] puts the rows into the open list and returns the held rows as they were before it; a
 * failed write hands that back to [restore], so the list is left as it was and nothing stays dimmed
 * as read that the database did not take.
 */
internal suspend fun holdThenMarkRead(
    articleIDs: List<String>,
    hold: suspend (List<String>) -> List<Article>,
    restore: (List<Article>) -> Unit,
    markRead: suspend (List<String>) -> Result<Unit>,
): Result<Unit> {
    val previous = hold(articleIDs)

    val result = markRead(articleIDs)

    if (result.isFailure) {
        restore(previous)
    }

    return result
}
