package com.capyreader.app.ui.articles

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.map
import androidx.paging.cachedIn
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.flowOf
import com.capyreader.app.R
import com.capyreader.app.common.isOnWifi
import com.capyreader.app.common.toast
import com.capyreader.app.notifications.NotificationHelper
import com.capyreader.app.preferences.AfterReadAllBehavior
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.preferences.ArticleListVerticalSwipe
import com.capyreader.app.refresher.BackgroundTranslationWorker
import com.capyreader.app.refresher.BreakingNewsRefresher
import com.capyreader.app.refresher.TitlePassOutcome
import com.capyreader.app.refresher.TitleTranslationQueue
import com.capyreader.app.refresher.ThumbnailPrefetch
import com.capyreader.app.ui.articles.search.ExternalSearchResults
import com.capyreader.app.ui.articles.search.ExternalSearchState
import com.capyreader.app.ui.articles.search.ChannelFinder
import com.capyreader.app.ui.articles.search.ChannelSuggestionsState
import com.capyreader.app.ui.articles.search.SearchScope
import com.capyreader.app.ui.components.SearchState
import com.capyreader.app.ui.widget.WidgetUpdater
import com.capyreader.app.translation.TranslationEngines
import com.capyreader.app.ui.articles.feeds.PINNED_LIMIT
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.jocmp.capy.Account
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.ArticleStatus.UNREAD
import com.jocmp.capy.Feed
import com.jocmp.capy.Folder
import com.jocmp.capy.MarkRead
import com.jocmp.capy.SavedSearch
import com.jocmp.capy.articles.ArticleContent
import com.jocmp.capy.articles.SidebarItem
import com.jocmp.capy.common.UnauthorizedError
import com.jocmp.capy.common.launchIO
import com.jocmp.capy.common.launchUI
import com.jocmp.capy.common.withIOContext
import com.jocmp.capy.common.withUIContext
import com.jocmp.capy.countToday
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.news.BreakingHeadline
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.fragmentHash
import com.jocmp.capy.translation.translationTitle
import com.jocmp.capy.channels.FeedRelevanceScorer
import com.jocmp.capy.news.ExternalNewsSearch
import okhttp3.OkHttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.OffsetDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalCoroutinesApi::class)
class ArticleScreenViewModel(
    private val account: Account,
    private val appPreferences: AppPreferences,
    private val application: Application,
    private val notificationHelper: NotificationHelper,
    private val articleCutoff: ArticleSessionCutoff,
    externalNewsSearch: ExternalNewsSearch = ExternalNewsSearch(client = OkHttpClient()),
    private val breakingNews: BreakingNewsRefresher,
    private val thumbnailPrefetch: ThumbnailPrefetch = ThumbnailPrefetch { },
    feedRelevanceScorer: FeedRelevanceScorer? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val syncFlushInterval: Duration? = SYNC_FLUSH_INTERVAL,
    /** The translation cache behind the translated titles of the list; null when DI has none. */
    private val translationRecords: TranslationRecords? = null,
    private val translationEngines: TranslationEngines? = null,
    /** P7: the pass over the headlines after a manual refresh; null when DI has no rule. */
    private val titleQueue: TitleTranslationQueue? = null,
) : AndroidViewModel(application) {
    /**
     * Наряд 4a: where the translated lines of the list come from — the cache in the database, read
     * through its own layer, so a translation stored by an earlier run of the app is still there.
     * Null when dependency injection has no cache, and then every row shows the original.
     */
    private val translatedLines: TranslatedLinesSource? = translationRecords?.let { records ->
        TranslatedLinesSource(
            records = records,
            targetLanguage = { translationTargetLanguage() },
            engine = { feedEngineOption.id },
        )
    }

    /** Bumped whenever the cache moves; the line cache of the rows is cleared on it. */
    @Volatile
    private var translationGeneration = 0L

    /**
     * Moves when a stored batch lands in `translation_segments` — one emission per transaction, not
     * one per row. The first emission goes out at once, so the list is never held back by the
     * window that a later batch waits out (FlowPreview for `debounce`).
     */
    @OptIn(FlowPreview::class)
    private val translationTicks: Flow<Long> =
        translationRecords?.cacheVersion()
            ?.withIndex()
            ?.debounce { (index, _) -> if (index == 0) FIRST_TRANSLATION_TICK_MS else TRANSLATION_DEBOUNCE_MS }
            ?.map { it.value }
            ?: flowOf(0L)

    /**
     * 0.5.40: how many times the cache has moved, for the layouts that do not read the pager (the
     * journal builds its own issue from the database). One shared count, so the journal and the
     * paged list follow the same writes.
     */
    val translationVersion: StateFlow<Long> = translationTicks
        .scan(0L) { seen, _ -> seen + 1 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)
    private val externalSearch = ExternalSearchState(
        search = externalNewsSearch,
        scope = viewModelScope,
    )

    /**
     * M12, step 7: "Find channels" in the web tab. Null when dependency injection has no scorer,
     * and disabled without a key — either way the button is not shown.
     */
    private val channelFinder = feedRelevanceScorer?.let { scorer ->
        ChannelFinder(
            account = account,
            scorer = scorer,
            scope = viewModelScope,
            dispatcher = ioDispatcher,
        )
    }

    private var refreshJob: Job? = null

    /**
     * 0.5.50: where the list is scrolled, as the list reports it (see [onListScroll]). The live
     * re-read of the list during a pass ([onRefreshProgress]) asks these before it touches the
     * issue: at the top, a re-read shows the new articles where the reader expects them; scrolled
     * down, the same re-read would slide the rows out from under the reader.
     */
    @Volatile
    private var listScrollIndex: Int = 0

    @Volatile
    private var listScrollInProgress: Boolean = false

    /**
     * 0.5.37: when the list last asked for a pass over the headlines because rows were still
     * untranslated. A row is read against the cache as it is drawn, so this runs often; the
     * question is asked once every [TITLE_PASS_REQUEST_INTERVAL_MILLIS] at most, and a pass already
     * queued is not queued twice (WorkManager keeps one job of that name).
     */
    private var lastTitlePassRequestAt = 0L

    var refreshSkipReason by mutableStateOf<RefreshSkipReason?>(null)
        private set

    fun clearRefreshSkipReason() {
        refreshSkipReason = null
    }

    /**
     * 0.5.37: one pass over the headlines, if the list still has rows the cache does not hold. The
     * check itself costs no query: [TranslatedLinesSource.hasMissing] reads what drawing the rows
     * already found out.
     */
    private suspend fun requestTitlePassIfRowsMissing() {
        val queue = titleQueue ?: return
        val source = translatedLines ?: return

        if (!translationEnabled()) return
        if (!source.hasMissing()) return

        val now = System.currentTimeMillis()

        if (now - lastTitlePassRequestAt < TITLE_PASS_REQUEST_INTERVAL_MILLIS) return

        lastTitlePassRequestAt = now

        withContext(ioDispatcher) { queue.afterRefresh() }
    }

    /** The list's own queries, for the one list built in Kotlin rather than by a pager. */
    private val articleRecords = ArticleRecords(account.database)

    private val listSession = MutableStateFlow(
        ListSession(filter = appPreferences.filter.get(), since = OffsetDateTime.now())
    )

    /**
     * The owner's reading list: "Список для чтения" — what he saved for later. It is not a status
     * of an article but a list of its own, so it sits beside the filter instead of inside it: the
     * filter and its persisted status stay untouched, and any other selection leaves the list.
     */
    private val _readLater = MutableStateFlow(false)

    val readLater: StateFlow<Boolean> = _readLater

    /**
     * "Show all" for the per-feed daily quota. Part of the pager key, so toggling it rebuilds the
     * pager — and the pager's count query — together. Reset whenever the list session restarts.
     */
    private val _quotaBypass = MutableStateFlow(false)

    val quotaBypass: StateFlow<Boolean> = _quotaBypass

    private val _filter = MutableStateFlow(listSession.value.filter)

    val filter: StateFlow<ArticleFilter> = _filter

    val listSwipeBottom =
        appPreferences.articleListOptions.swipeBottom.stateIn(viewModelScope)

    private val _searchQuery = MutableStateFlow("")

    private val _searchState = MutableStateFlow(SearchState.INACTIVE)

    /**
     * The one "a refresh is running" flag. The sidebar's refresh button and the pull-to-refresh
     * gesture both start through [refresh], which raises it before any work and drops it in a
     * `finally`, so a failed or cancelled refresh never leaves the button spinning.
     */
    private val _isRefreshing = MutableStateFlow(false)

    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    /**
     * M12: "change order" mode in the sidebar. While it is on the list rows trade their tap area
     * for up/down arrows, so the drawer is not expected to be swiped open or closed.
     */
    var isReorderingSidebar by mutableStateOf(false)
        private set

    fun toggleSidebarReordering() {
        isReorderingSidebar = !isReorderingSidebar
    }

    fun stopSidebarReordering() {
        isReorderingSidebar = false
    }

    fun moveFeedUp(feedID: String) = moveFeed(feedID = feedID, delta = -1)

    fun moveFeedDown(feedID: String) = moveFeed(feedID = feedID, delta = 1)

    fun moveFolderUp(folderTitle: String) = moveFolder(folderTitle = folderTitle, delta = -1)

    fun moveFolderDown(folderTitle: String) = moveFolder(folderTitle = folderTitle, delta = 1)

    /** Order is local: the account writes `sidebar_order`, no delegate is asked. */
    private fun moveFeed(feedID: String, delta: Int) {
        viewModelScope.launchIO { account.moveSidebarFeed(feedID = feedID, delta = delta) }
    }

    private fun moveFolder(folderTitle: String, delta: Int) {
        viewModelScope.launchIO { account.moveSidebarFolder(title = folderTitle, delta = delta) }
    }

    var refreshInitialized by mutableStateOf(false)
        private set

    private var _scrollHighWaterMark by mutableIntStateOf(-1)

    val scrollHighWaterMark: Int
        get() = _scrollHighWaterMark

    /**
     * The articles this scroll already marked read, still drawn in the open list. The pager puts
     * them back into the page the query returns (see [HeldArticlesPagingSource]), so a row that
     * becomes read stays where it was — dimmed — instead of dropping out from under the reader.
     * The next opening of the list, a filter change and a pull-to-refresh drop them.
     */
    private val _heldArticles = MutableStateFlow<List<Article>>(emptyList())

    val heldArticles: StateFlow<List<Article>> = _heldArticles

    val markReadOnScrollEnabled: Boolean
        get() = appPreferences.articleListOptions.markReadOnScroll.get()

    private var _showUnauthorizedMessage by mutableStateOf(UnauthorizedMessageState.HIDE)

    val afterReadAll =
        appPreferences.articleListOptions.afterReadAllBehavior.stateIn(viewModelScope)

    /**
     * Every number the sidebar draws, taken as one snapshot and under one status — the same
     * [countableStatus] the "All"/"Unread" row and the article count use. Feeds, folders, saved
     * searches and the headline total therefore move together: reading an article takes one off the
     * feed, off its folder and off the unread row, whatever the sidebar is filtered by. Counting
     * each row on its own turned a read article into different numbers in different places.
     */
    private val _counts: Flow<ArticleCounts> = filter.flatMapLatest { latestFilter ->
        val status = countableStatus(latestFilter)

        // The badge counts under the list's own quota rule: when the list is showing everything a
        // feed has, so does the badge. Otherwise a feed with a daily quota would advertise more
        // unread articles than its list can show.
        combine(
            _quotaBypass.flatMapLatest { quotaBypass ->
                account.countAll(
                    status = status,
                    query = null,
                    since = null,
                    ignoreQuota = quotaBypass,
                )
            },
            account.countAllBySavedSearch(status),
            account.countAllByStatus(status),
        ) { feeds, savedSearches, total ->
            ArticleCounts(feeds = feeds, savedSearches = savedSearches, total = total)
        }
    }

    // The list pager is filter-only: it must stay in lockstep with the reader's neighbor query
    // (which keys off the persisted filter), so search no longer participates here.
    private var articleListScope: CoroutineScope? = null

    private var articleListKey = listPagerKey(
        session = listSession.value,
        sort = sortOrder(listSession.value.filter),
        quotaBypass = _quotaBypass.value,
    )

    private val _articleList = MutableStateFlow(buildArticleList(articleListKey))

    val articleList: StateFlow<ArticleListPage> = _articleList

    /**
     * M6: by default a search looks through every feed, not only the one currently open; the chip
     * "My subscriptions" narrows it back to the open list.
     */
    private val _searchAllFeeds = MutableStateFlow(true)

    val searchAllFeeds: StateFlow<Boolean> = _searchAllFeeds

    private val _searchScope = MutableStateFlow(SearchScope.SUBSCRIPTIONS)

    val searchScope: StateFlow<SearchScope> = _searchScope

    private val _breakingNewsHidden = MutableStateFlow(false)

    val breakingNewsEnabled: StateFlow<Boolean> = appPreferences.breakingNewsEnabled
        .stateIn(viewModelScope)

    /**
     * M7: the pinned block. Empty when the block is switched off in settings, hidden for this
     * session, or the feeds had nothing fresh to show.
     */
    val breakingHeadlines: StateFlow<List<BreakingHeadline>> = combine(
        breakingNews.headlines,
        breakingNewsEnabled,
        _breakingNewsHidden,
    ) { headlines, enabled, hidden ->
        if (enabled && !hidden) headlines else emptyList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val externalSearchResults: StateFlow<ExternalSearchResults>
        get() = externalSearch.results

    val channelSuggestions: StateFlow<ChannelSuggestionsState> =
        channelFinder?.state ?: MutableStateFlow(ChannelSuggestionsState())

    val canFindChannels: Boolean
        get() = channelFinder?.isEnabled == true

    // Search has its own pager so it can filter freely without disturbing the list above.
    val searchResults: Flow<PagingData<ArticleItem>> =
        combine(
            _searchQuery,
            listSession.flatMapLatest(::listPagerKeys),
            _searchAllFeeds,
        ) { query, key, allFeeds ->
            if (allFeeds) {
                key.copy(
                    filter = ArticleFilter.Articles(ArticleStatus.ALL),
                    query = query,
                    readLater = false,
                )
            } else {
                key.copy(query = query)
            }
        }.flatMapLatest { key ->
            if (key.query.isNullOrBlank()) flowOf(PagingData.empty()) else pagerFlow(key)
        }.cachedIn(viewModelScope).withTranslatedItems()

    private fun listPagerKey(
        session: ListSession,
        sort: SortOrder,
        quotaBypass: Boolean,
        readLater: Boolean = false,
    ) = ArticlePagerKey(
        filter = session.filter,
        query = null,
        since = session.since,
        sort = sort,
        quotaBypass = quotaBypass,
        readLater = readLater,
    )

    private fun listPagerKeys(session: ListSession): Flow<ArticlePagerKey> =
        combine(
            appPreferences.articleListOptions.getSortOrder(session.filter).changes(),
            _quotaBypass,
            _readLater,
        ) { sort, quotaBypass, readLater ->
            listPagerKey(
                session = session,
                sort = sort,
                quotaBypass = quotaBypass,
                readLater = readLater,
            )
        }

    private fun sortOrder(filter: ArticleFilter) =
        appPreferences.articleListOptions.getSortOrder(filter).get()

    private fun buildArticleList(key: ArticlePagerKey): ArticleListPage {
        articleListScope?.cancel()

        val parent = viewModelScope.coroutineContext
        val scope = CoroutineScope(parent + SupervisorJob(parent.job))
        articleListScope = scope
        articleListKey = key

        return ArticleListPage(
            filter = key.filter,
            sortOrder = key.sort,
            since = key.since,
            articles = pagerFlow(key).cachedIn(scope).withTranslatedItems(),
        )
    }

    /**
     * Наряд 4a: the single point where a translation reaches the list. `cachedIn` sits before the
     * combine, so what the background pass stored re-maps the pages the pager already holds instead
     * of starting the list over, and every row is an [ArticleItem] before any layout reads it — no
     * layout has to know the cache exists.
     */
    @OptIn(FlowPreview::class)
    private fun Flow<PagingData<Article>>.withTranslatedItems(): Flow<PagingData<ArticleItem>> =
        combine(translationVersion) { page, version ->
            translationGeneration = maxOf(translationGeneration + 1, version)
            page
        }.map { page ->
            page.map { article -> itemFor(article) }
        }

    /**
     * One row of the list, ready to draw: the cached translation when there is one, the article's
     * own lines otherwise. Reads the cache, never writes it; used by the journal too, which builds
     * its issue from the database rather than from the pager.
     */
    suspend fun itemFor(article: Article): ArticleItem {
        val source = translatedLines

        if (source == null || !translationEnabled()) {
            return article.toItem(translated = null)
        }

        // 0.5.40: the generation is the cache's own count, so the journal — which reads the cache
        // without going through the pager — never hands the source a stale "this line is missing".
        val generation = maxOf(translationGeneration, translationVersion.value)

        return article.toItem(translated = source.lines(article, generation = generation))
    }

    private fun pagerFlow(key: ArticlePagerKey): Flow<PagingData<Article>> {
        if (key.readLater) return readLaterPager()

        return account.buildArticlePager(
            filter = key.filter,
            query = key.query,
            sortOrder = key.sort,
            since = key.since,
            ignoreQuota = key.quotaBypass,
            wholeHistory = showsWholeHistory(query = key.query, status = key.filter.status),
            held = heldArticlesFor(key),
        ).flow
    }

    /**
     * Only the unread list drops a row the moment it is marked read; every other list keeps it by
     * itself, so holding there would only draw the same article twice.
     */
    private fun heldArticlesFor(key: ArticlePagerKey): () -> List<Article> {
        if (key.filter.status != UNREAD) {
            return { emptyList() }
        }

        return { _heldArticles.value }
    }

    /**
     * The owner's list: what he saved for later, picked out of the whole history by
     * [readLaterArticles]. The candidates come from `ArticleRecords.readLaterCandidates` — the whole history, the
     * channel's daily quota ignored — so age and the quota cannot cut the list; the rule itself is
     * the one pure function the tests read.
     *
     * Both queries are watched, so the list follows the database: saving an article writes a page
     * into the read-later feed, and the next emission carries it — no restart and no manual refresh.
     */
    private fun readLaterPager(): Flow<PagingData<Article>> = combine(
        articleRecords.readLaterCandidatesFlow(),
        articleRecords.readLaterURLsFlow(),
        articleRecords.readLaterFeedIDsFlow(),
    ) { candidates, savedURLs, savedPageFeedIDs ->
        readLaterArticles(
            candidates = candidates,
            savedURLs = savedURLs,
            savedPageFeedIDs = savedPageFeedIDs.toSet(),
        )
    }.map { articles ->
        PagingData.from(articles)
    }

    /** The list's quota footer: how many articles are shown vs. how many the quota hides. */
    val quotaSummary: Flow<ArticleQuotaSummary?> =
        combine(filter, _quotaBypass) { latestFilter, bypass -> latestFilter to bypass }
            .flatMapLatest { (latestFilter, bypass) ->
                if (latestFilter is ArticleFilter.Feeds || latestFilter is ArticleFilter.Folders) {
                    combine(
                        account.countUnread(
                            filter = latestFilter,
                            query = null,
                            ignoreQuota = bypass,
                        ),
                        account.countQuotaHidden(latestFilter),
                    ) { shown, hidden ->
                        if (hidden == 0L) {
                            null
                        } else {
                            ArticleQuotaSummary(
                                shown = shown,
                                total = if (bypass) shown else shown + hidden,
                                bypass = bypass,
                            )
                        }
                    }
                } else {
                    flowOf(null)
                }
            }

    fun showAllQuotaArticles() {
        _quotaBypass.value = true
    }

    fun hideQuotaExtras() {
        _quotaBypass.value = false
    }

    val folders: Flow<List<Folder>> = combine(
        account.folders,
        _counts,
        filter,
    ) { folders, counts, filter ->
        folders.map { copyFolderCounts(it, counts.feeds, filter) }
            .withPositiveCount(filter.status)
    }

    val savedSearches: Flow<List<SavedSearch>> = combine(
        account.savedSearches,
        _counts,
        filter,
    ) { searches, counts, filter ->
        searches.map { copySavedSearchCounts(it, counts.savedSearches) }
            .withPositiveCount(filter.status)
    }

    val allFeeds = account.taggedFeeds

    val showOnboarding = allFeeds.map { it.isEmpty() && account.source == Source.LOCAL }

    val allSavedSearches = account.savedSearches

    val allFolders = account.folders

    val topLevelFeeds = combine(
        account.feeds,
        _counts,
        filter,
    ) { feeds, counts, filter ->
        feeds.filter { !it.isReadLater }
            .map { copyFeedCounts(it, counts.feeds) }
            .withPositiveCount(filter.status)
    }

    val currentFeed: Flow<Feed?> = combine(allFeeds, filter) { feeds, filter ->
        if (filter is ArticleFilter.Feeds) {
            feeds.find { it.id == filter.feedID }
        } else {
            null
        }
    }

    private val sidebar: Flow<List<SidebarItem>> = combine(
        savedSearches,
        folders,
        topLevelFeeds,
        filter,
    ) { searches, folders, feeds, filter ->
        SidebarItem.buildList(
            status = filter.status,
            savedSearches = searches,
            folders = folders,
            feeds = feeds,
        )
    }

    private val _sidebarItem = MutableStateFlow<SidebarItem?>(null)

    private val sidebarListener: Flow<SidebarItem?> =
        combine(
            listSwipeBottom,
            sidebar,
            filter,
        ) { swipeBottom, sidebar, filter ->
            if (swipeBottom == ArticleListVerticalSwipe.DISABLED) {
                return@combine null
            }

            val found = sidebar.find { it.isSelected(filter) }
            if (found != null) return@combine found

            val stale = _sidebarItem.value?.takeIf { it.isSelected(filter) }
                ?: return@combine null

            SidebarItem(
                toFilter = stale.toFilter,
                isSelected = stale.isSelected,
                next = findFreshItem(stale, sidebar, filter.status),
            )
        }

    private fun findFreshItem(
        stale: SidebarItem,
        sidebar: List<SidebarItem>,
        status: ArticleStatus,
    ): SidebarItem? {
        var search: SidebarItem? = stale.next

        while (search != null) {
            val searchFilter = search.toFilter(status)
            val match = sidebar.find { it.isSelected(searchFilter) }
            if (match != null) {
                return match
            }
            search = search.next
        }

        return null
    }

    val statusCount: Flow<Long> = _counts.map { it.total }

    val todayCount: Flow<Long> = _counts.combine(filter) { _, filter ->
        account.countToday(countableStatus(filter))
    }

    val unreadCount: Flow<Long> = combine(
        filter,
        _searchQuery,
    ) { filter, query ->
        account.countUnread(filter = filter, query = query)
    }.flatMapLatest {
        it
    }


    val showUnauthorizedMessage: Boolean
        get() = _showUnauthorizedMessage == UnauthorizedMessageState.SHOW

    val searchQuery: Flow<String>
        get() = _searchQuery

    val searchState: Flow<SearchState>
        get() = _searchState

    val nextFilter: Flow<SidebarItem?> = _sidebarItem.map { it?.next }

    init {
        viewModelScope.launch {
            listSession.flatMapLatest(::listPagerKeys).collect { key ->
                if (key != articleListKey) {
                    _articleList.value = buildArticleList(key)
                }
            }
        }

        viewModelScope.launch {
            appPreferences.filter.changes().collect { persisted ->
                if (persisted != latestFilter) {
                    applyFilter(persisted)
                }
            }
        }

        viewModelScope.launch {
            sidebarListener.collect {
                _sidebarItem.value = it
            }
        }

        if (syncFlushInterval != null) {
            viewModelScope.launch {
                while (true) {
                    delay(syncFlushInterval)
                    withIOContext { account.sendArticleStatus() }
                }
            }
        }

        // 0.5.37: the headlines keep being translated while the list is on screen. A pass used to
        // start only after a refresh, so a list whose pass stopped half-way (its own time, the
        // allowance, a failed wave) stayed half original until the next refresh. Here the cache is
        // asked whether the rows the list drew had a translation at all — the answer is already in
        // memory from drawing them — and a pass is asked for when some did not.
        viewModelScope.launch {
            translationTicks.collect {
                delay(TITLE_PASS_CHECK_DELAY_MILLIS)
                requestTitlePassIfRowsMissing()
            }
        }

        // P7: the pass writes down that the on-device model is missing; the owner sees it as a
        // snackbar instead of silence. The flag stays until a pass really translates again, so the
        // message is not swallowed while the list is not on screen.
        viewModelScope.launch {
            appPreferences.translationModelPending.changes().collect { pending ->
                if (pending) {
                    refreshSkipReason = RefreshSkipReason.ModelDownload
                }
            }
        }

        viewModelScope.launch {
            breakingNewsEnabled.collect { enabled ->
                if (enabled) {
                    refreshBreakingNews()
                }
            }
        }

        // 0.5.36: "refresh on open". Until this, a device that had refreshed once never refreshed
        // again on opening the app — only the planned refresh or a pull did. With the switch on, a
        // pass runs on open when nothing has been refreshed for REFRESH_ON_OPEN_INTERVAL_MILLIS, so
        // coming back to the list a minute later fetches nothing and the reader sees the list at once.
        val lastRefreshedAt = account.preferences.lastRefreshedAt.get()
        val refreshOnOpen = appPreferences.refreshOnOpen.get()
        val stale = System.currentTimeMillis() / 1000 - lastRefreshedAt > REFRESH_ON_OPEN_INTERVAL_MILLIS / 1000

        val skipInitialRefresh = lastRefreshedAt > 0 && !(refreshOnOpen && stale)

        if (skipInitialRefresh) {
            refreshInitialized = true
        } else {
            refreshAll()
        }
    }

    fun selectArticleFilter() {
        updateFilter(ArticleFilter.Articles(articleStatus = currentStatus))
    }

    fun selectToday() {
        updateFilter(ArticleFilter.Today(todayStatus = currentStatus))
    }

    fun selectStatus(status: ArticleStatus) {
        updateFilter(latestFilter.withStatus(status))
    }

    /** Opens the owner's reading list: the articles he saved for later, whatever their age. */
    fun selectReadLater() {
        if (_readLater.value) return

        _readLater.value = true

        resetScrollHighWaterMark()

        startListSession(latestFilter)
    }

    fun selectFeed(feedID: String, folderTitle: String? = null) {
        viewModelScope.launchIO {
            val feed = account.findFeed(feedID) ?: return@launchIO
            updateFilter(
                ArticleFilter.Feeds(
                    feedID = feed.id,
                    folderTitle = folderTitle,
                    feedStatus = currentStatus
                )
            )
        }
    }

    fun selectSavedSearch(savedSearchID: String) {
        viewModelScope.launchIO {
            val savedSearch = account.findSavedSearch(savedSearchID) ?: return@launchIO
            updateFilter(
                ArticleFilter.SavedSearches(savedSearch.id, savedSearchStatus = currentStatus)
            )
        }
    }

    fun selectFolder(title: String) {
        viewModelScope.launchIO {
            val folder = account.findFolder(title) ?: return@launchIO
            updateFilter(
                ArticleFilter.Folders(folderTitle = folder.title, folderStatus = currentStatus)
            )
        }
    }

    fun markAllRead(
        onArticlesCleared: () -> Unit = {},
        range: MarkRead = MarkRead.All,
        filter: ArticleFilter = latestFilter,
        query: String? = _searchQuery.value,
    ) {
        // The reading list shows articles of many channels, and its rows are the owner's own
        // marks: "mark all read" over the filter underneath it would clear a list he is not on.
        if (_readLater.value) return

        viewModelScope.launchIO {
            // 0.5.52 (D6): mark-all-read covers the articles the quota hides as well. With the
            // quota on, the list shows a channel's first N articles and the rest are invisible;
            // marking only what the list draws left hundreds of unread articles behind the
            // curtain, and "show hidden articles" brought them all back as unread.
            val articleIDs = account.unreadArticleIDs(
                filter = filter,
                range = range,
                sortOrder = sortOrder(filter),
                query = query,
                since = listSession.value.since,
                ignoreQuota = true,
            )

            if (account.markAllRead(articleIDs).isFailure) {
                withUIContext { application.toast(R.string.article_status_write_failed) }
                return@launchIO
            }

            launchIO {
                notificationHelper.dismissNotifications(articleIDs)
            }

            if (range != MarkRead.All) {
                return@launchIO
            }

            if (afterReadAll.value == AfterReadAllBehavior.OPEN_DRAWER) {
                onArticlesCleared()
            } else if (afterReadAll.value == AfterReadAllBehavior.OPEN_NEXT_FEED) {
                openNextFeedOnAllRead(onArticlesCleared)
            }
        }
    }

    val canSaveArticleExternally = account.canSaveArticleExternally.stateIn(viewModelScope)

    fun saveArticleExternallyAsync(articleID: String, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launchIO {
            val result = account.saveArticleExternally(articleID)
            withUIContext { onComplete(result) }
        }
    }

    fun deletePage(articleID: String) {
        viewModelScope.launchIO {
            account.deletePage(articleID)
        }
    }

    fun saveForLater(url: String, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launchIO {
            val result = account.createPage(url)
            withUIContext { onComplete(result) }
        }
    }

    fun removeFeed(
        feedID: String,
        completion: (result: Result<Unit>) -> Unit,
    ) {
        viewModelScope.launchIO {
            account.removeFeed(feedID = feedID).fold(
                onSuccess = {
                    resetToDefaultFilter()
                    completion(Result.success(Unit))
                },
                onFailure = {
                    completion(Result.failure(it))
                }
            )
        }
    }

    fun removeFolder(
        folderTitle: String,
        completion: (result: Result<Unit>) -> Unit
    ) {
        viewModelScope.launchIO {
            account.removeFolder(folderTitle).fold(
                onSuccess = {
                    resetToDefaultFilter()
                    completion(Result.success(Unit))
                },
                onFailure = {
                    completion(Result.failure(it))
                }
            )
        }
    }

    val pinnedFolderTitles: StateFlow<List<String>> =
        appPreferences.pinnedFolderTitles.changes()
            .map { raw ->
                runCatching { Json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = runCatching {
                    Json.decodeFromString<List<String>>(appPreferences.pinnedFolderTitles.get())
                }.getOrDefault(emptyList())
            )

    fun pinFolder(folderTitle: String) {
        val raw = appPreferences.pinnedFolderTitles.get()
        val current = runCatching { Json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        if (current.size >= PINNED_LIMIT || folderTitle in current) {
            return
        }
        val updated = current + folderTitle
        appPreferences.pinnedFolderTitles.set(Json.encodeToString(updated))
    }

    fun unpinFolder(folderTitle: String) {
        val raw = appPreferences.pinnedFolderTitles.get()
        val current = runCatching { Json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        val updated = current - folderTitle
        appPreferences.pinnedFolderTitles.set(Json.encodeToString(updated))
    }

    /**
     * One refresh, handed back to the caller as it ends: [Result.success] when the account took it,
     * [Result.failure] when the network or the account refused it. A refresh the settings skipped
     * (mobile data only) is not a failure — the skip has a message of its own.
     */
    private suspend fun refreshFilter(
        filter: ArticleFilter,
        onProgress: () -> Unit = {},
    ): Result<Unit> {
        if (appPreferences.refreshOnWiFiOnly.get() && !application.isOnWifi()) {
            CapyLog.info("refresh_skipped_mobile", mapOf("type" to "foreground"))
            refreshSkipReason = RefreshSkipReason.Mobile
            return Result.success(Unit)
        }

        val result = account.refresh(filter, onProgress = onProgress)

        result.onFailure { throwable ->
            if (throwable is UnauthorizedError && _showUnauthorizedMessage == UnauthorizedMessageState.HIDE) {
                _showUnauthorizedMessage = UnauthorizedMessageState.SHOW
            }
        }

        // Same warm-up as the background refresh: the entries on screen keep their pictures
        // already loaded. Fire-and-forget, so the pull-to-refresh gesture stays as quick.
        thumbnailPrefetch.prefetchAsync()

        // P7: the button and the pull gesture land here, so this is where the pass over the
        // headlines starts. The rule is the same one the planned refresh asks, and a pass that
        // waits for the model says so on screen instead of staying silent.
        if (titleQueue?.afterRefresh() == TitlePassOutcome.WAITING_MODEL) {
            refreshSkipReason = RefreshSkipReason.ModelDownload
        }

        // A pull-to-refresh is a refresh, so the translation pass that follows one in the
        // background follows this one too. The pass re-checks the mode, the engine and the key,
        // so a queued run that no longer applies does nothing.
        enqueueBackgroundTranslation()

        viewModelScope.launchIO {
            WidgetUpdater.update(context)
        }

        return result
    }

    private fun enqueueBackgroundTranslation() {
        if (!appPreferences.translationAutoPass) return
        if (articleEngineOption == TranslationEngineOption.MANUAL) return

        BackgroundTranslationWorker.enqueue(application)
    }

    /**
     * The only door into a refresh: the sidebar's refresh button ([refreshAll]) and the
     * pull-to-refresh gesture both come here. A tap or a pull while a refresh is already running
     * starts nothing — no second job, no second flag, no duplicate work.
     *
     * P9: the outcome goes back through [onComplete], so a caller can tell a finished refresh from
     * a failed one instead of reading it off the flag.
     */
    fun refresh(
        filter: ArticleFilter,
        onComplete: (Result<Unit>) -> Unit = {},
    ) {
        if (!_isRefreshing.compareAndSet(expect = false, update = true)) {
            // 0.5.50: a tap while a pass is running is no longer swallowed in silence. The button
            // already spins (`isRefreshing`), and the message says why nothing new started.
            CapyLog.debug("refresh_skip", mapOf("reason" to "already_running"))
            refreshSkipReason = RefreshSkipReason.AlreadyRunning
            return
        }

        // 0.5.50: nothing to fetch. A pass that ended less than a minute ago is still "just now" —
        // a second tap (or a pull straight after the pass) says so instead of starting the whole
        // 56-channel pass again and making the reader wait for the same articles twice.
        val lastRefreshedAt = account.preferences.lastRefreshedAt.get()

        if (isRefreshFresh(lastRefreshedAtSeconds = lastRefreshedAt, nowMillis = System.currentTimeMillis())) {
            _isRefreshing.value = false
            CapyLog.debug(
                "refresh_skip",
                mapOf(
                    "reason" to "fresh",
                    "age_ms" to (System.currentTimeMillis() - lastRefreshedAt * 1000L),
                )
            )
            refreshSkipReason = RefreshSkipReason.AlreadyFresh
            onComplete(Result.success(Unit))
            return
        }

        updateArticlesSince()

        refreshJob = viewModelScope.launch(ioDispatcher) {
            try {
                val result = refreshFilter(filter, onProgress = ::onRefreshProgress)
                updateArticlesSince()
                resetScrollHighWaterMark()
                onComplete(result)
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    /**
     * 0.5.50: the list re-reads itself while the pass is still running, so the articles of the
     * channels that have answered are on screen before the last channel does. The delegate decides
     * how often (one call per 1.5 s at most, see `RefreshProgressThrottle`).
     *
     * The scroll is left alone: the list is only re-read while the reader is at the top and not
     * moving it. Scrolled down, the issue is a different one after the re-read — the rows under the
     * reader would change — so the re-read waits for the end of the pass (which already does it),
     * and the position the reader is looking at stays exactly where it is.
     */
    private fun onRefreshProgress() {
        if (listScrollInProgress || listScrollIndex > 0) {
            CapyLog.debug(
                "refresh_progress_deferred",
                mapOf("index" to listScrollIndex, "scrolling" to listScrollInProgress)
            )
            return
        }

        CapyLog.debug("refresh_progress", mapOf("index" to listScrollIndex))

        updateArticlesSince()
    }

    /** The list reports its scroll position here; see [onRefreshProgress]. */
    fun onListScroll(index: Int, scrolling: Boolean) {
        listScrollIndex = index
        listScrollInProgress = scrolling
    }

    fun refreshAll(onComplete: (Result<Unit>) -> Unit = {}) {
        refresh(ArticleFilter.default()) { result ->
            refreshInitialized = true
            onComplete(result)
        }
    }



    /** The same rule as the reader's: an engine picked and "never" not picked. */
    private fun translationEnabled(): Boolean =
        appPreferences.translationTrigger.get() != TranslationTrigger.NEVER &&
            feedEngineOption != TranslationEngineOption.MANUAL

    /**
     * P1: the feed engine — the headlines and the excerpts the list shows. The build's own default
     * (the on-device engine when it is bound here) wins while nothing has been picked, so an
     * untouched setting never looks like "no engine at all".
     */
    private val feedEngineOption: TranslationEngineOption
        get() = translationEngines?.selectedOption(appPreferences.storedFeedEngine)
            ?: appPreferences.feedEngine.get()

    /** P1: the article engine, for the background pass that translates whole articles. */
    private val articleEngineOption: TranslationEngineOption
        get() = translationEngines?.selectedOption(appPreferences.storedArticleEngine)
            ?: appPreferences.articleEngine.get()

    /** The explicit code the owner picked, or an empty string while nothing is picked. */
    private fun translationTargetLanguage(): String = appPreferences.translationTargetLanguage.get()

    fun refreshBreakingNews() {
        if (!appPreferences.breakingNewsEnabled.get()) {
            return
        }
        viewModelScope.launch { breakingNews.refreshIfStale() }
    }

    fun hideBreakingNews() {
        _breakingNewsHidden.value = true
    }

    fun updateScrollHighWaterMark(index: Int) {
        if (index > _scrollHighWaterMark) {
            CapyLog.debug(
                "scroll_high_water_mark:update",
                mapOf("previous" to _scrollHighWaterMark, "new" to index)
            )
            _scrollHighWaterMark = index
        }
    }

    fun clampScrollHighWaterMark(itemCount: Int) {
        val lastIndex = itemCount - 1

        if (_scrollHighWaterMark <= lastIndex) {
            return
        }

        CapyLog.debug(
            "scroll_high_water_mark:clamp",
            mapOf("previous" to _scrollHighWaterMark, "new" to lastIndex)
        )

        _scrollHighWaterMark = lastIndex
    }

    fun resetScrollHighWaterMark() {
        CapyLog.debug(
            "scroll_high_water_mark:reset",
            mapOf("previous" to _scrollHighWaterMark)
        )
        _scrollHighWaterMark = -1
        clearHeldArticles()
    }

    /**
     * The list starts over — another feed, another filter, a pull-to-refresh — so the rows held in
     * the open list go with it.
     */
    private fun clearHeldArticles() {
        if (_heldArticles.value.isEmpty()) {
            return
        }

        CapyLog.debug(
            "mark_read_on_scroll:held:clear",
            mapOf("held" to _heldArticles.value.size)
        )

        _heldArticles.value = emptyList()
    }

    fun markReadOnScroll(articleID: String) {
        if (_isRefreshing.value) {
            CapyLog.debug("mark_read_on_scroll:skip", mapOf("reason" to "refresh_running"))
            return
        }

        val range = MarkRead.After(articleID)

        CapyLog.debug(
            "mark_read_on_scroll",
            mapOf(
                "articleID" to articleID,
                "range" to range.toString(),
                "sortOrder" to sortOrder(latestFilter).toString(),
                "highWaterMark" to _scrollHighWaterMark,
            )
        )

        viewModelScope.launchIO {
            // 0.5.52 (D6): the same rule as mark-all-read — the quota is a view, not a read mark.
            // Scrolling to the bottom of a quota'd channel marks the hidden ones too, otherwise
            // they come back unread the moment the quota is lifted.
            val articleIDs = account.unreadArticleIDs(
                filter = latestFilter,
                range = range,
                sortOrder = sortOrder(latestFilter),
                query = _searchQuery.value,
                since = listSession.value.since,
                ignoreQuota = true,
            )

            CapyLog.debug(
                "mark_read_on_scroll:marking",
                mapOf("count" to articleIDs.size)
            )

            // The rows are held BEFORE the status write: the write invalidates the list query and
            // the pager reloads the page on its own dispatcher, so a hold placed after the write
            // (0.5.34) was read too late — `HeldArticlesPagingSource` merged the page against the
            // previous `_heldArticles`, the marked rows were not in the page and the list lost
            // them under the reader's finger (`itemCount` 10 → 7, 16 → 9).
            val writeResult = holdThenMarkRead(
                articleIDs = articleIDs,
                hold = ::holdMarkedRead,
                restore = ::restoreHeldArticles,
                markRead = { ids -> account.markAllRead(ids) },
            )

            if (writeResult.isFailure) {
                withUIContext { application.toast(R.string.article_status_write_failed) }
                return@launchIO
            }

            launchIO {
                notificationHelper.dismissNotifications(articleIDs)
            }
        }
    }

    /**
     * Keeps the rows this scroll marked read in the open list: the article as it is drawn now —
     * read, so the list dims it — in the list's own order. Capped, so a long scroll does not hold
     * the whole archive in memory.
     *
     * Runs before the status write and returns the held rows as they were before it, so a failed
     * write can put them back ([restoreHeldArticles]).
     */
    private suspend fun holdMarkedRead(articleIDs: List<String>): List<Article> {
        val previous = _heldArticles.value

        if (articleIDs.isEmpty() || latestFilter.status != UNREAD) {
            return previous
        }

        val articles = articleIDs.mapNotNull { articleID ->
            account.findArticle(articleID)?.copy(read = true)
        }

        if (articles.isEmpty()) {
            return previous
        }

        val held = (previous + articles)
            .distinctBy { it.id }
            .takeLast(MAX_HELD_ARTICLES)

        _heldArticles.value = held

        CapyLog.debug(
            "mark_read_on_scroll:held",
            mapOf(
                "added" to articles.size,
                "held" to held.size,
            )
        )

        return previous
    }

    /**
     * Puts the held rows back when the status write failed: the state before the write, plus
     * whatever another scroll held while this one was writing.
     */
    private fun restoreHeldArticles(previous: List<Article>) {
        val current = _heldArticles.value
        val previousIDs = previous.mapTo(HashSet(previous.size)) { it.id }
        val restored = (previous + current.filter { it.id !in previousIDs })
            .takeLast(MAX_HELD_ARTICLES)

        if (restored == current) {
            return
        }

        _heldArticles.value = restored

        CapyLog.debug(
            "mark_read_on_scroll:held:restore",
            mapOf(
                "held" to restored.size,
            )
        )
    }

    fun dismissUnauthorizedMessage() {
        _showUnauthorizedMessage = UnauthorizedMessageState.LATER
    }

    fun startSearch() {
        _searchState.value = SearchState.ACTIVE
    }

    fun clearSearch() {
        _searchQuery.value = ""
        _searchState.value = SearchState.INACTIVE
        _searchScope.value = SearchScope.SUBSCRIPTIONS
        externalSearch.clear()
    }

    fun updateSearch(query: String) {
        _searchQuery.value = query

        if (_searchScope.value == SearchScope.EXTERNAL) {
            externalSearch.submit(query)
        }
    }

    fun setSearchScope(scope: SearchScope) {
        _searchScope.value = scope

        if (scope == SearchScope.EXTERNAL) {
            externalSearch.submit(_searchQuery.value)
        }
    }

    /** Asks for the publishers behind the headlines on the web tab, then ranks them. */
    fun findChannels() {
        val headlines = (externalSearch.results.value as? ExternalSearchResults.Loaded)
            ?.headlines
            .orEmpty()

        channelFinder?.find(query = _searchQuery.value, headlines = headlines)
    }

    fun addSuggestedChannel(feedURL: String) {
        viewModelScope.launch(ioDispatcher) {
            account.addFeed(url = feedURL)
        }
    }

    fun retryExternalSearch() {
        externalSearch.submit(_searchQuery.value)
    }

    fun setSearchAllFeeds(allFeeds: Boolean) {
        _searchAllFeeds.value = allFeeds
    }

    val isSearchingSubscriptions: Boolean
        get() = _searchScope.value == SearchScope.SUBSCRIPTIONS

    /** Saved queries are a local-account feature: a sync account's rows come from the server. */
    val canDeleteSavedSearches: Boolean
        get() = account.source == Source.LOCAL

    /**
     * M6: a local saved query — the search text itself is stored in `saved_searches.query_text`, so
     * the entry becomes a live feed over the subscriptions and needs no migration.
     */
    fun saveSearch(name: String) = viewModelScope.launchIO {
        if (account.source != Source.LOCAL) {
            withUIContext { application.toast(R.string.search_save_failed) }
            return@launchIO
        }

        val query = _searchQuery.value.trim()
        val title = name.trim().ifEmpty { query }

        account.createLocalSavedSearch(name = title, query = query).fold(
            onSuccess = {
                withUIContext {
                    application.toast(R.string.search_saved)
                }
            },
            onFailure = {
                withUIContext {
                    application.toast(R.string.search_save_failed)
                }
            }
        )
    }

    fun deleteSavedSearch(savedSearchID: String) = viewModelScope.launchIO {
        account.deleteLocalSavedSearch(savedSearchID)
    }

    fun addStarAsync(articleID: String) {
        addStar(articleID)
    }

    fun removeStarAsync(articleID: String) = viewModelScope.launchIO {
        removeStar(articleID)
    }

    fun markReadAsync(articleID: String) = viewModelScope.launchIO {
        markRead(articleID)
    }

    fun markUnreadAsync(articleID: String) = viewModelScope.launchIO {
        markUnread(articleID)
    }

    fun requestNextFeed() {
        _sidebarItem.value?.next?.let(::selectSidebarItem)
    }

    private fun selectSidebarItem(item: SidebarItem) {
        val filter = item.toFilter(currentStatus)
        updateFilter(filter)
    }

    private fun addStar(articleID: String) {
        viewModelScope.launchIO {
            if (account.addStar(articleID).isFailure) withUIContext { application.toast(R.string.article_status_write_failed) }
        }
    }

    private suspend fun removeStar(articleID: String) {
        if (account.removeStar(articleID).isFailure) withUIContext { application.toast(R.string.article_status_write_failed) }
    }

    private suspend fun markRead(articleID: String) {
        if (account.markRead(articleID).isSuccess) notificationHelper.dismissNotifications(listOf(articleID))
        else withUIContext { application.toast(R.string.article_status_write_failed) }
    }

    private suspend fun markUnread(articleID: String) {
        if (account.markUnread(articleID).isFailure) withUIContext { application.toast(R.string.article_status_write_failed) }
    }

    private fun resetToDefaultFilter() {
        updateFilter(ArticleFilter.default())
    }

    private fun updateFilter(filter: ArticleFilter) {
        applyFilter(filter)

        appPreferences.filter.set(filter)
    }

    private fun applyFilter(filter: ArticleFilter) {
        _filter.value = filter

        _readLater.value = false

        resetScrollHighWaterMark()

        startListSession(filter)
    }

    private fun updateArticlesSince() {
        startListSession(latestFilter)
    }

    private fun startListSession(filter: ArticleFilter) {
        val session = ListSession(filter = filter, since = OffsetDateTime.now().plusSeconds(1))
        _quotaBypass.value = false
        listSession.value = session
        // Share the list's session cutoff so the reader's neighbor pinning matches the list exactly.
        articleCutoff.set(session.since)
    }

    private fun copyFolderCounts(
        folder: Folder,
        counts: Map<String, Long>,
        filter: ArticleFilter
    ): Folder {
        val folderFeeds = folder.feeds.map { copyFeedCounts(it, counts) }

        return folder.copy(
            feeds = folderFeeds.withPositiveCount(filter.status).toMutableList(),
            count = folderFeeds.sumOf { it.count }
        )
    }

    private fun copyFeedCounts(feed: Feed, counts: Map<String, Long>): Feed {
        return feed.copy(count = counts.getOrDefault(feed.id, 0))
    }

    private fun copySavedSearchCounts(
        savedSearch: SavedSearch,
        counts: Map<String, Long>
    ): SavedSearch {
        return savedSearch.copy(count = counts.getOrDefault(savedSearch.id, 0))
    }

    private suspend fun openNextFeedOnAllRead(
        onArticlesCleared: () -> Unit,
    ) {
        val current = _sidebarItem.value
        val next = sidebar.first()

        val nextItem = current?.let { stale ->
            val matched = next.find { it.isSelected(stale.toFilter(latestFilter.status)) }
            matched?.next ?: findFreshItem(stale, next, latestFilter.status)
        }

        if (nextItem != null) {
            selectSidebarItem(nextItem)
        } else {
            if (latestFilter.status == UNREAD) {
                selectArticleFilter()
            }
            onArticlesCleared()
        }
    }

    fun expandFolder(folderName: String, expanded: Boolean) {
        viewModelScope.launchIO {
            account.expandFolder(folderName, expanded = expanded)
        }
    }

    fun updateOpenInBrowser(feedID: String, enabled: Boolean) {
        viewModelScope.launchIO {
            account.updateOpenInBrowser(feedID, enabled = enabled)
            WidgetUpdater.update(context = application.applicationContext)
        }
    }

    fun toggleFeedUnreadBadge(feedID: String, enabled: Boolean) {
        viewModelScope.launchIO {
            account.toggleFeedUnreadBadge(feedID, enabled)
        }
    }

    fun toggleSavedSearchUnreadBadge(id: String, enabled: Boolean) {
        viewModelScope.launchIO {
            account.toggleSavedSearchUnreadBadge(id, enabled)
        }
    }

    fun reloadFavicon(feedID: String) {
        viewModelScope.launchIO {
            account.reloadFavicon(feedID)
        }
    }

    private val latestFilter: ArticleFilter get() = filter.value
    private val currentStatus: ArticleStatus
        get() = latestFilter.status

    private val context: Context
        get() = application.applicationContext

    val source = account.source

    fun getArticleLabels(articleID: String?): Flow<List<String>> {
        articleID ?: return emptyFlow()

        return account.getArticleSavedSearches(articleID)
    }

    fun addLabelAsync(articleID: String, savedSearchID: String) {
        viewModelScope.launchIO {
            account.addSavedSearch(articleID, savedSearchID)
        }
    }

    fun removeLabelAsync(articleID: String, savedSearchID: String) {
        viewModelScope.launchIO {
            account.removeSavedSearch(articleID, savedSearchID)
        }
    }

    suspend fun createLabel(articleID: String, name: String): Result<String> {
        return account.createSavedSearch(name).fold(
            onSuccess = { labelID ->
                account.addSavedSearch(articleID, labelID).fold(
                    onSuccess = { Result.success(labelID) },
                    onFailure = { Result.failure(it) }
                )
            },
            onFailure = { Result.failure(it) }
        )
    }

    enum class UnauthorizedMessageState {
        HIDE,
        SHOW,
        LATER,
    }

    companion object {
        val SYNC_FLUSH_INTERVAL = 2.minutes

        /** The window a batch of stored translations waits out before the list re-reads its lines. */
        const val TRANSLATION_DEBOUNCE_MS = 250L

        /** The very first tick is not held back: an empty window would delay the first page. */
        const val FIRST_TRANSLATION_TICK_MS = 0L

        /**
         * 0.5.37: how long the list waits after the cache moved (or after it opened) before it asks
         * whether a pass over the headlines is needed — the rows have to be read against the cache
         * first, and that happens as they are drawn.
         */
        const val TITLE_PASS_CHECK_DELAY_MILLIS = 1_500L

        /** The least time between two such asks: a pass already queued is not queued again. */
        const val TITLE_PASS_REQUEST_INTERVAL_MILLIS = 20_000L
    }
}

fun Context.showFullContentErrorToast(throwable: Throwable) {
    val message = when (throwable) {
        is ArticleContent.MissingBodyError -> R.string.full_content_error_missing_response
        else -> R.string.full_content_error_generic
    }

    toast(message)
}

fun countableStatus(filter: ArticleFilter): ArticleStatus {
    return when (filter.status) {
        ArticleStatus.STARRED -> ArticleStatus.STARRED
        else -> UNREAD
    }
}

/** Reactive inputs that, when any changes, rebuild an article [PagingData] flow. */
private data class ArticlePagerKey(
    val filter: ArticleFilter,
    val query: String?,
    val since: OffsetDateTime,
    val sort: SortOrder,
    val quotaBypass: Boolean,
    val readLater: Boolean = false,
)

/**
 * One snapshot of the numbers the sidebar draws: articles per feed, per saved search, and the
 * headline total for the current status.
 */
data class ArticleCounts(
    val feeds: Map<String, Long> = emptyMap(),
    val savedSearches: Map<String, Long> = emptyMap(),
    val total: Long = 0,
)

/** What the quota footer under the list shows: [shown] out of [total] articles. */
data class ArticleQuotaSummary(
    val shown: Long,
    val total: Long,
    val bypass: Boolean,
)

class ArticleListPage(
    val filter: ArticleFilter,
    val sortOrder: SortOrder,
    val since: OffsetDateTime,
    val articles: Flow<PagingData<ArticleItem>>,
)

private data class ListSession(
    val filter: ArticleFilter,
    val since: OffsetDateTime,
)

/** How many rows a single scroll may hold in the open list. */
internal const val MAX_HELD_ARTICLES = 200

/**
 * P14fix2: which lists look through the whole history rather than the issue of the last refresh.
 *
 * A search is not the list — it looks through everything, as it always did. «Отмеченные» is the
 * owner's own set of deliberate marks, so it looks through everything as well: a starred article
 * stays visible there after it has been read and has left the list for the archive. The archive
 * itself is not filtered by the star (P14: the archive has one order, by publication date).
 */
internal fun showsWholeHistory(query: String?, status: ArticleStatus): Boolean =
    !query.isNullOrBlank() || status == ArticleStatus.STARRED

/**
 * 0.5.36: how long "refresh on open" waits before it fetches again — fifteen minutes, the shortest
 * interval a planned refresh already has. Opening the list, reading an article and coming back is
 * not an excuse for a second refresh.
 */
private const val REFRESH_ON_OPEN_INTERVAL_MILLIS = 15 * 60 * 1000L

/**
 * 0.5.50: how young a pass has to be for a manual refresh to be answered with "already fresh"
 * instead of a second pass over every channel. One minute: long enough to swallow the double tap
 * and the pull that follows the pass, short enough that a reader who wants fresh news waits for a
 * minute at most.
 */
internal const val FRESH_REFRESH_INTERVAL_MILLIS = 60 * 1000L

/**
 * 0.5.50: the rule behind "everything is fresh" — a pass that ended less than a minute ago (and
 * did end at all: 0 means never refreshed) leaves nothing to fetch. A stamp in the future (a clock
 * that went back) is treated as fresh rather than as a reason to run a pass.
 */
internal fun isRefreshFresh(lastRefreshedAtSeconds: Long, nowMillis: Long): Boolean {
    if (lastRefreshedAtSeconds <= 0L) return false

    val ageMillis = nowMillis - lastRefreshedAtSeconds * 1000L

    return ageMillis < FRESH_REFRESH_INTERVAL_MILLIS
}
