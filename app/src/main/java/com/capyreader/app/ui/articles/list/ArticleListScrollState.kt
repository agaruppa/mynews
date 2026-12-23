@file:OptIn(ExperimentalFoundationApi::class)

package com.capyreader.app.ui.articles.list

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember

/**
 * The slice of `LazyListState` / `LazyGridState` that the article list behaviours rely on.
 *
 * Both states expose the same members but share no common type, so the effects that drive
 * mark-read-on-scroll, the new-articles button, the jump-to-top app bar reset and
 * scroll-to-selected take this interface instead of a concrete state. The magazine grid then
 * reuses the very same logic with only the state type swapped.
 */
@Stable
interface ArticleListScrollState {
    val firstVisibleItemIndex: Int
    val firstVisibleItemScrollOffset: Int
    val isScrollInProgress: Boolean
    val maxVisibleItemSize: Int

    /**
     * Whether the list can still move forward, i.e. whether there is anything left below the
     * viewport. 0.5.46: the mark-read-on-scroll rule that closes the list reads this.
     */
    val canScrollForward: Boolean

    fun firstVisibleItemKey(): Any?

    fun isItemVisible(index: Int): Boolean

    suspend fun scrollToItem(index: Int)

    suspend fun animateScrollToItem(index: Int)

    fun requestScrollToItem(index: Int)
}

@Composable
fun rememberArticleListScrollState(state: LazyListState): ArticleListScrollState {
    return remember(state) { LazyListScrollState(state) }
}

@Composable
fun rememberArticleListScrollState(state: LazyGridState): ArticleListScrollState {
    return remember(state) { LazyGridScrollState(state) }
}

private class LazyListScrollState(
    private val state: LazyListState,
) : ArticleListScrollState {
    override val firstVisibleItemIndex: Int
        get() = state.firstVisibleItemIndex

    override val firstVisibleItemScrollOffset: Int
        get() = state.firstVisibleItemScrollOffset

    override val isScrollInProgress: Boolean
        get() = state.isScrollInProgress

    override val maxVisibleItemSize: Int
        get() = state.layoutInfo.visibleItemsInfo.map { it.size }.maxOrNull() ?: 0

    override val canScrollForward: Boolean
        get() = state.canScrollForward

    override fun firstVisibleItemKey(): Any? = state.layoutInfo.visibleItemsInfo.firstOrNull()?.key

    override fun isItemVisible(index: Int): Boolean =
        state.layoutInfo.visibleItemsInfo.any { it.index == index }

    override suspend fun scrollToItem(index: Int) = state.scrollToItem(index)

    override suspend fun animateScrollToItem(index: Int) = state.animateScrollToItem(index)

    override fun requestScrollToItem(index: Int) = state.requestScrollToItem(index)
}

private class LazyGridScrollState(
    private val state: LazyGridState,
) : ArticleListScrollState {
    override val firstVisibleItemIndex: Int
        get() = state.firstVisibleItemIndex

    override val firstVisibleItemScrollOffset: Int
        get() = state.firstVisibleItemScrollOffset

    override val isScrollInProgress: Boolean
        get() = state.isScrollInProgress

    override val maxVisibleItemSize: Int
        get() = state.layoutInfo.visibleItemsInfo.map { it.size.height }.maxOrNull() ?: 0

    override val canScrollForward: Boolean
        get() = state.canScrollForward

    override fun firstVisibleItemKey(): Any? = state.layoutInfo.visibleItemsInfo.firstOrNull()?.key

    override fun isItemVisible(index: Int): Boolean =
        state.layoutInfo.visibleItemsInfo.any { it.index == index }

    override suspend fun scrollToItem(index: Int) = state.scrollToItem(index)

    override suspend fun animateScrollToItem(index: Int) = state.animateScrollToItem(index)

    override fun requestScrollToItem(index: Int) = state.requestScrollToItem(index)
}
