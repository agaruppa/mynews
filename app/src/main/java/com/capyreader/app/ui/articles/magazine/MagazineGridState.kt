package com.capyreader.app.ui.articles.magazine

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.paging.compose.LazyPagingItems

/**
 * Mirror of `LazyPagingItems.rememberLazyListState` for the magazine grid.
 *
 * After recreation, LazyPagingItems first returns 0 items, then the cached items. This behavior
 * resets the scroll state, so a distinct state instance is handed out for the empty first frame.
 * More info: https://issuetracker.google.com/issues/177245496.
 */
@Composable
fun <T : Any> LazyPagingItems<T>.rememberLazyGridState(): LazyGridState {
    return when (itemCount) {
        // Return a different LazyGridState instance.
        0 -> remember(this) { LazyGridState(0, 0) }
        // Return rememberLazyGridState (normal case).
        else -> androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    }
}
