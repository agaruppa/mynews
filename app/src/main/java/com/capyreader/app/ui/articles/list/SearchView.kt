package com.capyreader.app.ui.articles.list

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.paging.compose.LazyPagingItems
import com.capyreader.app.R
import com.capyreader.app.ui.articles.ArticleItem
import com.capyreader.app.ui.articles.ArticleList
import com.capyreader.app.ui.articles.ScrollToSelectedArticleEffect
import com.capyreader.app.ui.articles.listPaneInsets
import com.capyreader.app.ui.articles.search.ChannelSuggestionsState
import com.capyreader.app.ui.articles.search.ExternalSearchResults
import com.capyreader.app.ui.articles.search.SearchScope
import com.capyreader.app.ui.components.ArticleSearch
import com.capyreader.app.ui.components.SearchTextField
import com.jocmp.capy.Article
import com.jocmp.capy.MarkRead
import com.jocmp.capy.news.ExternalHeadline

/**
 * Full-surface search overlay. It owns its own results pager so the list (and therefore the
 * reader's neighbor query) underneath keeps the base filter untouched. Shown while
 * [ArticleSearch.isActive]; search stays active when a result is selected so two-pane
 * layouts keep the results visible next to the reader.
 *
 * M6 adds the second source: "My subscriptions" is the local `LIKE` search, "On the web" is Bing
 * News RSS. A query of three characters or more can be stored as a local saved query.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchView(
    search: ArticleSearch,
    results: LazyPagingItems<ArticleItem>,
    listState: LazyListState,
    selectedArticleID: String?,
    dimReadArticles: Boolean,
    enableMarkReadOnScroll: Boolean,
    scope: SearchScope = SearchScope.SUBSCRIPTIONS,
    external: ExternalSearchResults = ExternalSearchResults.Idle,
    channelSuggestions: ChannelSuggestionsState = ChannelSuggestionsState(),
    canFindChannels: Boolean = false,
    onFindChannels: () -> Unit = {},
    onAddChannel: (feedURL: String) -> Unit = {},
    onScopeChange: (SearchScope) -> Unit = {},
    onRetryExternal: () -> Unit = {},
    onSaveQuery: (name: String) -> Unit = {},
    onMarkAllRead: (range: MarkRead) -> Unit,
    onSelect: (article: ArticleItem) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val context = LocalContext.current
    val query = search.query.orEmpty()
    var saveDialogOpen by remember { mutableStateOf(false) }

    ScrollToSelectedArticleEffect(
        selectedArticleKey = selectedArticleID,
        articles = results,
        scrollState = rememberArticleListScrollState(listState),
    )

    Surface(
        modifier = Modifier
            .fillMaxSize()
            // Eat taps that land on gaps so they can't fall through to the list beneath the overlay.
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Scaffold(
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets.listPaneInsets(),
            topBar = {
                TopAppBar(
                    windowInsets = TopAppBarDefaults.windowInsets.listPaneInsets(),
                    navigationIcon = {
                        IconButton(onClick = search.clear) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.feed_list_top_bar_close_search)
                            )
                        }
                    },
                    title = {
                        SearchTextField(
                            placeholder = { Text(stringResource(R.string.search_bar_placeholder)) },
                            value = query,
                            onValueChange = search.update,
                            colors = TextFieldDefaults.colors(
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { search.update("") }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = null
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            maxLines = 1,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .fillMaxWidth()
                                .height(48.dp)
                                .focusRequester(focusRequester),
                        )
                    },
                    actions = {
                        if (query.trim().length >= MIN_SAVED_QUERY_LENGTH) {
                            IconButton(onClick = { saveDialogOpen = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.BookmarkAdd,
                                    contentDescription = stringResource(R.string.search_save_query),
                                )
                            }
                        }
                    },
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = scope == SearchScope.SUBSCRIPTIONS,
                        onClick = { onScopeChange(SearchScope.SUBSCRIPTIONS) },
                        label = { Text(stringResource(R.string.search_scope_subscriptions)) },
                    )
                    FilterChip(
                        selected = scope == SearchScope.EXTERNAL,
                        onClick = { onScopeChange(SearchScope.EXTERNAL) },
                        label = { Text(stringResource(R.string.search_scope_external)) },
                    )
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (scope == SearchScope.SUBSCRIPTIONS) {
                        if (query.isNotBlank() && results.itemCount == 0) {
                            Text(
                                text = stringResource(R.string.search_no_results),
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 32.dp)
                            )
                        } else {
                            ArticleList(
                                articles = results,
                                selectedArticleKey = selectedArticleID,
                                listState = listState,
                                enableMarkReadOnScroll = enableMarkReadOnScroll,
                                dimReadArticles = dimReadArticles,
                                onMarkAllRead = onMarkAllRead,
                                onSelect = onSelect,
                            )
                        }
                    } else {
                        ExternalResults(
                            results = external,
                            channelSuggestions = channelSuggestions,
                            canFindChannels = canFindChannels,
                            onFindChannels = onFindChannels,
                            onAddChannel = onAddChannel,
                            onRetry = onRetryExternal,
                            onOpen = { headline ->
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, headline.url.toUri())
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (saveDialogOpen) {
        SaveQueryDialog(
            initialName = query.trim(),
            onDismissRequest = { saveDialogOpen = false },
            onConfirm = { name ->
                saveDialogOpen = false
                onSaveQuery(name)
            },
        )
    }

    LaunchedEffect(Unit) {
        if (query.isBlank()) {
            focusRequester.requestFocus()
        }
    }
}

@Composable
private fun ExternalResults(
    results: ExternalSearchResults,
    channelSuggestions: ChannelSuggestionsState,
    canFindChannels: Boolean,
    onFindChannels: () -> Unit,
    onAddChannel: (feedURL: String) -> Unit,
    onRetry: () -> Unit,
    onOpen: (ExternalHeadline) -> Unit,
) {
    when (results) {
        ExternalSearchResults.Idle -> CenteredMessage(stringResource(R.string.search_external_idle))

        ExternalSearchResults.Loading -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }

        ExternalSearchResults.Empty -> CenteredMessage(stringResource(R.string.search_external_no_results))

        is ExternalSearchResults.Loaded -> LazyColumn(modifier = Modifier.fillMaxSize()) {
            if (canFindChannels) {
                item {
                    FindChannelsRow(
                        suggestions = channelSuggestions,
                        onFindChannels = onFindChannels,
                        onAddChannel = onAddChannel,
                    )
                }
            }

            items(results.headlines) { headline ->
                ListItem(
                    headlineContent = { Text(headline.title) },
                    supportingContent = {
                        Text(
                            listOfNotNull(
                                headline.publisher,
                                headline.publishedAt?.toLocalDate()?.toString(),
                            ).joinToString(" · ")
                        )
                    },
                    modifier = Modifier.clickable { onOpen(headline) },
                )
            }
        }

        ExternalSearchResults.Error -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.search_external_error))
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.search_external_retry))
            }
        }
    }
}

/**
 * M12, step 7: the publishers behind the headlines below, asked for their feeds and ranked against
 * the query. Only shown when a key is set, so a build without one never offers it.
 */
@Composable
private fun FindChannelsRow(
    suggestions: ChannelSuggestionsState,
    onFindChannels: () -> Unit,
    onAddChannel: (feedURL: String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            TextButton(
                onClick = onFindChannels,
                enabled = !suggestions.loading,
            ) {
                Text(stringResource(R.string.search_external_find_channels))
            }
            if (suggestions.loading) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
            }
        }
        suggestions.suggestions.forEach { suggestion ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = suggestion.title, maxLines = 1)
                    Text(
                        text = listOfNotNull(suggestion.feedURL, suggestion.topic)
                            .joinToString(separator = " · "),
                        maxLines = 1,
                    )
                }
                TextButton(onClick = { onAddChannel(suggestion.feedURL) }) {
                    Text(stringResource(R.string.search_external_add_channel))
                }
            }
        }
    }
}

@Composable
private fun CenteredMessage(message: String) {
    Text(
        text = message,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp)
            .padding(horizontal = 16.dp),
    )
}

@Composable
private fun SaveQueryDialog(
    initialName: String,
    onDismissRequest: () -> Unit,
    onConfirm: (name: String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.search_save_query)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(stringResource(R.string.search_save_query_name)) },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) {
                Text(stringResource(R.string.search_save_query_confirm))
            }
        },
    )
}

private const val MIN_SAVED_QUERY_LENGTH = 3
