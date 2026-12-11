package com.capyreader.app.ui.articles.magazine

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.paging.compose.LazyPagingItems

/**
 * Mirror of `LazyPagingItems.rememberLazyListState` for the magazine grid.
 *
 * After recreation, LazyPagingItems first returns 0 items, then the cached items. This behavior
 * resets the scroll state, so a distinct state instance is handed out for the empty first frame.
 * More info: https://issuetracker.google.com/issues/177245496.
 *
 * The restored scroll position is stored under its own saveable key: switching between the list
 * and the magazine view must not overwrite the position of the other presentation.
 */
@Composable
fun <T : Any> LazyPagingItems<T>.rememberLazyGridState(): LazyGridState {
    return when (itemCount) {
        // Return a different LazyGridState instance.
        0 -> remember(this) { LazyGridState(0, 0) }
        // Return rememberLazyGridState (normal case).
        else -> rememberSaveable(key = MAGAZINE_GRID_STATE_KEY, saver = LazyGridState.Saver) {
            LazyGridState()
        }
    }
}

private const val MAGAZINE_GRID_STATE_KEY = "magazine_grid_state"
