package com.capyreader.app.ui.articles

import com.capyreader.app.ui.articles.rememberNoteFilterSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBarDefaults.pinnedScrollBehavior
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.capyreader.app.R
import com.capyreader.app.common.Saver
import com.capyreader.app.common.asState
import com.capyreader.app.preferences.AfterReadAllBehavior
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.ArticleListGrouping
import com.capyreader.app.preferences.ArticleListLayout
import com.capyreader.app.preferences.ArticleListVerticalSwipe
import com.capyreader.app.ui.LocalAppDrawer
import com.capyreader.app.ui.LocalBadgeStyle
import com.capyreader.app.ui.LocalConnectivity
import com.capyreader.app.ui.LocalLinkOpener
import com.capyreader.app.ui.LocalMarkAllReadButtonPosition
import com.capyreader.app.ui.LocalTimeFormats
import com.capyreader.app.ui.LocalUnreadCount
import com.capyreader.app.ui.articles.audio.AudioMiniPlayer
import com.capyreader.app.ui.articles.audio.AudioPlayerController
import com.capyreader.app.ui.articles.feeds.FeedActions
import com.capyreader.app.ui.articles.feeds.FeedList
import com.capyreader.app.ui.articles.feeds.FolderActions
import com.capyreader.app.ui.articles.feeds.LocalFeedActions
import com.capyreader.app.ui.articles.feeds.LocalFolderActions
import com.capyreader.app.ui.articles.feeds.LocalSavedSearchActions
import com.capyreader.app.ui.articles.feeds.SavedSearchActions
import com.capyreader.app.ui.articles.list.ArticleListTopBar
import com.capyreader.app.ui.articles.list.EmptyOnboardingView
import com.capyreader.app.ui.articles.list.LabelBottomSheet
import com.capyreader.app.ui.articles.list.LocalMarkAllRead
import com.capyreader.app.ui.articles.list.MarkAllReadDialog
import com.capyreader.app.ui.articles.list.ArticleListScrollState
import com.capyreader.app.ui.articles.list.ResetScrollBehaviorEffect
import com.capyreader.app.ui.articles.list.rememberArticleListScrollState
import com.capyreader.app.ui.articles.list.SearchView
import com.capyreader.app.ui.articles.list.SwipeUpActionBox
import com.capyreader.app.ui.articles.magazine.MagazineArticleList
import com.capyreader.app.ui.articles.magazine.rememberLazyGridState
import com.capyreader.app.ui.collectChangesWithCurrent
import com.capyreader.app.ui.collectChangesWithDefault
import com.capyreader.app.ui.components.ArticleSearch
import com.capyreader.app.ui.components.LocalSnackbarHost
import com.capyreader.app.ui.components.SearchState
import com.capyreader.app.ui.provideLinkOpener
import com.capyreader.app.ui.rememberDisplayTimeFormats
import com.capyreader.app.ui.rememberLazyListState
import com.capyreader.app.ui.rememberLocalConnectivity
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.Feed
import com.jocmp.capy.Folder
import com.jocmp.capy.MarkRead
import com.jocmp.capy.SavedSearch
import com.jocmp.capy.common.launchIO
import com.jocmp.capy.common.launchUI
import com.jocmp.capy.logging.CapyLog
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3AdaptiveApi::class, ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun ArticleScreen(
    onSelectArticle: (articleID: String, searchQuery: String?) -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToArchive: () -> Unit = {},
    onCloseArticle: () -> Unit = {},
    viewModel: ArticleScreenViewModel = koinViewModel(),
    appPreferences: AppPreferences = koinInject(),
    selectedArticleID: String? = null,
) {
    val currentFeed by viewModel.currentFeed.collectAsStateWithLifecycle(initialValue = null)
    val feeds by viewModel.topLevelFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val allFeeds by viewModel.allFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val allFolders by viewModel.allFolders.collectAsStateWithLifecycle(initialValue = emptyList())
    val folders by viewModel.folders.collectAsStateWithLifecycle(initialValue = emptyList())
    val pinnedFolderTitles by viewModel.pinnedFolderTitles.collectAsStateWithLifecycle(initialValue = emptyList())
    val savedSearches by viewModel.savedSearches.collectAsStateWithLifecycle(initialValue = emptyList())
    val allSavedSearches by viewModel.allSavedSearches.collectAsStateWithLifecycle(initialValue = emptyList())
    val statusCount by viewModel.statusCount.collectAsStateWithLifecycle(initialValue = 0)
    val todayCount by viewModel.todayCount.collectAsStateWithLifecycle(initialValue = 0)
    val unreadCount by viewModel.unreadCount.collectAsStateWithLifecycle(initialValue = 0L)
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val readLater by viewModel.readLater.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle("")
    val searchState by viewModel.searchState.collectAsStateWithLifecycle(SearchState.INACTIVE)
    val searchScope by viewModel.searchScope.collectAsStateWithLifecycle()
    val externalSearch by viewModel.externalSearchResults.collectAsStateWithLifecycle()
    val channelSuggestions by viewModel.channelSuggestions.collectAsStateWithLifecycle()
    val nextFilter by viewModel.nextFilter.collectAsStateWithLifecycle(initialValue = null)
    val swipeBottom by viewModel.listSwipeBottom.collectAsStateWithLifecycle()
    val afterReadAll by viewModel.afterReadAll.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    // "Mark all read" is an action on a list of a channel or a folder; the reading list is the
    // owner's own set of articles and does not take it.
    val canSwipeBottom = when (swipeBottom) {
        ArticleListVerticalSwipe.DISABLED -> false
        ArticleListVerticalSwipe.NEXT_FEED -> nextFilter != null
        ArticleListVerticalSwipe.MARK_ALL_READ -> !readLater
    }
    val context = LocalContext.current

    val articleActions = rememberArticleActions(viewModel)
    val folderActions = rememberFolderActions(viewModel)
    val feedActions = rememberFeedActions(viewModel)
    val savedSearchActions = rememberSavedSearchActions(viewModel)
    val labelsActions = rememberLabelsActions(viewModel, allSavedSearches)
    val connectivity = rememberLocalConnectivity()
    // The drawer is hosted at the window level (see App / LocalAppDrawer) so its scrim covers both
    // panes; this entry only publishes its content and drives open/close. Fall back to a local
    // state when there's no host (previews).
    val appDrawer = LocalAppDrawer.current
    val drawerState = appDrawer?.state ?: rememberDrawerState(DrawerValue.Closed)
    val showOnboarding by viewModel.showOnboarding.collectAsState(false)
    val badgeStyle by appPreferences.badgeStyle.collectChangesWithDefault()
    val articleListLayout by appPreferences.articleListOptions.layout.asState()
    val articleListGrouping by appPreferences.articleListOptions.grouping.asState()
    val journalPerFeedLimit by appPreferences.articleListOptions.journalPerFeedLimit.asState()
    // 0.5.40: the journal reads the translation cache on its own, so it follows the cache through
    // the view model's counter instead of the pager's emissions.
    val translationVersion by viewModel.translationVersion.collectAsStateWithLifecycle()

    val articleList by viewModel.articleList.collectAsStateWithLifecycle()
    val quotaSummary by viewModel.quotaSummary.collectAsStateWithLifecycle(initialValue = null)
    val presentedArticles = rememberPresentedArticles(articleList)
    val articles = presentedArticles.items
    val noteFilterSettings = rememberNoteFilterSettings()
    val searchResults = viewModel.searchResults.collectAsLazyPagingItems()

    val onMarkAllRead = { range: MarkRead ->
        viewModel.markAllRead(
            onArticlesCleared = {
                scope.launchUI {
                    drawerState.open()
                }
            },
            range = range,
        )
    }

    val search = ArticleSearch(
        query = searchQuery,
        start = { viewModel.startSearch() },
        clear = { viewModel.clearSearch() },
        update = viewModel::updateSearch,
        state = searchState,
    )

    val snackbarHostState = remember { SnackbarHostState() }
    val drawerSnackbarHostState = remember { SnackbarHostState() }

    val confirmMarkAllReadEnabled by appPreferences.articleListOptions.confirmMarkAllRead.asState()
    val markAllReadButtonPosition by appPreferences.articleListOptions.markReadButtonPosition.asState()
    var isMarkAllReadDialogOpen by remember { mutableStateOf(false) }

    // The journal is about the whole issue, so it stays out of a single feed, a single folder and a
    // saved search; the magazine grid keeps its own layout as well. Computed here because the
    // unread counter below is the issue's own number in that mode.
    val isMagazineLayout = articleListLayout == ArticleListLayout.MAGAZINE
    val currentFilter = presentedArticles.filter
    // The journal is an issue of channels and reads its own query, so the reading list — the
    // owner's own set, not an issue — is drawn as a plain list whatever the grouping is.
    val useJournalLayout = articleListGrouping == ArticleListGrouping.JOURNAL &&
        !isMagazineLayout &&
        !readLater &&
        (currentFilter is ArticleFilter.Articles || currentFilter is ArticleFilter.Today)

    // What the issue actually holds: an article the per-channel limit kept out of the issue is not
    // in the counter either, so the badge can never advertise more than the list shows.
    var journalIssueRows by remember { mutableStateOf(emptyList<JournalRow>()) }
    // The reading list has no "mark all read": its rows belong to many channels, and the action
    // would clear the filter underneath the list instead of the list itself.
    val unreadCountForMode = when {
        readLater -> 0L
        useJournalLayout -> journalUnreadCount(journalIssueRows)
        else -> unreadCount
    }

    CompositionLocalProvider(
        LocalArticleActions provides articleActions,
        LocalFolderActions provides folderActions,
        LocalFeedActions provides feedActions,
        LocalSavedSearchActions provides savedSearchActions,
        LocalLabelsActions provides labelsActions,
        LocalConnectivity provides connectivity,
        LocalLinkOpener provides provideLinkOpener(context),
        LocalMarkAllReadButtonPosition provides markAllReadButtonPosition,
        LocalBadgeStyle provides badgeStyle,
        LocalUnreadCount provides unreadCountForMode,
        LocalSnackbarHost provides snackbarHostState,
        LocalNoteFilterScope provides scope,
        LocalTimeFormats provides rememberDisplayTimeFormats(),
    ) {
        val openNextFeedOnReadAll = afterReadAll == AfterReadAllBehavior.OPEN_NEXT_FEED

        val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
        val isRefreshInitialized = viewModel.refreshInitialized

        val (isUpdatePasswordDialogOpen, setUpdatePasswordDialogOpen) = rememberSaveable {
            mutableStateOf(false)
        }
        val coroutineScope = rememberCoroutineScope()
        val addFeedSuccessMessage = stringResource(R.string.add_feed_success)
        val scrollBehavior = pinnedScrollBehavior()
        val audioController: AudioPlayerController = koinInject()
        val audioEnclosure by audioController.currentAudio.collectAsState()
        val audioPlayer by audioController.player.collectAsState()
        val focusManager = LocalFocusManager.current
        val openUpdatePasswordDialog = {
            viewModel.dismissUnauthorizedMessage()
            setUpdatePasswordDialogOpen(true)
        }
        val listState = articles.rememberLazyListState()
        val gridState = articles.rememberLazyGridState()
        // The list behaviours (mark read on scroll, new-articles button, app bar reset,
        // scroll-to-selected) run against whichever state the current layout scrolls.
        val listScrollState = rememberArticleListScrollState(listState)
        val gridScrollState = rememberArticleListScrollState(gridState)
        val scrollState = if (isMagazineLayout) gridScrollState else listScrollState

        ResetScrollBehaviorEffect(
            scrollState = scrollState,
            scrollBehavior = scrollBehavior
        )

        // 0.5.50: the view model re-reads the list while a refresh pass is still running (the
        // articles of the channels that have answered show up before the last channel does). It
        // asks where the list is before it does: at the top a re-read is what the reader wants,
        // scrolled down it would slide the rows out from under him. Reported here, where both
        // list states meet, so the paged list and the magazine grid answer the same way.
        LaunchedEffect(scrollState) {
            snapshotFlow {
                scrollState.firstVisibleItemIndex to scrollState.isScrollInProgress
            }.collect { (index, scrolling) ->
                viewModel.onListScroll(index = index, scrolling = scrolling)
            }
        }

        val scrollToTop = {
            coroutineScope.launch {
                scrollState.scrollToItem(0)
            }
        }

        ScrollToSelectedArticleEffect(
            selectedArticleKey = selectedArticleID,
            articles = articles,
            scrollState = scrollState,
        )

        val newArticles = rememberNewArticlesIndicator(
            articles = presentedArticles,
            scrollState = scrollState,
            enabled = !viewModel.markReadOnScrollEnabled,
        )

        val (scrolledFilter, setScrolledFilter) = rememberSaveable(
            saver = ArticleFilter.Saver
        ) { mutableStateOf(null) }

        val presentedFilter = presentedArticles.filter

        if (presentedFilter != scrolledFilter) {
            SideEffect {
                scrollState.requestScrollToItem(0)
                setScrolledFilter(presentedFilter)
            }
        }

        LaunchedEffect(viewModel.refreshSkipReason) {
            val reason = viewModel.refreshSkipReason ?: return@LaunchedEffect
            val message = when (reason) {
                RefreshSkipReason.Mobile -> context.getString(R.string.refresh_skipped_mobile)
                RefreshSkipReason.ModelDownload -> context.getString(R.string.refresh_skipped_model_download)
                RefreshSkipReason.AlreadyFresh -> context.getString(R.string.refresh_skipped_fresh)
                RefreshSkipReason.AlreadyRunning -> context.getString(R.string.refresh_skipped_running)
            }
            snackbarHostState.showSnackbar(
                message = message,
                withDismissAction = true,
                duration = SnackbarDuration.Short,
            )
            viewModel.clearRefreshSkipReason()
        }

        val heldArticles by viewModel.heldArticles.collectAsStateWithLifecycle()
        val heldArticleIDs = remember(heldArticles) {
            heldArticles.mapTo(HashSet(heldArticles.size)) { it.id }
        }

        MarkReadOnScrollEffect(
            scrollState = scrollState,
            articles = articles,
            active = !search.isActive && !useJournalLayout,
            scrollHighWaterMark = viewModel.scrollHighWaterMark,
            updateScrollHighWaterMark = viewModel::updateScrollHighWaterMark,
            clampScrollHighWaterMark = viewModel::clampScrollHighWaterMark,
            markReadOnScroll = viewModel::markReadOnScroll,
        )

        suspend fun openNextStatus(action: suspend () -> Unit) {
            scope.launchIO { action() }
        }

        fun markAllRead(range: MarkRead) {
            if (range == MarkRead.All && confirmMarkAllReadEnabled) {
                isMarkAllReadDialogOpen = true
                return
            }

            val animateMarkRead = openNextFeedOnReadAll &&
                    nextFilter != null &&
                    canOpenNextFeed(filter, range)

            if (animateMarkRead) {
                coroutineScope.launchUI {
                    openNextStatus {
                        onMarkAllRead(range)
                    }
                }
            } else {
                onMarkAllRead(range)
            }
        }

        fun onSwipeUp() {
            when (swipeBottom) {
                ArticleListVerticalSwipe.NEXT_FEED -> {
                    coroutineScope.launchUI {
                        openNextStatus {
                            viewModel.requestNextFeed()
                        }
                    }
                }

                ArticleListVerticalSwipe.MARK_ALL_READ -> {
                    markAllRead(MarkRead.All)
                }

                ArticleListVerticalSwipe.DISABLED -> {}
            }
        }

        // P9: the header button, the row in the drawer and the pull gesture all come here; the
        // outcome is passed back so a failure can be said out loud instead of hanging.
        fun refreshAll(onResult: (Result<Unit>) -> Unit = {}) {
            viewModel.refreshAll(onResult)
        }

        fun refreshFeeds() {
            viewModel.refresh(filter)
        }

        fun openNextList(action: suspend () -> Unit) {
            coroutineScope.launchUI {
                drawerState.close()
                openNextStatus(action)
            }
        }

        fun closeDrawer() {
            coroutineScope.launchUI {
                drawerState.close()
            }
        }

        fun openDrawer() {
            coroutineScope.launchUI {
                drawerState.open()
            }
        }

        val showSnackbar = { message: String ->
            coroutineScope.launch {
                snackbarHostState.showSnackbar(
                    message,
                    withDismissAction = true,
                    duration = SnackbarDuration.Short
                )
            }
        }

        // The drawer pane sits in front of the list's own snackbar host, so a message about the
        // drawer's refresh is shown inside the drawer, at the bottom of the pane.
        val showDrawerMessage = { message: String ->
            coroutineScope.launch {
                drawerSnackbarHostState.showSnackbar(
                    message,
                    withDismissAction = true,
                    duration = SnackbarDuration.Short,
                )
            }
        }

        val onFeedAdded = { feedID: String ->
            coroutineScope.launch {
                openNextList { viewModel.selectFeed(feedID) }

                showSnackbar(addFeedSuccessMessage)
            }
        }

        fun openDrawerSelection(action: suspend () -> Unit) {
            onCloseArticle()
            openNextList(action)
        }

        val linkOpener = LocalLinkOpener.current

        fun selectArticle(article: Article) {
            if (search.isActive) {
                focusManager.clearFocus()
            }

            // The scrim only intercepts taps once the drawer settles open, so a tap mid-animation
            // reaches the list and must close the drawer itself.
            closeDrawer()

            // Feeds flagged "open in browser" skip the in-app reader, matching the widget behavior.
            val url = article.url
            if (article.openInBrowser && url != null) {
                viewModel.markReadAsync(article.id)
                linkOpener.open(url.toString().toUri())
            } else {
                val searchQuery = search.query.takeIf { search.isActive && !it.isNullOrBlank() }
                onSelectArticle(article.id, searchQuery)
            }
        }

        val selectFilter = {
            if (!filter.hasArticlesSelected()) {
                openDrawerSelection { viewModel.selectArticleFilter() }
            } else {
                closeDrawer()
            }
        }

        val selectStatus = { status: ArticleStatus ->
            if (status == filter.status && !readLater) {
                scrollToTop()
            } else {
                viewModel.selectStatus(status)
            }
        }

        val selectFeed = { feed: Feed, folderTitle: String? ->
            if (!filter.isFeedSelected(feed)) {
                openDrawerSelection { viewModel.selectFeed(feed.id, folderTitle) }
            } else {
                closeDrawer()
            }
        }

        val selectFolder = { folder: Folder ->
            if (!filter.isFolderSelected(folder)) {
                openDrawerSelection { viewModel.selectFolder(folder.title) }
            } else {
                closeDrawer()
            }
        }

        val selectSavedSearch = { savedSearch: SavedSearch ->
            if (!filter.isSavedSearchSelected(savedSearch)) {
                openDrawerSelection { viewModel.selectSavedSearch(savedSearch.id) }
            } else {
                closeDrawer()
            }
        }

        val selectToday = {
            if (!filter.hasTodaySelected()) {
                openDrawerSelection { viewModel.selectToday() }
            } else {
                closeDrawer()
            }
        }

        // Publish the drawer pane up to the window-level host. Keyed on the data so the lambda is
        // recreated (and the drawer recomposes) only when its contents change; the callbacks it
        // captures are behaviorally stable.
        val refreshFailedMessage = stringResource(R.string.feed_nav_drawer_refresh_failed)

        val drawerContent: @Composable () -> Unit = remember(
            folders, feeds, savedSearches, filter,
            statusCount, todayCount, isRefreshing,
            badgeStyle, feedActions, folderActions, savedSearchActions,
            refreshFailedMessage, pinnedFolderTitles,
        ) {
            {
                Box(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        LocalBadgeStyle provides badgeStyle,
                        LocalFeedActions provides feedActions,
                        LocalFolderActions provides folderActions,
                        LocalSavedSearchActions provides savedSearchActions,
                    ) {
                        FeedList(
                            source = viewModel.source,
                            folders = folders,
                            pinnedFolderTitles = pinnedFolderTitles,
                            onPinFolder = { viewModel.pinFolder(it) },
                            onUnpinFolder = { viewModel.unpinFolder(it) },
                            feeds = feeds,
                            onSelectFolder = selectFolder,
                            onSelectFeed = selectFeed,
                            onMarkAllRead = { viewModel.markAllRead(filter = it) },
                            onFeedAdded = { onFeedAdded(it) },
                            savedSearches = savedSearches,
                            onSelectSavedSearch = selectSavedSearch,
                            onOpenArchive = {
                                onNavigateToArchive()
                                coroutineScope.launchUI {
                                    drawerState.close()
                                }
                            },
                            onNavigateToSettings = {
                                onNavigateToSettings()
                                coroutineScope.launchUI {
                                    drawerState.close()
                                }
                            },
                            onFilterSelect = selectFilter,
                            onSelectToday = { selectToday() },
                            isRefreshing = isRefreshing,
                            onRefresh = {
                                refreshAll { result ->
                                    if (result.isFailure) {
                                        showDrawerMessage(refreshFailedMessage)
                                    }
                                }
                            },
                            filter = filter,
                            statusCount = statusCount,
                            todayCount = todayCount,
                            isReordering = viewModel.isReorderingSidebar,
                            onToggleReordering = { viewModel.toggleSidebarReordering() },
                            onMoveFolder = { folderTitle, delta ->
                                if (delta < 0) {
                                    viewModel.moveFolderUp(folderTitle)
                                } else {
                                    viewModel.moveFolderDown(folderTitle)
                                }
                            },
                            onMoveFeed = { feedID, delta ->
                                if (delta < 0) {
                                    viewModel.moveFeedUp(feedID)
                                } else {
                                    viewModel.moveFeedDown(feedID)
                                }
                            },
                        )
                    }
                    SnackbarHost(
                        hostState = drawerSnackbarHostState,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }

        // While the sidebar is being reordered a swipe over the list must not close the drawer
        // under the arrow the owner is aiming for.
        val isReorderingSidebar = viewModel.isReorderingSidebar
        LaunchedEffect(appDrawer, isReorderingSidebar) {
            appDrawer?.isReordering = isReorderingSidebar
        }
        DisposableEffect(appDrawer) {
            onDispose { appDrawer?.isReordering = false }
        }

        LaunchedEffect(appDrawer, drawerContent) {
            appDrawer?.setContent(drawerContent)
        }
        DisposableEffect(appDrawer) {
            onDispose { appDrawer?.setContent(null) }
        }

        Box(modifier = Modifier.fillMaxSize()) {
                val keyboardManager = LocalSoftwareKeyboardController.current

                CompositionLocalProvider(
                    LocalMarkAllRead provides { markAllRead(MarkRead.All) },
                ) {
                    Scaffold(
                        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.listPaneInsets(),
                        modifier = Modifier
                            .nestedScroll(scrollBehavior.nestedScrollConnection)
                            .nestedScroll(object : NestedScrollConnection {
                                override fun onPostScroll(
                                    consumed: Offset,
                                    available: Offset,
                                    source: NestedScrollSource
                                ): Offset {
                                    if (search.isActive) {
                                        keyboardManager?.hide()
                                    }

                                    return Offset.Zero
                                }
                            }),
                        topBar = {
                            ArticleListTopBar(
                                readLater = readLater,
                                onRequestJumpToTop = { scrollToTop() },
                                onNavigateToDrawer = { openDrawer() },
                                onRemoveFolder = { folderTitle, completion ->
                                    viewModel.removeFolder(
                                        folderTitle,
                                        completion
                                    )
                                },
                                scrollBehavior = scrollBehavior,
                                search = search,
                                filter = filter,
                                currentFeed = currentFeed,
                                feeds = allFeeds,
                                savedSearches = savedSearches,
                                folders = allFolders,
                                source = viewModel.source,
                            )
                        },
                        snackbarHost = {
                            SnackbarHost(hostState = snackbarHostState)
                        },
                        floatingActionButtonPosition = FabPosition.Center,
                        floatingActionButton = {
                            val audio = audioEnclosure
                            val player = audioPlayer
                            if (audio != null && player != null) {
                                AudioMiniPlayer(
                                    player = player,
                                    onClick = {
                                        closeDrawer()
                                        onSelectArticle(audio.articleID, null)
                                    },
                                    onDismiss = {
                                        audioController.dismiss()
                                    },
                                )
                            }
                        },
                        bottomBar = {
                            ArticleStatusBottomBar(
                                status = filter.status,
                                onSelectStatus = { selectStatus(it) },
                                readLaterSelected = readLater,
                                onSelectReadLater = { viewModel.selectReadLater() },
                            )
                        }
                    ) { innerPadding ->
                        ArticleListScaffold(
                            padding = innerPadding,
                            showOnboarding = showOnboarding,
                            onboarding = {
                                EmptyOnboardingView {
                                    AddFeedButton(
                                        onComplete = {
                                            onFeedAdded(it)
                                        },
                                    )
                                }
                            },
                        ) {
                            PullToRefreshBox(
                                isRefreshing = isRefreshing,
                                onRefresh = {
                                    refreshFeeds()
                                },
                                modifier = Modifier.fillMaxSize()
                            ) {
                                SwipeUpActionBox(
                                    modifier = Modifier.fillMaxSize(),
                                    enabled = canSwipeBottom,
                                    onRequestNext = {
                                        onSwipeUp()
                                    },
                                ) {
                                    val listLoaded = rememberInitialLoad(articles)

                                    // P15: the strip is pinned above the article list — outside the
                                    // list itself and outside its scrolling, for the journal and the
                                    // plain list alike, so a new subscription cannot push it down.
                                    val breakingNewsEnabled by viewModel.breakingNewsEnabled
                                        .collectAsStateWithLifecycle()
                                    val breakingHeadlines by viewModel.breakingHeadlines
                                        .collectAsStateWithLifecycle()

                                    Column(modifier = Modifier.fillMaxSize()) {
                                        if (breakingNewsEnabled && breakingHeadlines.isNotEmpty()) {
                                            BreakingNewsBlock(
                                                headlines = breakingHeadlines,
                                                onHide = viewModel::hideBreakingNews,
                                            )
                                        }

                                        Box(modifier = Modifier.weight(1f)) {
                                            if (isRefreshInitialized && listLoaded && articles.itemCount == 0) {
                                                // 0.5.36: a failed load is a message and a button, not
                                                // an empty rectangle: the list used to show nothing at
                                                // all while `refresh` stayed in Error for ever.
                                                val failed = articles.loadState.refresh is LoadState.Error

                                                EmptyArticleList(
                                                    message = when {
                                                        failed -> R.string.article_list_load_error
                                                        readLater -> R.string.article_list_empty_reading_list
                                                        else -> R.string.article_list_empty
                                                    },
                                                    onRetry = if (failed) ({ articles.retry() }) else null,
                                                )
                                            } else if (articleListLayout == ArticleListLayout.MAGAZINE) {
                                                MagazineArticleList(
                                                    articles = articles,
                                                    noteFilter = noteFilterSettings,
                                                    gridState = gridState,
                                                    selectedArticleKey = selectedArticleID,
                                                    options = rememberArticleOptions(),
                                                    dimReadArticles = presentedArticles.filter.status != ArticleStatus.STARRED,
                                                    contentPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding()),
                                                    onSelect = { article ->
                                                        selectArticle(article.article)
                                                    },
                                                    onMarkAllRead = { range ->
                                                        onMarkAllRead(range)
                                                    },
                                                    enableMarkReadOnScroll = viewModel.markReadOnScrollEnabled,
                                                    showNewArticles = newArticles.isVisible,
                                                    scrollToTop = { scrollToTop() },
                                                )
                                            } else if (useJournalLayout) {
                                                ArticleListJournal(
                                                    filter = currentFilter,
                                                    since = presentedArticles.since,
                                                    perFeedLimit = journalPerFeedLimit,
                                                    onIssueChange = { journalIssueRows = it },
                                                    itemFor = viewModel::itemFor,
                                                    translationVersion = translationVersion,
                                                    noteFilter = noteFilterSettings,
                                                    selectedArticleKey = selectedArticleID,
                                                    listState = listState,
                                                    onSelect = { article ->
                                                        selectArticle(article)
                                                    },
                                                    onMarkAllRead = { range ->
                                                        onMarkAllRead(range)
                                                    },
                                                    dimReadArticles = currentFilter.status != ArticleStatus.STARRED,
                                                    readArticleIDs = heldArticleIDs,
                                                    contentPadding = PaddingValues(
                                                        bottom = innerPadding.calculateBottomPadding()
                                                    ),
                                                )
                                            } else {
                                                ArticleList(
                                                    articles = articles,
                                                    noteFilter = noteFilterSettings,
                                                    contentPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding()),
                                                    quotaSummary = quotaSummary.takeUnless { readLater },
                                                    onShowAllQuotaArticles = { viewModel.showAllQuotaArticles() },
                                                    onHideQuotaExtras = { viewModel.hideQuotaExtras() },
                                                    selectedArticleKey = selectedArticleID,
                                                    listState = listState,
                                                    enableMarkReadOnScroll = viewModel.markReadOnScrollEnabled,
                                                    dimReadArticles = presentedArticles.filter.status != ArticleStatus.STARRED,
                                                    showNewArticles = newArticles.isVisible,
                                                    scrollToTop = { scrollToTop() },
                                                    onMarkAllRead = { range ->
                                                        onMarkAllRead(range)
                                                    },
                                                    onSelect = { article ->
                                                        selectArticle(article.article)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

            AnimatedVisibility(
                visible = search.isActive,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                val searchListState = androidx.compose.foundation.lazy.rememberLazyListState()
                val searchHighWaterMark = rememberSaveable { mutableIntStateOf(-1) }
                val (scrolledQuery, setScrolledQuery) = rememberSaveable { mutableStateOf<String?>(null) }

                if (searchQuery != scrolledQuery) {
                    SideEffect {
                        searchListState.requestScrollToItem(0)
                        searchHighWaterMark.intValue = -1
                        setScrolledQuery(searchQuery)
                    }
                }

                MarkReadOnScrollEffect(
                    scrollState = rememberArticleListScrollState(searchListState),
                    articles = searchResults,
                    active = true,
                    scrollHighWaterMark = searchHighWaterMark.intValue,
                    updateScrollHighWaterMark = { index ->
                        searchHighWaterMark.intValue = maxOf(searchHighWaterMark.intValue, index)
                    },
                    clampScrollHighWaterMark = { itemCount ->
                        searchHighWaterMark.intValue = minOf(searchHighWaterMark.intValue, itemCount - 1)
                    },
                    markReadOnScroll = viewModel::markReadOnScroll,
                )

                SearchView(
                    search = search,
                    results = searchResults,
                    listState = searchListState,
                    selectedArticleID = selectedArticleID,
                    dimReadArticles = filter.status != ArticleStatus.STARRED,
                    enableMarkReadOnScroll = viewModel.markReadOnScrollEnabled,
                    scope = searchScope,
                    external = externalSearch,
                    channelSuggestions = channelSuggestions,
                    canFindChannels = viewModel.canFindChannels,
                    onFindChannels = viewModel::findChannels,
                    onAddChannel = viewModel::addSuggestedChannel,
                    onScopeChange = viewModel::setSearchScope,
                    onRetryExternal = viewModel::retryExternalSearch,
                    onSaveQuery = viewModel::saveSearch,
                    onMarkAllRead = onMarkAllRead,
                    onSelect = { article -> selectArticle(article.article) },
                )
            }
        }

        if (isMarkAllReadDialogOpen) {
            MarkAllReadDialog(
                onConfirm = {
                    isMarkAllReadDialogOpen = false
                    onMarkAllRead(MarkRead.All)
                },
                onDismissRequest = {
                    isMarkAllReadDialogOpen = false
                },
            )
        }

        if (viewModel.showUnauthorizedMessage) {
            UnauthorizedAlertDialog(
                onConfirm = openUpdatePasswordDialog,
                onDismissRequest = viewModel::dismissUnauthorizedMessage,
            )
        }

        if (isUpdatePasswordDialogOpen) {
            UpdateAuthDialog(
                onSuccess = { message ->
                    setUpdatePasswordDialogOpen(false)
                    showSnackbar(message)
                },
                onDismissRequest = {
                    setUpdatePasswordDialogOpen(false)
                }
            )
        }

        labelsActions.selectedArticleID?.let { articleID ->
            LabelBottomSheet(
                articleID = articleID,
                savedSearches = labelsActions.savedSearches,
                articleLabels = labelsActions.articleLabels,
                onAddLabel = { savedSearchID ->
                    labelsActions.addLabel(articleID, savedSearchID)
                },
                onRemoveLabel = { savedSearchID ->
                    labelsActions.removeLabel(articleID, savedSearchID)
                },
                onCreateLabel = labelsActions.createLabel,
                onDismissRequest = labelsActions.closeSheet
            )
        }

        BackHandler(search.isActive) {
            search.clear()
        }

        val exitHint = stringResource(R.string.back_press_again_to_exit)
        val activity = LocalActivity.current

        // One handler, one chain: search above, detail in NavDisplay, everything else here.
        ArticleListBackHandler(
            filter,
            onRequestFilter = selectFilter,
            onRequestFolder = selectFolder,
            onExitHint = { showSnackbar(exitHint) },
            onExit = { activity?.finish() },
            enabled = selectedArticleID == null && !search.isActive,
            isDrawerOpen = drawerState.isOpen,
            openDrawer = {
                openDrawer()
            },
            closeDrawer = {
                closeDrawer()
            }
        )
    }
}

@Composable
fun rememberArticleActions(viewModel: ArticleScreenViewModel): ArticleActions {
    return remember {
        ArticleActions(
            markRead = viewModel::markReadAsync,
            markUnread = viewModel::markUnreadAsync,
            star = viewModel::addStarAsync,
            unstar = viewModel::removeStarAsync,
            saveExternally = viewModel::saveArticleExternallyAsync,
            saveForLater = viewModel::saveForLater,

            showSaveForLater = viewModel.source.supportsReadLater,
        )
    }
}

@Composable
fun rememberFolderActions(viewModel: ArticleScreenViewModel): FolderActions {
    return remember {
        FolderActions(
            updateExpanded = viewModel::expandFolder,
            removeFolder = { folderTitle, completion ->
                viewModel.removeFolder(folderTitle, completion)
            },
            pinFolder = viewModel::pinFolder,
            unpinFolder = viewModel::unpinFolder,
        )
    }
}

@Composable
fun rememberFeedActions(viewModel: ArticleScreenViewModel): FeedActions {
    return remember {
        FeedActions(
            updateOpenInBrowser = { feedID, openInBrowser ->
                viewModel.updateOpenInBrowser(feedID, openInBrowser)
            },
            removeFeed = { feedID, completion ->
                viewModel.removeFeed(feedID, completion)
            },
            toggleUnreadBadge = { feedID, show ->
                viewModel.toggleFeedUnreadBadge(feedID, show)
            },
            reloadIcon = { feedID ->
                viewModel.reloadFavicon(feedID)
            }
        )
    }
}

@Composable
fun rememberLabelsActions(
    viewModel: ArticleScreenViewModel,
    savedSearches: List<SavedSearch>,
): LabelsActions {
    var selectedArticleID by remember { mutableStateOf<String?>(null) }

    val articleLabels by viewModel.getArticleLabels(selectedArticleID)
        .collectAsState(initial = emptyList())

    return remember(savedSearches, selectedArticleID, articleLabels) {
        LabelsActions(
            source = viewModel.source,
            showLabels = viewModel.source.supportsLabels,
            savedSearches = savedSearches,
            selectedArticleID = selectedArticleID,
            articleLabels = articleLabels,
            openSheet = { selectedArticleID = it },
            closeSheet = { selectedArticleID = null },
            addLabel = viewModel::addLabelAsync,
            removeLabel = viewModel::removeLabelAsync,
            createLabel = viewModel::createLabel,
        )
    }
}

@Composable
fun rememberSavedSearchActions(viewModel: ArticleScreenViewModel): SavedSearchActions {
    return remember {
        SavedSearchActions(
            toggleUnreadBadge = { id, show ->
                viewModel.toggleSavedSearchUnreadBadge(id, show)
            },
            delete = { id -> viewModel.deleteSavedSearch(id) },
            canDelete = viewModel.canDeleteSavedSearches,
        )
    }
}

fun canOpenNextFeed(
    filter: ArticleFilter,
    range: MarkRead,
): Boolean {
    return range is MarkRead.All && filter !is ArticleFilter.Articles
}

@OptIn(FlowPreview::class)
@Composable
private fun rememberInitialLoad(items: LazyPagingItems<*>): Boolean {
    // 0.5.36: an error is an answer too. A list whose first load failed never reached NotLoading,
    // so the empty state was never drawn and the screen stayed an empty rectangle with a heading
    // and a badge over it.
    var loaded by remember(items) {
        mutableStateOf(
            items.loadState.refresh is LoadState.NotLoading || items.loadState.refresh is LoadState.Error
        )
    }

    LaunchedEffect(items) {
        snapshotFlow { items.loadState.refresh }.first {
            it is LoadState.NotLoading || it is LoadState.Error
        }
        loaded = true
    }

    return loaded
}

@Composable
private fun MarkReadOnScrollEffect(
    scrollState: ArticleListScrollState,
    articles: LazyPagingItems<ArticleItem>,
    active: Boolean,
    scrollHighWaterMark: Int,
    updateScrollHighWaterMark: (Int) -> Unit,
    clampScrollHighWaterMark: (Int) -> Unit,
    markReadOnScroll: (String) -> Unit,
) {
    val appPreferences = koinInject<AppPreferences>()

    val enabled by appPreferences
        .articleListOptions
        .markReadOnScroll
        .collectChangesWithCurrent()

    val currentArticles by rememberUpdatedState(articles)
    val currentHighWaterMark by rememberUpdatedState(scrollHighWaterMark)
    val currentActive by rememberUpdatedState(active)

    if (enabled) {
        LaunchedEffect(scrollState) {
            snapshotFlow { currentArticles.itemCount }
                .distinctUntilChanged()
                .collect(clampScrollHighWaterMark)
        }

        LaunchedEffect(scrollState) {
            snapshotFlow {
                scrollState.firstVisibleItemIndex - 1
            }
                .distinctUntilChanged()
                .debounce(500)
                .collect { scrolledPastIndex ->
                    CapyLog.debug(
                        "mark_read_on_scroll:collect", mapOf(
                            "scrolledPastIndex" to scrolledPastIndex,
                            "highWaterMark" to currentHighWaterMark,
                            "itemCount" to currentArticles.itemCount,
                        )
                    )
                    // The mark starts from where the list opened, not from the top: a list that
                    // opens a row below the top has that row on screen, and marking it at once used
                    // to drop it out of the unread list and move everything up. The reader has to
                    // scroll at least one card further before anything above the viewport counts.
                    //
                    // The baseline is fixed on the first collect after a reset or an opening even
                    // when the list opens at the very top, where the first collect arrives with -1:
                    // a starting mark of -1 means "nothing is marked yet", not "no baseline". It is
                    // logged either way, so an opening leaves `mark_read_on_scroll:baseline` in the
                    // log without a touch of the list. Nothing is marked while the mark is -1: the
                    // boundary needs an index strictly above it.
                    if (currentHighWaterMark < 0) {
                        CapyLog.debug(
                            "mark_read_on_scroll:baseline", mapOf(
                                "scrolledPastIndex" to scrolledPastIndex,
                            )
                        )
                        updateScrollHighWaterMark(scrolledPastIndex)
                        return@collect
                    }
                    // The mark only moves while the list is the surface being read: a watermark that
                    // grows in the background would silently skip articles that were never shown.
                    if (currentActive &&
                        scrolledPastIndex > currentHighWaterMark &&
                        scrolledPastIndex < currentArticles.itemCount
                    ) {
                        updateScrollHighWaterMark(scrolledPastIndex)
                        val boundaryArticle = currentArticles[scrolledPastIndex]
                        if (boundaryArticle != null) {
                            CapyLog.debug(
                                "mark_read_on_scroll:boundary", mapOf(
                                    "articleID" to boundaryArticle.id,
                                    "index" to scrolledPastIndex,
                                )
                            )
                            markReadOnScroll(boundaryArticle.id)
                        }
                    }
                }
        }

        // 0.5.46: the end of the list closes the mark. The rule above marks the row that left the
        // top of the viewport, so the last screen — which never leaves it — stayed unread however
        // far the reader scrolled. When the list can no longer move forward and the reader has
        // scrolled at all, the remainder up to the last row is marked, on the same high-water
        // mark; the same rule serves the plain list and the magazine grid (see
        // [endOfListMarkIndex]).
        LaunchedEffect(scrollState) {
            var markedEndIndex = -1

            snapshotFlow {
                Triple(
                    scrollState.canScrollForward,
                    scrollState.firstVisibleItemIndex,
                    currentArticles.itemCount,
                )
            }
                .distinctUntilChanged()
                .collect { (canScrollForward, firstVisibleIndex, itemCount) ->
                    val index = endOfListMarkIndex(
                        itemCount = itemCount,
                        canScrollForward = canScrollForward,
                        firstVisibleItemIndex = firstVisibleIndex,
                        highWaterMark = currentHighWaterMark,
                    ) ?: return@collect

                    // The same guard as the rule above: the mark only moves while the list is the
                    // surface being read, and the same end is never marked twice.
                    if (!currentActive || index <= markedEndIndex) return@collect

                    val lastArticle = currentArticles[index] ?: return@collect

                    markedEndIndex = index
                    CapyLog.debug(
                        "mark_read_on_scroll:end", mapOf(
                            "articleID" to lastArticle.id,
                            "index" to index,
                            "itemCount" to itemCount,
                        )
                    )
                    updateScrollHighWaterMark(index)
                    markReadOnScroll(lastArticle.id)
                }
        }
    }
}
