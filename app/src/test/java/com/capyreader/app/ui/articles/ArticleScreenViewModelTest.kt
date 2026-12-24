package com.capyreader.app.ui.articles

import android.app.Application
import app.cash.turbine.test
import com.capyreader.app.notifications.NotificationHelper
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.ai.AiKeyStore
import com.capyreader.app.preferences.ArticleListVerticalSwipe
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.refresher.BreakingNewsRefresher
import com.capyreader.app.refresher.TitleTranslationQueue
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import com.capyreader.app.refresher.RefreshInterval
import com.jocmp.capy.Account
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.MarkRead
import com.jocmp.capy.Feed
import com.jocmp.capy.Folder
import com.jocmp.capy.SavedSearch
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.news.BreakingNews
import com.jocmp.capy.news.HeadlineTranslator
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.TranslationBudget
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import okhttp3.OkHttpClient
import java.io.IOException
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ArticleScreenViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var account: Account
    private lateinit var appPreferences: AppPreferences
    private lateinit var notificationHelper: NotificationHelper

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        account = mockk(relaxed = true) {
            every { folders } returns flowOf(emptyList())
            every { feeds } returns flowOf(emptyList())
            every { taggedFeeds } returns flowOf(emptyList())
            every { savedSearches } returns flowOf(emptyList())
            every { canSaveArticleExternally } returns mockk(relaxed = true) {
                every { get() } returns false
                every { stateIn(any()) } returns MutableStateFlow(false)
                every { changes() } returns flowOf(false)
            }
            every { countAll(any()) } returns flowOf(emptyMap())
            every { countAllBySavedSearch(any()) } returns flowOf(emptyMap())
            every { countAllByStatus(any()) } returns flowOf(0L)
            every { source } returns Source.LOCAL
            coEvery { refresh(any()) } returns Result.success(Unit)
            every { preferences } returns mockk(relaxed = true) {
                every { lastRefreshedAt } returns mockk(relaxed = true) {
                    every { get() } returns 0L
                }
            }
        }

        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
            it.refreshInterval.set(RefreshInterval.EVERY_TWO_HOURS)
            // The list view model refreshes the pinned block on open; these tests are about the list.
            it.breakingNewsEnabled.set(false)
            // A pass needs a picked target language: an empty setting no longer means "the
            // system's", so the refresh tests name one.
            it.translationTargetLanguage.set("ru")
        }

        notificationHelper = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        stopKoin()
    }

    @Test
    fun `refreshAll triggers initial refresh`() = runTest {
        val viewModel = buildViewModel()

        assertFalse(viewModel.refreshInitialized)

        advanceUntilIdle()

        assertTrue(viewModel.refreshInitialized)
    }

    @Test
    fun `skips initial refresh when account has already synced before`() = runTest {
        every { account.preferences.lastRefreshedAt.get() } returns
            ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()

        val viewModel = buildViewModel()

        assertTrue(viewModel.refreshInitialized)
        assertFalse(viewModel.isRefreshing.value)
    }

    @Test
    fun `shows onboarding for a local account without feeds`() = runTest {
        val viewModel = buildViewModel()

        viewModel.showOnboarding.test {
            assertTrue(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `skips onboarding for a hosted account without feeds`() = runTest {
        every { account.source } returns Source.FEEDBIN

        val viewModel = buildViewModel()

        viewModel.showOnboarding.test {
            assertFalse(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a refresh less than a minute after the last pass says everything is fresh`() = runTest {
        // 0.5.50: a pass that just ended leaves nothing to fetch; the tap says so instead of
        // starting the whole pass over again.
        every { account.preferences.lastRefreshedAt.get() } returns
            (System.currentTimeMillis() / 1000)

        val viewModel = buildViewModel()

        advanceUntilIdle()

        viewModel.refreshAll()

        advanceUntilIdle()

        assertEquals(RefreshSkipReason.AlreadyFresh, viewModel.refreshSkipReason)
        assertFalse(viewModel.isRefreshing.value)
        coVerify(exactly = 0) { account.refresh(any(), any()) }
    }

    @Test
    fun `a tap while a refresh is running says so instead of staying silent`() = runTest {
        every { account.preferences.lastRefreshedAt.get() } returns
            ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()

        val viewModel = buildViewModel()

        viewModel.isRefreshing.test {
            assertFalse(awaitItem())

            viewModel.refreshAll()
            assertTrue(awaitItem())

            viewModel.refresh(ArticleFilter.default())

            assertEquals(RefreshSkipReason.AlreadyRunning, viewModel.refreshSkipReason)

            advanceUntilIdle()

            assertFalse(awaitItem())
        }
    }

    @Test
    fun `refreshAll raises the one refresh flag until the refresh finishes`() = runTest {
        every { account.preferences.lastRefreshedAt.get() } returns
            ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()

        val viewModel = buildViewModel()

        viewModel.isRefreshing.test {
            assertFalse(awaitItem())

            viewModel.refreshAll()
            assertTrue(awaitItem())

            advanceUntilIdle()

            assertFalse(awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun `a second refresh while one is running starts nothing`() = runTest {
        every { account.preferences.lastRefreshedAt.get() } returns
            ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()

        val viewModel = buildViewModel()

        viewModel.isRefreshing.test {
            assertFalse(awaitItem())

            viewModel.refreshAll()
            assertTrue(awaitItem())

            // The button tapped again and a pull during the same refresh: neither starts a job
            // and neither disturbs the flag the spinner is driven by.
            viewModel.refreshAll()
            viewModel.refresh(ArticleFilter.default())

            advanceUntilIdle()

            assertFalse(awaitItem())
            expectNoEvents()
        }

        coVerify(exactly = 1) { account.refresh(any(), any()) }
    }

    @Test
    fun `the refresh flag drops when the refresh fails`() = runTest {
        every { account.preferences.lastRefreshedAt.get() } returns
            ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()
        coEvery { account.refresh(any(), any()) } returns Result.failure(IOException("offline"))

        val viewModel = buildViewModel()

        viewModel.isRefreshing.test {
            assertFalse(awaitItem())

            viewModel.refreshAll()
            assertTrue(awaitItem())

            advanceUntilIdle()

            assertFalse(awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun `a pull that refreshes drops the indicator and hands back success`() = runTest {
        every { account.preferences.lastRefreshedAt.get() } returns
            ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()

        val viewModel = buildViewModel()
        var outcome: Result<Unit>? = null

        viewModel.isRefreshing.test {
            assertFalse(awaitItem())

            viewModel.refreshAll { outcome = it }
            assertTrue(awaitItem())

            advanceUntilIdle()

            assertFalse(awaitItem())
            expectNoEvents()
        }

        assertTrue(outcome?.isSuccess == true)
    }

    @Test
    fun `a pull that fails drops the indicator and hands back the failure to say out loud`() = runTest {
        every { account.preferences.lastRefreshedAt.get() } returns
            ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()
        coEvery { account.refresh(any(), any()) } returns Result.failure(IOException("offline"))

        val viewModel = buildViewModel()
        var outcome: Result<Unit>? = null

        viewModel.isRefreshing.test {
            assertFalse(awaitItem())

            viewModel.refreshAll { outcome = it }
            assertTrue(awaitItem())

            advanceUntilIdle()

            assertFalse(awaitItem())
            expectNoEvents()
        }

        // The drawer's message is the failure this pull handed back.
        assertTrue(outcome?.isFailure == true)
        assertEquals("offline", (outcome?.exceptionOrNull() as? IOException)?.message)
    }

    @Test
    fun `a second pull during a refresh starts nothing and is not reported`() = runTest {
        every { account.preferences.lastRefreshedAt.get() } returns
            ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()

        val viewModel = buildViewModel()
        var reported = 0

        viewModel.isRefreshing.test {
            assertFalse(awaitItem())

            viewModel.refreshAll { reported++ }
            assertTrue(awaitItem())

            // The owner pulls again while the first refresh is still running.
            viewModel.refreshAll { reported++ }

            advanceUntilIdle()

            assertFalse(awaitItem())
            expectNoEvents()
        }

        assertEquals(1, reported)
        coVerify(exactly = 1) { account.refresh(any(), any()) }
    }

    @Test
    fun `requestNextFeed opens next feed after current feed's unread count drops to zero`() = runTest {
        val initialFilter = ArticleFilter.Feeds(
            feedID = "1",
            folderTitle = null,
            feedStatus = ArticleStatus.UNREAD
        )
        appPreferences.filter.set(initialFilter)
        appPreferences.articleListOptions.swipeBottom.set(ArticleListVerticalSwipe.NEXT_FEED)

        val feedA = Feed(id = "1", subscriptionID = "1", title = "A", feedURL = "a", count = 3)
        val feedB = Feed(id = "2", subscriptionID = "2", title = "B", feedURL = "b", count = 3)

        val feeds = MutableStateFlow(listOf(feedA, feedB))
        val counts = MutableStateFlow<Map<String, Long>>(mapOf("1" to 3, "2" to 3))

        every { account.feeds } returns feeds
        every { account.countAll(any()) } returns counts

        val viewModel = buildViewModel()
        advanceUntilIdle()

        counts.value = mapOf("1" to 0, "2" to 3)
        advanceUntilIdle()

        viewModel.requestNextFeed()
        advanceUntilIdle()

        val expectedNext = ArticleFilter.Feeds(
            feedID = "2",
            folderTitle = null,
            feedStatus = ArticleStatus.UNREAD
        )
        assertEquals(expectedNext, appPreferences.filter.get())
    }

    @Test
    fun `requestNextFeed skips empty children when current folder is marked read`() = runTest {
        val initialFilter = ArticleFilter.Folders(
            folderTitle = "X",
            folderStatus = ArticleStatus.UNREAD,
        )
        appPreferences.filter.set(initialFilter)
        appPreferences.articleListOptions.swipeBottom.set(ArticleListVerticalSwipe.NEXT_FEED)

        val x1 = Feed(id = "x1", subscriptionID = "x1", title = "X1", feedURL = "x1", folderName = "X")
        val x2 = Feed(id = "x2", subscriptionID = "x2", title = "X2", feedURL = "x2", folderName = "X")
        val y1 = Feed(id = "y1", subscriptionID = "y1", title = "Y1", feedURL = "y1", folderName = "Y")

        val folderX = Folder(title = "X", feeds = listOf(x1, x2), expanded = true)
        val folderY = Folder(title = "Y", feeds = listOf(y1), expanded = true)

        val folders = MutableStateFlow(listOf(folderX, folderY))
        val counts = MutableStateFlow<Map<String, Long>>(
            mapOf("x1" to 2L, "x2" to 2L, "y1" to 3L)
        )

        every { account.folders } returns folders
        every { account.feeds } returns flowOf(emptyList())
        every { account.countAll(any()) } returns counts

        val viewModel = buildViewModel()
        advanceUntilIdle()

        counts.value = mapOf("x1" to 0L, "x2" to 0L, "y1" to 3L)
        advanceUntilIdle()

        viewModel.requestNextFeed()
        advanceUntilIdle()

        assertEquals(
            ArticleFilter.Folders(folderTitle = "Y", folderStatus = ArticleStatus.UNREAD),
            appPreferences.filter.get()
        )
    }

    @Test
    fun `selectStatus updates the filter without waiting on preferences`() = runTest {
        appPreferences.filter.set(ArticleFilter.Articles(articleStatus = ArticleStatus.STARRED))

        val viewModel = buildViewModel()
        advanceUntilIdle()

        val starredList = viewModel.articleList.value

        viewModel.selectStatus(ArticleStatus.UNREAD)

        val expected = ArticleFilter.Articles(articleStatus = ArticleStatus.UNREAD)
        assertEquals(expected, viewModel.filter.value)
        assertEquals(expected, appPreferences.filter.get())

        advanceUntilIdle()

        assertEquals(expected, viewModel.articleList.value.filter)
        assertTrue(starredList !== viewModel.articleList.value)
    }

    @Test
    fun `applies filters persisted outside the view model`() = runTest {
        val viewModel = buildViewModel()
        advanceUntilIdle()

        val deepLinked = ArticleFilter.Feeds(
            feedID = "1",
            folderTitle = null,
            feedStatus = ArticleStatus.UNREAD
        )
        appPreferences.filter.set(deepLinked)
        advanceUntilIdle()

        assertEquals(deepLinked, viewModel.filter.value)
    }

    @Test
    fun `markAllRead uses the sort order for the filter status`() = runTest {
        appPreferences.articleListOptions.getSortOrder(ArticleStatus.UNREAD).set(SortOrder.OLDEST_FIRST)
        val unread = ArticleFilter.Articles(articleStatus = ArticleStatus.UNREAD)
        val starred = ArticleFilter.Articles(articleStatus = ArticleStatus.STARRED)
        appPreferences.filter.set(unread)

        val viewModel = buildViewModel()

        viewModel.markAllRead(filter = unread)
        viewModel.markAllRead(filter = starred)
        advanceUntilIdle()

        verify {
            account.unreadArticleIDs(
                filter = unread,
                range = any(),
                sortOrder = SortOrder.OLDEST_FIRST,
                query = any(),
                since = any(),
                ignoreQuota = true,
                priority = any(),
            )
        }
        verify {
            account.unreadArticleIDs(
                filter = starred,
                range = any(),
                sortOrder = SortOrder.NEWEST_FIRST,
                query = any(),
                since = any(),
                ignoreQuota = true,
                priority = any(),
            )
        }
    }


    @Test
    fun `markAllRead covers the articles the quota hides`() = runTest {
        // 0.5.52 (D6): the quota is a view, not a read mark. Mark-all-read takes the ids without
        // the quota filter, otherwise the hidden ones stay unread and come back the moment the
        // quota is lifted or "show hidden articles" is switched on.
        val unread = ArticleFilter.Articles(articleStatus = ArticleStatus.UNREAD)
        appPreferences.filter.set(unread)

        val viewModel = buildViewModel()
        viewModel.markAllRead(filter = unread)
        advanceUntilIdle()

        verify {
            account.unreadArticleIDs(
                filter = unread,
                range = any(),
                sortOrder = any(),
                query = any(),
                since = any(),
                ignoreQuota = true,
                wholeHistory = any(),
                priority = any(),
            )
        }
    }

    @Test
    fun `marking an article read moves the feed, its folder and the unread count together`() = runTest {
        appPreferences.filter.set(ArticleFilter.Articles(articleStatus = ArticleStatus.ALL))

        // What the account answers per status: ALL counts every stored article, UNREAD only the
        // unread ones. The sidebar has to follow the unread tally everywhere, the same one the
        // "Unread" row counts, so a read article is one number off in every row.
        val unreadByFeed = MutableStateFlow(mapOf("1" to 3L, "x1" to 3L))
        val allByFeed = MutableStateFlow(mapOf("1" to 5L, "x1" to 5L))
        every { account.countAll(ArticleStatus.UNREAD) } returns unreadByFeed
        every { account.countAll(ArticleStatus.ALL) } returns allByFeed
        every { account.countAll(ArticleStatus.STARRED) } returns MutableStateFlow(emptyMap())

        val unreadSearches = MutableStateFlow(mapOf("s1" to 3L))
        every { account.countAllBySavedSearch(ArticleStatus.UNREAD) } returns unreadSearches
        every { account.countAllBySavedSearch(ArticleStatus.ALL) } returns MutableStateFlow(mapOf("s1" to 5L))
        every { account.countAllBySavedSearch(ArticleStatus.STARRED) } returns MutableStateFlow(emptyMap())

        val unreadTotal = MutableStateFlow(6L)
        every { account.countAllByStatus(ArticleStatus.UNREAD) } returns unreadTotal
        every { account.countAllByStatus(ArticleStatus.ALL) } returns MutableStateFlow(10L)
        every { account.countAllByStatus(ArticleStatus.STARRED) } returns MutableStateFlow(0L)

        val feed = Feed(id = "1", subscriptionID = "1", title = "A", feedURL = "a")
        val folderFeed = Feed(
            id = "x1",
            subscriptionID = "x1",
            title = "X1",
            feedURL = "x1",
            folderName = "X",
        )
        every { account.feeds } returns flowOf(listOf(feed))
        every { account.folders } returns flowOf(
            listOf(Folder(title = "X", feeds = listOf(folderFeed), expanded = true))
        )
        every { account.savedSearches } returns flowOf(
            listOf(SavedSearch(id = "s1", name = "S", query = null))
        )

        val viewModel = buildViewModel()

        var feeds: List<Feed> = emptyList()
        var folders: List<Folder> = emptyList()
        var searches: List<SavedSearch> = emptyList()
        var statusCount = 0L

        backgroundScope.launch { viewModel.topLevelFeeds.collect { feeds = it } }
        backgroundScope.launch { viewModel.folders.collect { folders = it } }
        backgroundScope.launch { viewModel.savedSearches.collect { searches = it } }
        backgroundScope.launch { viewModel.statusCount.collect { statusCount = it } }

        advanceUntilIdle()

        assertEquals(3L, feeds.first().count)
        assertEquals(3L, folders.first().count)
        assertEquals(3L, searches.first().count)
        assertEquals(6L, statusCount)

        viewModel.markReadAsync("1")
        advanceUntilIdle()

        // The read lands in the database: one article leaves the unread tally, the stored tally
        // does not move.
        unreadByFeed.value = mapOf("1" to 2L, "x1" to 2L)
        unreadSearches.value = mapOf("s1" to 2L)
        unreadTotal.value = 5L
        advanceUntilIdle()

        assertEquals(2L, feeds.first().count)
        assertEquals(2L, folders.first().count)
        assertEquals(2L, searches.first().count)
        assertEquals(5L, statusCount)
    }

    @Test
    fun `a manual refresh queues the pass over the headlines`() = runTest {
        appPreferences.translationTrigger.set(TranslationTrigger.BACKGROUND)
        appPreferences.feedEngine.set(TranslationEngineOption.MLKIT)
        // The body engine stays manual, so this test is about the headlines and nothing else.
        appPreferences.articleEngine.set(TranslationEngineOption.MANUAL)

        var queued = 0
        val viewModel = buildViewModel(titleQueue = titleQueue { queued++ })

        viewModel.refresh(ArticleFilter.default())
        advanceUntilIdle()

        assertEquals(1, queued)
    }

    @Test
    fun `a manual refresh without the model and without wifi says the model has to be downloaded`() = runTest {
        appPreferences.translationTrigger.set(TranslationTrigger.BACKGROUND)
        appPreferences.feedEngine.set(TranslationEngineOption.MLKIT)
        appPreferences.articleEngine.set(TranslationEngineOption.MANUAL)
        appPreferences.translationModelPending.set(true)

        var queued = 0
        val viewModel = buildViewModel(
            titleQueue = titleQueue(onWifi = false) { queued++ },
        )

        viewModel.refresh(ArticleFilter.default())
        advanceUntilIdle()

        assertEquals(0, queued)
        assertEquals(RefreshSkipReason.ModelDownload, viewModel.refreshSkipReason)
    }

    // P16: manual order of the sidebar. The panel is drawn from `topLevelFeeds` and `folders`,
    // which follow `Account.feeds` / `Account.folders` — the order `sidebar_order` stores. The store
    // below stands in for the account: the positions map and the move semantics are the ones
    // `SidebarOrderRecords.move` writes (its own SQL is covered by `SidebarOrderRecordsTest`).

    @Test
    fun `a feed moved up and down is saved and drawn in the new order`() = runTest {
        val order = SidebarOrderStore(feedIDs = listOf("a", "b", "c"))

        every { account.feeds } returns order.feedsFlow
        every { account.taggedFeeds } returns order.feedsFlow
        coEvery { account.moveSidebarFeed(any(), any()) } answers {
            order.moveFeed(feedID = firstArg(), delta = secondArg())
        }

        val viewModel = buildViewModel()

        viewModel.topLevelFeeds.test {
            assertEquals(listOf("a", "b", "c"), awaitItem().map { it.id })

            viewModel.moveFeedUp("c")

            // Written by the arrow and drawn in that order: c traded places with b, the rest
            // stayed put.
            assertEquals(listOf("a", "c", "b"), awaitItem().map { it.id })
            assertEquals(listOf("feed:a", "feed:c", "feed:b"), order.savedFeedOrder())

            viewModel.moveFeedDown("a")

            assertEquals(listOf("c", "a", "b"), awaitItem().map { it.id })
            assertEquals(listOf("feed:c", "feed:a", "feed:b"), order.savedFeedOrder())

            cancelAndIgnoreRemainingEvents()
        }

        coVerify(exactly = 1) { account.moveSidebarFeed("c", -1) }
        coVerify(exactly = 1) { account.moveSidebarFeed("a", 1) }
    }

    @Test
    fun `a folder moved up and down is saved and drawn in the new order`() = runTest {
        val order = SidebarOrderStore(
            feedIDs = emptyList(),
            folderTitles = listOf("News", "Work", "Fun"),
        )

        every { account.feeds } returns order.feedsFlow
        every { account.taggedFeeds } returns order.feedsFlow
        every { account.folders } returns order.foldersFlow
        coEvery { account.moveSidebarFolder(any(), any()) } answers {
            order.moveFolder(title = firstArg(), delta = secondArg())
        }

        val viewModel = buildViewModel()

        viewModel.folders.test {
            assertEquals(listOf("News", "Work", "Fun"), awaitItem().map { it.title })

            viewModel.moveFolderDown("News")

            assertEquals(listOf("Work", "News", "Fun"), awaitItem().map { it.title })
            assertEquals(listOf("folder:Work", "folder:News", "folder:Fun"), order.savedFolderOrder())

            viewModel.moveFolderUp("Fun")

            assertEquals(listOf("Work", "Fun", "News"), awaitItem().map { it.title })
            assertEquals(listOf("folder:Work", "folder:Fun", "folder:News"), order.savedFolderOrder())

            cancelAndIgnoreRemainingEvents()
        }

        coVerify(exactly = 1) { account.moveSidebarFolder("News", 1) }
        coVerify(exactly = 1) { account.moveSidebarFolder("Fun", -1) }
    }

    @Test
    fun `the archive is not a row of the list, takes no arrows and stays last`() = runTest {
        val order = SidebarOrderStore(
            feedIDs = listOf("a", "b"),
            folderTitles = listOf("News"),
            feedsInFolders = mapOf("News" to listOf("n1")),
        )

        every { account.feeds } returns order.feedsFlow
        every { account.taggedFeeds } returns order.taggedFeedsFlow
        every { account.folders } returns order.foldersFlow
        coEvery { account.moveSidebarFeed(any(), any()) } answers {
            order.moveFeed(feedID = firstArg(), delta = secondArg())
        }
        coEvery { account.moveSidebarFolder(any(), any()) } answers {
            order.moveFolder(title = firstArg(), delta = secondArg())
        }

        val viewModel = buildViewModel()

        var drawnFeeds: List<Feed> = emptyList()
        var drawnFolders: List<Folder> = emptyList()
        backgroundScope.launch { viewModel.topLevelFeeds.collect { drawnFeeds = it } }
        backgroundScope.launch { viewModel.folders.collect { drawnFolders = it } }
        advanceUntilIdle()

        assertEquals(
            listOf("folder:News", "feed:n1", "feed:a", "feed:b", "archive"),
            panelRows(drawnFolders, drawnFeeds),
        )
        // The archive is not one of the rows the arrows address: no key of its own, no counter.
        assertFalse(reorderKeys(drawnFolders, drawnFeeds).contains("archive"))

        viewModel.toggleSidebarReordering()
        assertTrue(viewModel.isReorderingSidebar)

        viewModel.moveFeedDown("b")
        viewModel.moveFolderDown("News")
        advanceUntilIdle()

        // Moving the last row down is refused, the folder takes its new place, and the archive is
        // exactly where it was: after the list, behind its divider.
        assertEquals(listOf("feed:n1", "feed:a", "feed:b"), order.savedFeedOrder())
        assertEquals(
            listOf("folder:News", "feed:n1", "feed:a", "feed:b"),
            reorderKeys(drawnFolders, drawnFeeds),
        )
        assertEquals(
            listOf("folder:News", "feed:n1", "feed:a", "feed:b", "archive"),
            panelRows(drawnFolders, drawnFeeds),
        )
        coVerify(exactly = 0) { account.moveSidebarFeed("archive", any()) }
        coVerify(exactly = 0) { account.moveSidebarFolder("archive", any()) }

        viewModel.stopSidebarReordering()
        assertFalse(viewModel.isReorderingSidebar)
        assertEquals(
            listOf("folder:News", "feed:n1", "feed:a", "feed:b", "archive"),
            panelRows(drawnFolders, drawnFeeds),
        )
    }

    @Test
    fun `a subscription added to a folder joins that folder and leaves the archive last`() = runTest {
        val order = SidebarOrderStore(
            feedIDs = listOf("a"),
            folderTitles = listOf("News"),
            feedsInFolders = mapOf("News" to listOf("n1")),
        )

        every { account.feeds } returns order.feedsFlow
        every { account.taggedFeeds } returns order.taggedFeedsFlow
        every { account.folders } returns order.foldersFlow

        val viewModel = buildViewModel()

        var drawnFeeds: List<Feed> = emptyList()
        var drawnFolders: List<Folder> = emptyList()
        backgroundScope.launch { viewModel.folders.collect { drawnFolders = it } }
        backgroundScope.launch { viewModel.topLevelFeeds.collect { drawnFeeds = it } }
        advanceUntilIdle()

        assertEquals(
            listOf("folder:News", "feed:n1", "feed:a", "archive"),
            panelRows(drawnFolders, drawnFeeds),
        )

        // A new subscription lands in the folder the owner picked and in no other row.
        order.addFeedToFolder(feedID = "n2", folderTitle = "News")
        advanceUntilIdle()

        assertEquals(listOf("n1", "n2"), drawnFolders.first { it.title == "News" }.feeds.map { it.id })
        assertEquals(listOf("a"), drawnFeeds.map { it.id })
        assertEquals(
            listOf("folder:News", "feed:n1", "feed:n2", "feed:a", "archive"),
            panelRows(drawnFolders, drawnFeeds),
        )
    }

    /**
     * P16: the order the panel draws — the folders with their feeds, the top-level feeds, and the
     * archive after them, behind its divider (`FeedList.kt:367-380`). The archive has no arrows and
     * no counter: it is a way out of the list, not a row of it.
     */
    private fun panelRows(folders: List<Folder>, feeds: List<Feed>): List<String> {
        return reorderKeys(folders, feeds) + "archive"
    }

    /** The rows the arrows can address, in the order they are drawn. */
    private fun reorderKeys(folders: List<Folder>, feeds: List<Feed>): List<String> = buildList {
        folders.forEach { folder ->
            add("folder:${folder.title}")
            folder.feeds.forEach { add("feed:${it.id}") }
        }
        feeds.forEach { add("feed:${it.id}") }
    }

    /**
     * The owner's sidebar order as `sidebar_order` keeps it: `feed:<id>` / `folder:<title>` to a
     * position, grouped the way `Account` groups it, published on the two flows the panel reads.
     */
    private class SidebarOrderStore(
        private val feedIDs: List<String> = emptyList(),
        private val folderTitles: List<String> = emptyList(),
        private val feedsInFolders: Map<String, List<String>> = emptyMap(),
    ) {
        private val positions = mutableMapOf<String, Long>()
        private val topLevelIDs = feedIDs.toMutableList()
        private val folderFeedIDs = folderTitles.associateWith {
            feedsInFolders[it].orEmpty().toMutableList()
        }.toMutableMap()

        val feedsFlow = MutableStateFlow<List<Feed>>(emptyList())
        val taggedFeedsFlow = MutableStateFlow<List<Feed>>(emptyList())
        val foldersFlow = MutableStateFlow<List<Folder>>(emptyList())

        init {
            var next = 0L
            folderTitles.forEach { positions["folder:$it"] = next++ }
            folderFeedIDs.values.flatten().forEach { positions["feed:$it"] = next++ }
            feedIDs.forEach { positions["feed:$it"] = next++ }
            publish()
        }

        fun savedFeedOrder(): List<String> = positions.keys
            .filter { it.startsWith("feed:") }
            .sortedBy { positions.getValue(it) }

        fun savedFolderOrder(): List<String> = positions.keys
            .filter { it.startsWith("folder:") }
            .sortedBy { positions.getValue(it) }

        fun moveFeed(feedID: String, delta: Int): Boolean {
            val folder = folderFeedIDs.entries.firstOrNull { it.value.contains(feedID) }?.key
            val siblings = if (folder == null) {
                topLevelIDs.sortedBy { positions["feed:$it"] ?: Long.MAX_VALUE }.toMutableList()
            } else {
                folderFeedIDs.getValue(folder).sortedBy { positions["feed:$it"] ?: Long.MAX_VALUE }
                    .toMutableList()
            }

            val moved = move(siblings = siblings, itemKey = feedID, delta = delta)

            if (moved && folder == null) {
                topLevelIDs.clear()
                topLevelIDs.addAll(siblings)
            }

            return moved
        }

        fun moveFolder(title: String, delta: Int): Boolean = move(
            siblings = folderFeedIDs.keys.sortedBy { positions["folder:$it"] ?: Long.MAX_VALUE }
                .toMutableList(),
            itemKey = title,
            delta = delta,
        )

        fun addFeedToFolder(feedID: String, folderTitle: String) {
            folderFeedIDs.getOrPut(folderTitle) { mutableListOf() }.add(feedID)
            positions["feed:$feedID"] = (positions.values.maxOrNull() ?: -1L) + 1
            publish()
        }

        private fun move(siblings: MutableList<String>, itemKey: String, delta: Int): Boolean {
            val index = siblings.indexOf(itemKey)
            val target = index + delta

            if (index < 0 || target !in siblings.indices) return false

            siblings.add(target, siblings.removeAt(index))
            val prefix = if (folderFeedIDs.keys.contains(itemKey)) "folder:" else "feed:"
            siblings.forEachIndexed { position, id -> positions["$prefix$id"] = position.toLong() }

            publish()

            return true
        }

        private fun publish() {
            feedsFlow.value = topLevelFeeds()
            taggedFeedsFlow.value = topLevelFeeds() + allFolderFeeds()
            foldersFlow.value = orderedFolders()
        }

        private fun orderedFolders(): List<Folder> = folderFeedIDs.keys
            .sortedBy { positions["folder:$it"] ?: Long.MAX_VALUE }
            .map { title ->
                Folder(
                    title = title,
                    feeds = folderFeedIDs.getValue(title)
                        .sortedBy { positions["feed:$it"] ?: Long.MAX_VALUE }
                        .map { feed(it, folderName = title) },
                    expanded = true,
                )
            }

        private fun topLevelFeeds(): List<Feed> = topLevelIDs
            .sortedBy { positions["feed:$it"] ?: Long.MAX_VALUE }
            .map { feed(it) }

        private fun allFolderFeeds(): List<Feed> = folderFeedIDs.flatMap { (title, ids) ->
            ids.map { feed(it, folderName = title) }
        }

        private fun feed(id: String, folderName: String = "") = Feed(
            id = id,
            subscriptionID = id,
            title = id,
            feedURL = id,
            folderName = folderName,
            count = 1L,
        )
    }

    private fun titleQueue(
        onWifi: Boolean = true,
        enqueue: () -> Unit,
    ): TitleTranslationQueue = TitleTranslationQueue(
        appPreferences = appPreferences,
        engines = TranslationEngines(listOf(OnDeviceEngine())),
        aiKeyStore = mockk<AiKeyStorage> { every { hasKey } returns false },
        isOnWifi = { onWifi },
        enqueue = enqueue,
    )

    private class OnDeviceEngine : TranslationEngine {
        override val engineTag: String = TranslationEngineOption.MLKIT.id

        override suspend fun translate(request: TranslationRequest): TranslationResult = TranslationResult(
            html = request.html,
            title = request.title,
            translated = 0,
            total = 0,
        )
    }

    private fun buildViewModel(
        syncFlushInterval: kotlin.time.Duration? = null,
        titleQueue: TitleTranslationQueue? = null,
    ): ArticleScreenViewModel {
        val application = RuntimeEnvironment.getApplication() as Application

        return ArticleScreenViewModel(
            account = account,
            appPreferences = appPreferences,
            application = application,
            notificationHelper = notificationHelper,
            ioDispatcher = testDispatcher,
            syncFlushInterval = syncFlushInterval,
            articleCutoff = ArticleSessionCutoff(),
            titleQueue = titleQueue,
            breakingNews = BreakingNewsRefresher(
                appPreferences = appPreferences,
                breakingNews = BreakingNews(client = OkHttpClient()),
                translator = HeadlineTranslator(
                    client = LlmClient(OkHttpClient()) { null },
                    budget = object : TranslationBudget {
                        override fun limit(): Int = 0

                        override fun consumed(): Int = 0

                        override fun tryConsume(chars: Int): Boolean = false
                    },
                ),
                aiKeyStore = AiKeyStore(application),
            ),
        )
    }
}
