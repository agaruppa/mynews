package com.capyreader.app.ui.articles.feeds

import android.app.Application
import com.capyreader.app.ai.AiKeyStore
import com.capyreader.app.notifications.NotificationHelper
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.refresher.BreakingNewsRefresher
import com.capyreader.app.refresher.RefreshInterval
import com.capyreader.app.ui.articles.ArticleScreenViewModel
import com.capyreader.app.ui.articles.ArticleSessionCutoff
import com.jocmp.capy.Account
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.news.BreakingNews
import com.jocmp.capy.news.HeadlineTranslator
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.TranslationBudget
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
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

/**
 * P9: the pull on the list of feeds in the sidebar is a refresh of the feeds, and a refused one is
 * over instead of hanging.
 *
 * [FeedList] hands its `PullToRefreshBox` the `onRefresh` the drawer gives it, and the drawer's
 * `onRefresh` is `refreshAll { … }` ([com.capyreader.app.ui.articles.ArticleScreen]). These tests
 * drive that same entry point against the real view model, so what is asserted is the effect of a
 * pull — the call the account receives, the indicator's state, the outcome the drawer turns into a
 * message at the bottom — not the shape of the source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FeedsPullRefreshTest {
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
            coEvery { refresh(any(), any()) } returns Result.success(Unit)
            every { preferences } returns mockk(relaxed = true) {
                every { lastRefreshedAt } returns mockk(relaxed = true) {
                    // Already synced, so opening the screen does not refresh by itself: the only
                    // refresh in these tests is the one the pull starts.
                    every { get() } returns
                        ZonedDateTime.parse("2023-11-14T22:13:20Z").toEpochSecond()
                }
            }
        }

        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
            it.refreshInterval.set(RefreshInterval.EVERY_TWO_HOURS)
            it.breakingNewsEnabled.set(false)
        }

        notificationHelper = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        stopKoin()
    }

    @Test
    fun `a pull refreshes every feed, not only the one on the screen`() = runTest {
        // The sidebar is showing a single feed while the owner pulls the list.
        val singleFeed = ArticleFilter.Feeds(
            feedID = "1",
            folderTitle = null,
            feedStatus = ArticleStatus.UNREAD,
        )
        appPreferences.filter.set(singleFeed)

        val viewModel = buildViewModel()
        advanceUntilIdle()

        var outcome: Result<Unit>? = null
        viewModel.refreshAll { outcome = it }
        advanceUntilIdle()

        // The same call the refresh button makes: the feeds, not the narrow filter of the pane.
        coVerify(exactly = 1) { account.refresh(ArticleFilter.default(), any()) }
        assertTrue("a finished pull reports success", outcome?.isSuccess == true)
        assertFalse("the indicator is down once the pull is over", viewModel.isRefreshing.value)
    }

    @Test
    fun `a refused pull drops the indicator, reports the failure, and the next pull runs again`() =
        runTest {
            coEvery { account.refresh(any(), any()) } returns Result.failure(IOException("offline"))

            val viewModel = buildViewModel()
            advanceUntilIdle()

            var failures = 0
            viewModel.refreshAll { if (it.isFailure) failures++ }
            advanceUntilIdle()

            // Offline: the indicator comes down instead of spinning forever, and the failure is
            // handed back — that is what the drawer shows at the bottom of the pane.
            assertFalse("the indicator does not hang on a failure", viewModel.isRefreshing.value)
            assertEquals("the failure reaches the caller that shows the message", 1, failures)

            // The network comes back; the pull is not disabled by the earlier failure.
            coEvery { account.refresh(any(), any()) } returns Result.success(Unit)
            var secondOutcome: Result<Unit>? = null
            viewModel.refreshAll { secondOutcome = it }
            advanceUntilIdle()

            assertFalse(viewModel.isRefreshing.value)
            assertTrue(secondOutcome?.isSuccess == true)
            assertEquals("a good pull is not reported as a failure", 1, failures)
            coVerify(exactly = 2) { account.refresh(any(), any()) }
        }

    private fun buildViewModel(): ArticleScreenViewModel {
        val application = RuntimeEnvironment.getApplication() as Application

        return ArticleScreenViewModel(
            account = account,
            appPreferences = appPreferences,
            application = application,
            notificationHelper = notificationHelper,
            ioDispatcher = testDispatcher,
            syncFlushInterval = null,
            articleCutoff = ArticleSessionCutoff(),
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
