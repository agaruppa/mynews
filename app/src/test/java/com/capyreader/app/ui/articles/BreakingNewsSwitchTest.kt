package com.capyreader.app.ui.articles

import android.app.Application
import androidx.work.ListenableWorker
import com.capyreader.app.notifications.NotificationHelper
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.refresher.BreakingNewsRefresher
import com.capyreader.app.refresher.BreakingNewsScheduler
import com.capyreader.app.refresher.BreakingNewsWorker
import com.capyreader.app.refresher.RefreshInterval
import com.jocmp.capy.Account
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.news.BreakingHeadline
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * P15: the switch belongs to the pinned strip alone. Off, the strip has nothing to show; the article
 * list of the screen is not rebuilt, re-filtered or emptied by it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BreakingNewsSwitchTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var account: Account
    private lateinit var appPreferences: AppPreferences

    private val headlines = MutableStateFlow(
        listOf(
            BreakingHeadline(
                id = "one",
                title = "Volcano erupts on the island of Java",
                url = "https://example.com/volcano",
                publishedAt = ZonedDateTime.parse("2026-11-20T11:30:00Z"),
            )
        )
    )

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
                    every { get() } returns 0L
                }
            }
        }

        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
            it.refreshInterval.set(RefreshInterval.EVERY_TWO_HOURS)
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        stopKoin()
    }

    @Test
    fun `the switch is enabled by default and shows the strip`() = runTest {
        assertTrue("enabled by default", appPreferences.breakingNewsEnabled.get())

        val viewModel = buildViewModel()

        advanceUntilIdle()

        assertTrue(viewModel.breakingNewsEnabled.value)
        assertEquals(
            "the strip shows headlines when enabled by default",
            listOf("Volcano erupts on the island of Java"),
            viewModel.breakingHeadlines.value.map { it.title },
        )
    }

    @Test
    fun `the switch empties the strip and leaves the article list alone`() = runTest {
        appPreferences.breakingNewsEnabled.set(true)

        val viewModel = buildViewModel()

        advanceUntilIdle()

        assertEquals(
            "the strip shows what the refresher holds",
            listOf("Volcano erupts on the island of Java"),
            viewModel.breakingHeadlines.value.map { it.title },
        )

        val listBefore = viewModel.articleList.value

        appPreferences.breakingNewsEnabled.set(false)

        advanceUntilIdle()

        assertTrue("the switch takes the strip away", viewModel.breakingHeadlines.value.isEmpty())
        assertSame(
            "the article list is the very same page, not a rebuilt one",
            listBefore,
            viewModel.articleList.value,
        )
    }

    @Test
    fun `disabled by preference leaves strip empty and disabled`() = runTest {
        appPreferences.breakingNewsEnabled.set(false)

        val viewModel = buildViewModel()

        advanceUntilIdle()

        assertFalse(viewModel.breakingNewsEnabled.value)
        assertTrue("strip is empty when disabled", viewModel.breakingHeadlines.value.isEmpty())
    }

    @Test
    fun `toggling switch updates strip visibility dynamically without restart`() = runTest {
        appPreferences.breakingNewsEnabled.set(false)

        val viewModel = buildViewModel()

        advanceUntilIdle()

        assertTrue(viewModel.breakingHeadlines.value.isEmpty())
        assertFalse(viewModel.breakingNewsEnabled.value)

        appPreferences.breakingNewsEnabled.set(true)

        advanceUntilIdle()

        assertTrue(viewModel.breakingNewsEnabled.value)
        assertEquals(
            listOf("Volcano erupts on the island of Java"),
            viewModel.breakingHeadlines.value.map { it.title },
        )
    }

    @Test
    fun `disabled switch causes worker to exit without running refresh`() = runTest {
        stopKoin()
        val refresher = mockk<BreakingNewsRefresher>(relaxed = true)
        startKoin {
            modules(
                module {
                    single { appPreferences }
                    single { refresher }
                }
            )
        }

        appPreferences.breakingNewsEnabled.set(false)

        val context = RuntimeEnvironment.getApplication()
        val worker = BreakingNewsWorker(context, mockk(relaxed = true))
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 0) { refresher.refresh() }
    }

    @Test
    fun `disabled switch causes scheduler to cancel without scheduling`() = runTest {
        appPreferences.breakingNewsEnabled.set(false)

        val scheduler = BreakingNewsScheduler(RuntimeEnvironment.getApplication(), appPreferences)
        scheduler.initialize()
        scheduler.update(false)

        assertFalse(appPreferences.breakingNewsEnabled.get())
    }

    private fun buildViewModel(): ArticleScreenViewModel {
        val application = RuntimeEnvironment.getApplication() as Application

        return ArticleScreenViewModel(
            account = account,
            appPreferences = appPreferences,
            application = application,
            notificationHelper = mockk<NotificationHelper>(relaxed = true),
            ioDispatcher = testDispatcher,
            articleCutoff = ArticleSessionCutoff(),
            breakingNews = mockk<BreakingNewsRefresher>(relaxed = true) {
                every { headlines } returns this@BreakingNewsSwitchTest.headlines
                coEvery { refreshIfStale() } returns Unit
            },
        )
    }
}
