package com.capyreader.app.ui.articles

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.paging.compose.LazyPagingItems
import com.capyreader.app.common.asState
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.PreferenceNoteFilterStore
import com.jocmp.capy.Article
import kotlinx.coroutines.CoroutineScope

private fun appPreferences(context: android.content.Context) =
    AppPreferences(context.applicationContext)

@Composable
fun rememberNoteFilterActions(): NoteFilterActions {
    val context = LocalContext.current

    return remember(context) {
        NoteFilterActions(PreferenceNoteFilterStore(appPreferences(context)))
    }
}

/** The switches in force right now; the panel and the menu read the same values. */
@Composable
fun rememberNoteFilterSettings(): NoteFilterSettings {
    val context = LocalContext.current
    val preferences = remember(context) { appPreferences(context) }

    val hideWithoutText by preferences.articleListOptions.hideTextlessNotes.asState()
    val hideShort by preferences.articleListOptions.hideShortNotes.asState()
    val threshold by preferences.articleListOptions.shortNoteThreshold.asState()

    return remember(hideWithoutText, hideShort, threshold) {
        NoteFilterSettings(
            hideWithoutText = hideWithoutText,
            hideShort = hideShort,
            threshold = ShortNoteThreshold.fromLength(threshold),
        )
    }
}

/**
 * The notes a load should draw: the hidden ones dropped, and the plain list when the filter would
 * leave nothing on screen.
 */
@Composable
fun rememberVisibleNotes(articles: List<Article>): List<Article> {
    val settings = rememberNoteFilterSettings()

    return remember(articles, settings) { articles.filterHiddenNotes(settings) }
}

/**
 * The positions of a paged load the screen should draw, the hidden notes dropped. Reading the
 * snapshot makes the list recompose when another page arrives; the filter itself is the plain
 * function [visibleNotePositions], so it is checked without a screen.
 */
@Composable
fun LazyPagingItems<ArticleItem>.positionsVisibleForNotes(
    settings: NoteFilterSettings,
): List<Int> = visibleNotePositions((0 until itemCount).map { peek(it)?.article }, settings)

/**
 * The scope the note-filter snackbar is shown from. It is provided by the screen, not taken in the
 * row: a tap on "hide notes like this" drops that row out of the composition at once, and a scope
 * created inside the row would be cancelled together with it — the snackbar, and with it the only
 * way to undo, would never be seen.
 *
 * Null when a screen provides nothing (previews, a single row); the caller then falls back to its
 * own scope.
 */
val LocalNoteFilterScope = staticCompositionLocalOf<CoroutineScope?> { null }

/**
 * The short confirmation after a menu tap; "Undo" puts back exactly the settings that were in
 * force before it.
 */
suspend fun SnackbarHostState.showNoteFilterMessage(
    message: String,
    undoLabel: String,
    previous: NoteFilterSettings,
    actions: NoteFilterActions,
) {
    val result = showSnackbar(
        message = message,
        actionLabel = undoLabel,
        duration = SnackbarDuration.Short,
    )

    if (result == SnackbarResult.ActionPerformed) {
        actions.undo(previous)
    }
}

/**
 * Draws the row only when the note survives the switches.
 *
 * Kept for a caller that draws one row outside a filtered list; the article list, the journal and the
 * magazine grid do not use it — they drop the rows themselves (see [visibleNotePositions] and
 * [filterHiddenNotes]), because skipping the content of an item still leaves the item's height and
 * the spacing around it on screen.
 */
@Composable
fun VisibleNote(
    note: Article,
    noteFilter: NoteFilterSettings,
    content: @Composable () -> Unit,
) {
    if (!noteFilter.hides(note)) {
        content()
    }
}
