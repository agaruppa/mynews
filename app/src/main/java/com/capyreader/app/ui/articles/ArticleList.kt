package com.capyreader.app.ui.articles

import com.capyreader.app.ui.articles.NoteFilterSettings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import com.capyreader.app.R
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.ui.articles.list.ArticleListScrollState
import com.jocmp.capy.Article
import com.capyreader.app.ui.isSinglePane
import com.jocmp.capy.MarkRead
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import java.time.LocalDateTime

@Composable
fun ArticleList(
    articles: LazyPagingItems<ArticleItem>,
    noteFilter: NoteFilterSettings = NoteFilterSettings(),
    onSelect: (article: ArticleItem) -> Unit,
    selectedArticleKey: String?,
    listState: LazyListState,
    onMarkAllRead: (range: MarkRead) -> Unit = {},
    enableMarkReadOnScroll: Boolean = false,
    dimReadArticles: Boolean = true,
    showNewArticles: Boolean = false,
    scrollToTop: () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(),
    quotaSummary: ArticleQuotaSummary? = null,
    onShowAllQuotaArticles: () -> Unit = {},
    onHideQuotaExtras: () -> Unit = {},
) {
    val articleOptions = rememberArticleOptions().copy(
        dim = dimReadArticles,
    )
    val currentTime = rememberCurrentTime()
    // The rows the note filter lets through. The rows themselves are dropped, not their content: a
    // hidden note must not leave the height of a row and the spacing around it behind.
    val positions = articles.positionsVisibleForNotes(noteFilter)

    Box(Modifier.fillMaxSize()) {
        key(listState) {
            ArticleListScrollbar(listState = listState) {
                LazyColumn(
                    state = listState,
                    contentPadding = contentPadding,
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(
                        count = positions.size,
                        key = { position ->
                            // The snapshot may have lost the row since the measure, so the index is
                            // checked against it before the row is read (see [drawnRowIndex]).
                            val article = drawnRowIndex(positions, position, articles.itemCount)
                                ?.let { index -> articles[index] }

                            article?.id ?: "placeholder-$position"
                        },
                    ) { position ->
                        val index = drawnRowIndex(positions, position, articles.itemCount)
                        val item = index?.let { articleIndex -> articles[articleIndex] }

                        Box(Modifier.animateItem()) {
                            if (item == null || index == null) {
                                PlaceholderArticleRow(articleOptions.imagePreview)
                            } else {
                                ArticleRow(
                                    item = item,
                                    index = index,
                                    selected = selectedArticleKey == item.id,
                                    onSelect = {
                                        onSelect(item)
                                    },
                                    onMarkAllRead = onMarkAllRead,
                                    currentTime = currentTime,
                                    options = articleOptions
                                )
                            }
                        }
                    }

                    if (quotaSummary != null) {
                        item {
                            ArticleQuotaFooter(
                                summary = quotaSummary,
                                onShowAll = onShowAllQuotaArticles,
                                onHideExtras = onHideQuotaExtras,
                            )
                        }
                    }

                    if (enableMarkReadOnScroll && articles.itemCount > 0) {
                        item {
                            FeedOverScrollBox()
                        }
                    } else {
                        item {
                            Spacer(Modifier.height(8.dp))
                        }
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

/**
 * In a two-pane layout the list stays beside the reader, so keep the selected article in view
 * (e.g. when stepping next/previous) by scrolling to it when it isn't already visible.
 */
@Composable
fun ScrollToSelectedArticleEffect(
    selectedArticleKey: String?,
    articles: LazyPagingItems<ArticleItem>,
    scrollState: ArticleListScrollState,
) {
    val isSinglePane = isSinglePane()

    LaunchedEffect(selectedArticleKey, isSinglePane, articles.itemCount) {
        if (isSinglePane) return@LaunchedEffect
        val id = selectedArticleKey ?: return@LaunchedEffect
        val index = articles.itemSnapshotList.indexOfFirst { it?.id == id }
        if (index > -1 && !scrollState.isItemVisible(index)) {
            scrollState.animateScrollToItem(index)
        }
    }
}

/**
 * The last row of the list, not a bar: says how much of today's quota is on screen and switches
 * between "show everything" and "hide the extras".
 */
@Composable
private fun ArticleQuotaFooter(
    summary: ArticleQuotaSummary,
    onShowAll: () -> Unit,
    onHideExtras: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            stringResource(
                R.string.article_list_quota_row,
                summary.shown,
                summary.total,
            )
        )
        TextButton(onClick = if (summary.bypass) onHideExtras else onShowAll) {
            Text(
                stringResource(
                    if (summary.bypass) {
                        R.string.article_list_quota_hide_extra
                    } else {
                        R.string.article_list_quota_show_all
                    }
                )
            )
        }
    }
}

/**
 * The room the list has below its last row while mark-read-on-scroll is on, with the end-of-list
 * line in it.
 *
 * 0.5.46: the box used to be as tall as the list's own viewport — 675 dp on a phone — so the list
 * ended in a screen of nothing and the line sat at the very bottom of it, out of sight until the
 * reader scrolled one more screen for no reason. The height is now fixed and small, and the line
 * sits at the top of the box, right under the last card: it is the first thing the reader sees
 * when the list ends, and the scroll still has enough room past the last row for the end-of-list
 * rule to fire. When the setting is off the list keeps its plain 8 dp spacer.
 */
val FeedOverScrollFooterHeight = 160.dp

@Composable
fun FeedOverScrollBox(height: Dp = FeedOverScrollFooterHeight) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
    ) {
        Text(
            stringResource(R.string.end_of_feed_text),
            fontStyle = FontStyle.Italic,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 24.dp)
        )
    }
}

@Composable
fun rememberCurrentTime(): LocalDateTime {
    var currentTime by remember { mutableStateOf(LocalDateTime.now()) }

    LaunchedEffect(Unit) {
        while (true) {
            currentTime = LocalDateTime.now()
            delay(30 * 60 * 1_000)
        }
    }

    return currentTime
}

@Composable
fun rememberArticleOptions(appPreferences: AppPreferences = koinInject()): ArticleRowOptions {
    val scope = rememberCoroutineScope()

    val showSummary by appPreferences.articleListOptions.showSummary.stateIn(scope).collectAsState()
    val showIcon by appPreferences.articleListOptions.showFeedIcons.stateIn(scope).collectAsState()
    val showFeedName by appPreferences.articleListOptions.showFeedName.stateIn(scope)
        .collectAsState()
    val imagePreview by appPreferences.articleListOptions.imagePreview.stateIn(scope)
        .collectAsState()
    val fontScale by appPreferences.articleListOptions.fontScale.stateIn(scope).collectAsState()
    val shortenTitles by appPreferences.articleListOptions.shortenTitles.stateIn(scope)
        .collectAsState()
    val accentColors by appPreferences.accentColors.stateIn(scope).collectAsState()

    return ArticleRowOptions(
        showSummary = showSummary,
        showIcon = showIcon,
        showFeedName = showFeedName,
        imagePreview = imagePreview,
        fontScale = fontScale,
        shortenTitles = shortenTitles,
        accentColors = accentColors,
    )
}
