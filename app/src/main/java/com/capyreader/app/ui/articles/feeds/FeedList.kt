package com.capyreader.app.ui.articles.feeds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import com.capyreader.app.common.FeedGroup
import com.capyreader.app.ui.articles.AddFeedButton
import com.capyreader.app.ui.articles.ArticleStatusIcon
import com.capyreader.app.ui.articles.CountBadge
import com.capyreader.app.ui.articles.ListTitle
import com.capyreader.app.ui.articles.SavedSearchRow
import com.capyreader.app.ui.articles.list.FolderActionMenu
import com.capyreader.app.ui.articles.list.MarkAllReadMenu
import com.capyreader.app.ui.fixtures.PreviewKoinApplication
import com.capyreader.app.ui.navigationTitle
import com.capyreader.app.ui.savedSearchNavTitle
import com.capyreader.app.ui.theme.CapyTheme
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.Feed
import com.jocmp.capy.Folder
import com.jocmp.capy.SavedSearch
import com.jocmp.capy.accounts.Source

const val PINNED_LIMIT = 6

fun selectPinnedFolders(folders: List<Folder>, pinnedTitles: Collection<String>): List<Folder> {
    return pinnedTitles.mapNotNull { title -> folders.find { it.title == title } }
}

fun selectUnpinnedFolders(folders: List<Folder>, pinnedTitles: Collection<String>): List<Folder> {
    val pinnedSet = if (pinnedTitles is Set) pinnedTitles else pinnedTitles.toSet()
    return folders.filter { it.title !in pinnedSet }
}

@Composable
fun PinnedFolderRow(
    folder: Folder,
    filter: ArticleFilter,
    onFolderSelect: (folder: Folder) -> Unit,
    onMarkAllRead: (filter: ArticleFilter) -> Unit,
    onUnpin: ((folderTitle: String) -> Unit)? = null,
    source: Source,
) {
    val actions = LocalFolderActions.current
    val isFolderSelected = filter.isFolderSelected(folder)
    val (showMenu, setShowMenu) = remember { mutableStateOf(false) }
    val showFolderBadge = folder.feeds.any { it.showUnreadBadge && it.count > 0 }

    Box {
        DrawerItem(
            selected = isFolderSelected,
            onClick = { onFolderSelect(folder) },
            onLongClick = { setShowMenu(true) },
            badge = {
                CountBadge(count = folder.count, showBadge = showFolderBadge)
            },
            icon = {
                Icon(
                    Icons.Rounded.Folder,
                    contentDescription = null,
                )
            },
            label = {
                ListTitle(folder.title)
            },
        )

        FolderActionMenu(
            expanded = showMenu,
            folderTitle = folder.title,
            onDismissMenuRequest = { setShowMenu(false) },
            onRemoveRequest = { title, completion ->
                actions.removeFolder(title, completion)
            },
            onMarkAllRead = {
                onMarkAllRead(
                    ArticleFilter.Folders(
                        folderTitle = folder.title,
                        folderStatus = filter.status,
                    )
                )
            },
            source = source,
            isPinned = true,
            onUnpin = onUnpin?.let { { it(folder.title) } } ?: { actions.unpinFolder(folder.title) },
        )
    }
}

@Composable
fun FeedList(
    source: Source,
    filter: ArticleFilter,
    statusCount: Long,
    todayCount: Long,
    folders: List<Folder> = emptyList(),
    pinnedFolderTitles: List<String> = emptyList(),
    onPinFolder: (folderTitle: String) -> Unit = {},
    onUnpinFolder: (folderTitle: String) -> Unit = {},
    feeds: List<Feed> = emptyList(),
    savedSearches: List<SavedSearch> = emptyList(),
    onFilterSelect: () -> Unit,
    onSelectToday: () -> Unit,
    onSelectSavedSearch: (search: SavedSearch) -> Unit,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onSelectFolder: (folder: Folder) -> Unit,
    onSelectFeed: (feed: Feed, folderTitle: String?) -> Unit,
    onMarkAllRead: (filter: ArticleFilter) -> Unit,
    onFeedAdded: (feedID: String) -> Unit,
    onBeforeFeedAdd: () -> Unit = {},
    onNavigateToSettings: () -> Unit,
    onOpenArchive: () -> Unit = {},
    isReordering: Boolean = false,
    onToggleReordering: () -> Unit = {},
    onMoveFolder: (folderTitle: String, delta: Int) -> Unit = { _, _ -> },
    onMoveFeed: (feedID: String, delta: Int) -> Unit = { _, _ -> },
) {
    val scrollState = rememberScrollState()
    val pinnedFolders = remember(folders, pinnedFolderTitles) {
        selectPinnedFolders(folders, pinnedFolderTitles)
    }
    val unpinnedFolders = remember(folders, pinnedFolderTitles) {
        selectUnpinnedFolders(folders, pinnedFolderTitles)
    }

    // P9: the pull belongs to the list of feeds and to nothing else. The box wraps the list's own
    // scroll container, so a row that is not part of the list — the archive row (P14/P16), the
    // pinned headlines (P15), the pinned folders — goes outside this box: a pull never drags it
    // and a refresh never touches it.
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CapyIcon()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { onToggleReordering() }) {
                        Icon(
                            imageVector = Icons.Rounded.SwapVert,
                            contentDescription = stringResource(
                                if (isReordering) {
                                    R.string.sidebar_reorder_done
                                } else {
                                    R.string.sidebar_reorder_start
                                }
                            )
                        )
                    }
                    IconButton(onClick = { onNavigateToSettings() }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.settings)
                        )
                    }
                    // The one sign that a refresh is running, for the button and the pull gesture
                    // alike: a spinner in the icon's own box (no layout shift), and the button is
                    // out of reach until the refresh finishes.
                    val refreshDescription = stringResource(R.string.feed_nav_drawer_refresh_all)

                    IconButton(
                        onClick = { onRefresh() },
                        enabled = !isRefreshing,
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(RefreshIndicatorSize)
                                    .semantics { contentDescription = refreshDescription },
                                color = LocalContentColor.current,
                                strokeWidth = RefreshIndicatorStroke,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = refreshDescription,
                                modifier = Modifier.size(RefreshIndicatorSize),
                            )
                        }
                    }
                    AddFeedButton(
                        iconOnly = true,
                        onComplete = { onFeedAdded(it) },
                        onBeforeAdd = onBeforeFeedAdd,
                    )
                }
            }

            // The same refresh as the header button, spelled out for the owner who looks for it in
            // the list, and lit while the work runs.
            RefreshDrawerItem(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
            )

            Box {
                val (showArticlesMenu, setShowArticlesMenu) = remember { mutableStateOf(false) }

                DrawerItem(
                    icon = { ArticleStatusIcon(status = filter.status) },
                    label = {
                        ListTitle(
                            stringResource(filter.status.navigationTitle),
                        )
                    },
                    badge = { CountBadge(count = statusCount) },
                    selected = filter.hasArticlesSelected(),
                    onClick = { onFilterSelect() },
                    onLongClick = { setShowArticlesMenu(true) },
                )

                MarkAllReadMenu(
                    expanded = showArticlesMenu,
                    onDismiss = { setShowArticlesMenu(false) },
                    onMarkAllRead = {
                        onMarkAllRead(ArticleFilter.Articles(articleStatus = filter.status))
                    },
                )
            }

            Box {
                val (showTodayMenu, setShowTodayMenu) = remember { mutableStateOf(false) }

                DrawerItem(
                    icon = {
                        Icon(
                            Icons.Rounded.Today,
                            contentDescription = null
                        )
                    },
                    label = {
                        ListTitle(
                            stringResource(R.string.filter_today),
                        )
                    },
                    badge = { CountBadge(count = todayCount) },
                    selected = filter.hasTodaySelected(),
                    onClick = { onSelectToday() },
                    onLongClick = { setShowTodayMenu(true) },
                )

                MarkAllReadMenu(
                    expanded = showTodayMenu,
                    onDismiss = { setShowTodayMenu(false) },
                    onMarkAllRead = {
                        onMarkAllRead(ArticleFilter.Today(filter.status))
                    },
                )
            }

            Spacer(Modifier.height(8.dp))
        }

        if (pinnedFolders.isNotEmpty()) {
            FeedListDivider()
            Column(
                Modifier
                    .padding(horizontal = 12.dp)
                    .fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.nav_headline_pinned),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val pinnedScrollState = rememberScrollState()
                Column(
                    Modifier
                        .heightIn(max = 200.dp)
                        .verticalScroll(pinnedScrollState)
                ) {
                    pinnedFolders.forEach { folder ->
                        PinnedFolderRow(
                            folder = folder,
                            filter = filter,
                            onFolderSelect = onSelectFolder,
                            onMarkAllRead = onMarkAllRead,
                            onUnpin = onUnpinFolder,
                            source = source,
                        )
                    }
                }
            }
        }

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.weight(1f),
        ) {
            Column(
                Modifier
                    .verticalScroll(scrollState)
                    .padding(horizontal = 12.dp)
                    .fillMaxSize()
            ) {
                var hasPrevious = true

                if (savedSearches.isNotEmpty()) {
                    if (hasPrevious) {
                        FeedListDivider()
                    }
                    FeedGroupList(
                        type = FeedGroup.SAVED_SEARCHES,
                        title = stringResource(source.savedSearchNavTitle),
                    ) {
                        savedSearches.forEach {
                            SavedSearchRow(
                                onSelect = onSelectSavedSearch,
                                selected = filter.isSavedSearchSelected(it),
                                savedSearch = it,
                            )
                        }
                    }
                    hasPrevious = true
                }

                if (unpinnedFolders.isNotEmpty()) {
                    if (hasPrevious) {
                        FeedListDivider()
                    }
                    FeedGroupList(
                        type = FeedGroup.FOLDERS,
                        title = stringResource(R.string.nav_headline_folders)
                    ) {
                        unpinnedFolders.forEach { folder ->
                            FolderRow(
                                folder = folder,
                                onFolderSelect = onSelectFolder,
                                onFeedSelect = { feed ->
                                    onSelectFeed(feed, folder.title)
                                },
                                onMarkAllRead = onMarkAllRead,
                                filter = filter,
                                source = source,
                                onMoveUp = if (isReordering) {
                                    { onMoveFolder(folder.title, -1) }
                                } else null,
                                onMoveDown = if (isReordering) {
                                    { onMoveFolder(folder.title, 1) }
                                } else null,
                                onMoveFeedUp = if (isReordering) {
                                    { feed -> onMoveFeed(feed.id, -1) }
                                } else null,
                                onMoveFeedDown = if (isReordering) {
                                    { feed -> onMoveFeed(feed.id, 1) }
                                } else null,
                                onPin = { onPinFolder(folder.title) },
                                canPin = pinnedFolders.size < PINNED_LIMIT,
                            )
                        }
                    }
                    hasPrevious = true
                }

                if (feeds.isNotEmpty()) {
                    if (hasPrevious) {
                        FeedListDivider()
                    }
                    FeedGroupList(
                        type = FeedGroup.FEEDS,
                        title = stringResource(R.string.nav_headline_feeds),
                    ) {
                        feeds.forEach { feed ->
                            FeedRow(
                                feed = feed,
                                onSelect = {
                                    onSelectFeed(it, null)
                                },
                                onMarkAllRead = {
                                    onMarkAllRead(
                                        ArticleFilter.Feeds(
                                            feedID = feed.id,
                                            folderTitle = null,
                                            feedStatus = filter.status,
                                        )
                                    )
                                },
                                selected = filter.isFeedSelected(feed),
                                source = source,
                                onMoveUp = if (isReordering) {
                                    { onMoveFeed(feed.id, -1) }
                                } else null,
                                onMoveDown = if (isReordering) {
                                    { onMoveFeed(feed.id, 1) }
                                } else null,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }

        // P14: the archive is a way out of this list, not a part of it. It stands below every feed, on
        // its own line, outside the pull box and outside the list of feeds: a pull never touches it and
        // adding subscriptions never pushes it down. No counter, no badge — it is a link to a screen.
        FeedListDivider()
        Box(Modifier.padding(horizontal = 12.dp)) {
            DrawerItem(
                icon = {
                    Icon(
                        Icons.Rounded.Inventory2,
                        contentDescription = null,
                    )
                },
                label = { ListTitle(stringResource(R.string.archive)) },
                selected = false,
                onClick = { onOpenArchive() },
            )
        }
    }
}

@Composable
private fun FeedListDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

@Preview
@Composable
fun FeedListPreview() {
    PreviewKoinApplication {
        CapyTheme {
            FeedList(
                source = Source.LOCAL,
                onSelectFolder = {},
                onSelectFeed = { _, _ -> },
                onNavigateToSettings = {},
                onRefresh = {},
                onFilterSelect = {},
                onSelectToday = {},
                filter = ArticleFilter.default(),
                statusCount = 10,
                todayCount = 5,
                onMarkAllRead = {},
                onFeedAdded = {},
                onSelectSavedSearch = {},
                isRefreshing = false,
            )
        }
    }
}

private val RefreshIndicatorSize = 24.dp

private val RefreshIndicatorStroke = 2.dp
