package com.capyreader.app.ui.articles.magazine

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import com.capyreader.app.ui.articles.ArticleItem
import com.jocmp.capy.Article
import com.capyreader.app.ui.articles.ArticleRowOptions
import com.capyreader.app.ui.articles.FeedOverScrollBox
import com.capyreader.app.ui.articles.NewArticlesButton
import com.capyreader.app.ui.articles.NoteFilterSettings
import com.capyreader.app.ui.articles.list.ArticleRowSwipeBox
import com.capyreader.app.ui.articles.drawnRowIndex
import com.capyreader.app.ui.articles.rememberCurrentTime
import com.capyreader.app.ui.articles.positionsVisibleForNotes
import com.capyreader.app.ui.isExpanded
import com.jocmp.capy.MarkRead

/**
 * The "Magazine" presentation of the article list: a mosaic of cover cards.
 *
 * One grid item maps to one paging index, so the existing list behaviours (mark read on scroll,
 * the new-articles button, jump-to-top and scroll-to-selected) keep pointing at the same articles.
 */
@Composable
fun MagazineArticleList(
    articles: LazyPagingItems<ArticleItem>,
    noteFilter: NoteFilterSettings = NoteFilterSettings(),
    gridState: LazyGridState,
    selectedArticleKey: String?,
    options: ArticleRowOptions,
    dimReadArticles: Boolean,
    contentPadding: PaddingValues,
    onSelect: (ArticleItem) -> Unit,
    onMarkAllRead: (MarkRead) -> Unit,
    enableMarkReadOnScroll: Boolean = false,
    showNewArticles: Boolean = false,
    scrollToTop: () -> Unit = {},
) {
    val currentTime = rememberCurrentTime()
    // The same rows the note filter lets through as in the plain list: the hidden cards are dropped
    // whole, and a grid of nothing but hidden notes comes back as it is.
    val positions = articles.positionsVisibleForNotes(noteFilter)
    val articleOptions = options.copy(dim = dimReadArticles)
    val columns = if (isExpanded()) WIDE_COLUMNS else COMPACT_COLUMNS
    val localDensity = LocalDensity.current
    var gridHeight by remember { mutableStateOf(0.dp) }
    val gridPadding = PaddingValues(
        start = GRID_HORIZONTAL_PADDING,
        end = GRID_HORIZONTAL_PADDING,
        top = contentPadding.calculateTopPadding(),
        bottom = contentPadding.calculateBottomPadding(),
    )

    Box(Modifier.fillMaxSize()) {
        key(gridState) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = gridState,
                contentPadding = gridPadding,
                horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
                verticalArrangement = Arrangement.spacedBy(GRID_GAP),
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coordinates ->
                        gridHeight = with(localDensity) { coordinates.size.height.toDp() }
                    },
            ) {
                items(
                    count = positions.size,
                    key = { position ->
                        // The snapshot may have lost the card since the measure, so the index is
                        // checked against it before the card is read (see [drawnRowIndex]).
                        val article = drawnRowIndex(positions, position, articles.itemCount)
                            ?.let { index -> articles[index] }

                        article?.id ?: "placeholder-$position"
                    },
                    span = { position ->
                        val index = drawnRowIndex(positions, position, articles.itemCount)

                        if (index != null && magazineHeroSpan(index)) {
                            GridItemSpan(maxLineSpan)
                        } else {
                            GridItemSpan(1)
                        }
                    },
                ) { position ->
                    val index = drawnRowIndex(positions, position, articles.itemCount)
                    val item = index?.let { articleIndex -> articles[articleIndex] }
                    val hero = index?.let { magazineHeroSpan(it) } ?: false

                    Box(Modifier.animateItem()) {
                        if (item == null || index == null) {
                            PlaceholderMagazineCard(hero = hero)
                        } else {
                            // Same swipe box as a list row: the swipe options themselves are
                            // resolved from the article inside it.
                            ArticleRowSwipeBox(article = item.article) {
                                MagazineCoverCard(
                                    item = item,
                                    index = index,
                                    hero = hero,
                                    selected = selectedArticleKey == item.id,
                                    dim = item.article.read && articleOptions.dim,
                                    options = articleOptions,
                                    currentTime = currentTime,
                                    onSelect = { onSelect(item) },
                                    onMarkAllRead = onMarkAllRead,
                                )
                            }
                        }
                    }
                }

                if (enableMarkReadOnScroll && articles.itemCount > 0) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        FeedOverScrollBox(height = gridHeight)
                    }
                } else {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Spacer(Modifier.height(120.dp))
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showNewArticles,
            enter = slideInVertically(animationSpec = motionScheme.defaultSpatialSpec()) { -it } +
                fadeIn(animationSpec = motionScheme.defaultEffectsSpec()),
            exit = slideOutVertically(animationSpec = motionScheme.fastSpatialSpec()) { -it } +
                fadeOut(animationSpec = motionScheme.fastEffectsSpec()),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp),
        ) {
            NewArticlesButton(onClick = scrollToTop)
        }
    }
}

private const val COMPACT_COLUMNS = 2
private const val WIDE_COLUMNS = 3

private val GRID_GAP = 12.dp
private val GRID_HORIZONTAL_PADDING = 16.dp
