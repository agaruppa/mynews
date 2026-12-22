package com.capyreader.app.ui.articles

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.jocmp.capy.Article
import com.jocmp.capy.articles.SortOrder

/**
 * The articles the reader already scrolled past in the open list, kept where they were.
 *
 * The list is a paging query over the database: marking a row read in the «Непрочитанные» filter
 * makes the query drop it, and the row vanishes from under the reader's finger — the content below
 * jumps up by one card. The pager cannot be told to keep a row, so this source puts the held rows
 * back into the page the query still returns, in the list's own order.
 *
 * The held rows are the ones above the viewport — the head of the list — so they land in front of
 * the first row the query still has. A page that starts further down keeps its own order; the rows
 * held there are the ones that sort inside that page.
 */
class HeldArticlesPagingSource(
    private val delegate: PagingSource<Int, Article>,
    private val held: () -> List<Article>,
    private val sortOrder: SortOrder,
) : PagingSource<Int, Article>() {
    init {
        // The query invalidates the source it was built for; the pager watches this one instead.
        delegate.registerInvalidatedCallback { invalidate() }
    }

    override val jumpingSupported: Boolean
        get() = delegate.jumpingSupported

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Article> {
        val result = delegate.load(params)

        if (result !is LoadResult.Page) {
            return result
        }

        val merged = mergeHeldArticles(
            page = result.data,
            held = held(),
            sortOrder = sortOrder,
            isHead = (params.key ?: 0) <= 0,
        )

        if (merged === result.data) {
            return result
        }

        return LoadResult.Page(
            data = merged,
            prevKey = result.prevKey,
            nextKey = result.nextKey,
            // 0.5.36: the place of the page in the list travels with it. Without these the pager
            // assumed the page started at the very top and its offsets drifted by the held rows.
            itemsBefore = result.itemsBefore,
            itemsAfter = result.itemsAfter,
        )
    }

    override fun getRefreshKey(state: PagingState<Int, Article>): Int? = delegate.getRefreshKey(state)
}

/**
 * The page the list draws: the rows the query returned with the held rows put back in the list's
 * order. [isHead] says the page starts at the top of the list, the only place a row that sorts
 * before the page's first row belongs; further down such a row belongs to a page that is not
 * loaded yet, and drawing it here would move every row below it.
 *
 * The very same list is returned when nothing is held, so the caller can tell a no-op by identity.
 */
internal fun mergeHeldArticles(
    page: List<Article>,
    held: List<Article>,
    sortOrder: SortOrder,
    isHead: Boolean,
): List<Article> {
    if (held.isEmpty()) {
        return page
    }

    val present = page.mapTo(HashSet(page.size)) { it.id }
    val candidates = held.filter { it.id !in present }

    if (candidates.isEmpty()) {
        return page
    }

    val order = articleOrder(sortOrder)

    if (page.isEmpty()) {
        return if (isHead) candidates.sortedWith(order) else page
    }

    val first = page.first()
    val last = page.last()

    val kept = candidates.filter { candidate ->
        if (order.compare(candidate, first) < 0) isHead else order.compare(candidate, last) <= 0
    }

    if (kept.isEmpty()) {
        return page
    }

    val sorted = kept.sortedWith(order)
    val merged = ArrayList<Article>(page.size + sorted.size)
    var next = 0

    for (item in page) {
        while (next < sorted.size && order.compare(sorted[next], item) < 0) {
            merged += sorted[next]
            next += 1
        }

        merged += item
    }

    while (next < sorted.size) {
        merged += sorted[next]
        next += 1
    }

    return merged
}

/**
 * The order the list is drawn in — the one the queries sort by: newest first means the newest
 * publication on top, ties broken by id.
 */
internal fun articleOrder(sortOrder: SortOrder): Comparator<Article> = Comparator { left, right ->
    val byDate = when (sortOrder) {
        SortOrder.NEWEST_FIRST -> right.publishedAt.compareTo(left.publishedAt)
        SortOrder.OLDEST_FIRST -> left.publishedAt.compareTo(right.publishedAt)
    }

    if (byDate != 0) {
        return@Comparator byDate
    }

    when (sortOrder) {
        SortOrder.NEWEST_FIRST -> right.id.compareTo(left.id)
        SortOrder.OLDEST_FIRST -> left.id.compareTo(right.id)
    }
}
