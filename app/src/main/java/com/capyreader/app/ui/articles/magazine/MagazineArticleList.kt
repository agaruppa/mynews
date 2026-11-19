package com.capyreader.app.ui.articles.magazine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import com.capyreader.app.ui.articles.ArticleRowOptions
import com.capyreader.app.ui.articles.rememberCurrentTime
import com.capyreader.app.ui.isExpanded
import com.jocmp.capy.Article
import com.jocmp.capy.MarkRead

/**
 * The "Magazine" presentation of the article list: a mosaic of cover cards.
 *
 * One grid item maps to one paging index, so the existing list behaviours (mark read on scroll,
 * the new-articles button, jump-to-top and scroll-to-selected) keep pointing at the same articles.
 */
@Composable
fun MagazineArticleList(
    articles: LazyPagingItems<Article>,
    gridState: LazyGridState,
    selectedArticleKey: String?,
    options: ArticleRowOptions,
    dimReadArticles: Boolean,
    contentPadding: PaddingValues,
    onSelect: (Article) -> Unit,
    onMarkAllRead: (MarkRead) -> Unit,
) {
    val currentTime = rememberCurrentTime()
    val articleOptions = options.copy(dim = dimReadArticles)
    val columns = if (isExpanded()) WIDE_COLUMNS else COMPACT_COLUMNS
    val gridPadding = PaddingValues(
        start = GRID_HORIZONTAL_PADDING,
        end = GRID_HORIZONTAL_PADDING,
        top = contentPadding.calculateTopPadding(),
        bottom = contentPadding.calculateBottomPadding(),
    )

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        contentPadding = gridPadding,
        horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
        verticalArrangement = Arrangement.spacedBy(GRID_GAP),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(
            count = articles.itemCount,
            key = articles.itemKey { it.id },
            span = { index ->
                if (magazineHeroSpan(index)) {
                    GridItemSpan(maxLineSpan)
                } else {
                    GridItemSpan(1)
                }
            },
        ) { index ->
            val item = articles[index]
            val hero = magazineHeroSpan(index)

            Box(Modifier.animateItem()) {
                if (item == null) {
                    PlaceholderMagazineCard(hero = hero)
                } else {
                    MagazineCoverCard(
                        article = item,
                        index = index,
                        hero = hero,
                        selected = selectedArticleKey == item.id,
                        dim = item.read && articleOptions.dim,
                        options = articleOptions,
                        currentTime = currentTime,
                        onSelect = { onSelect(item) },
                        onLongClick = {},
                    )
                }
            }
        }
    }
}

private const val COMPACT_COLUMNS = 2
private const val WIDE_COLUMNS = 3

private val GRID_GAP = 12.dp
private val GRID_HORIZONTAL_PADDING = 16.dp
