package com.capyreader.app.ui.settings.panels

import android.app.Application
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.refresher.RefreshInterval
import com.jocmp.capy.Account
import com.jocmp.capy.AccountManager
import com.jocmp.capy.accounts.Source
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 0.5.58: "Delete all subscriptions" is not "Delete Account". The feeds go, the account and every
 * app setting stay where they were — the model key of the chat and the refresh interval included.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AccountSettingsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var application: Application
    private lateinit var appPreferences: AppPreferences
    private lateinit var accountManager: AccountManager
    private lateinit var account: Account

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        application = RuntimeEnvironment.getApplication()
        appPreferences = AppPreferences(application).also {
            it.clearAll()
            it.refreshInterval.set(RefreshInterval.EVERY_DAY)
            it.aiModel.set("test-model")
        }

        accountManager = mockk(relaxed = true)

        account = mockk(relaxed = true) {
            every { id } returns "account-id"
            every { source } returns Source.LOCAL
            every { preferences } returns mockk(relaxed = true) {
                every { url } returns mockk(relaxed = true) { every { get() } returns "" }
                every { username } returns mockk(relaxed = true) { every { get() } returns "reader" }
                every { lastRefreshedAt } returns mockk(relaxed = true) {
                    every { get() } returns 0L
                    every { changes() } returns flowOf(0L)
                }
            }
            coEvery { removeAllFeeds() } returns Result.success(Unit)
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        stopKoin()
    }

    @Test
    fun `delete all subscriptions keeps the account and the settings`() = runTest {
        val viewModel = buildViewModel()

        viewModel.removeAllFeeds()
        advanceUntilIdle()

        coVerify(exactly = 1) { account.removeAllFeeds() }
        verify(exactly = 0) { accountManager.removeAccount(any()) }
        assertEquals(RefreshInterval.EVERY_DAY, appPreferences.refreshInterval.get())
        assertEquals("test-model", appPreferences.aiModel.get())
    }

    @Test
    fun `delete account still wipes the settings`() = runTest {
        val viewModel = buildViewModel()

        viewModel.removeAccount()

        verify(exactly = 1) { accountManager.removeAccount(accountID = "account-id") }
        assertEquals(RefreshInterval.default, appPreferences.refreshInterval.get())
        assertEquals("", appPreferences.aiModel.get())
    }

    private fun buildViewModel() = AccountSettingsViewModel(
        accountManager = accountManager,
        account = account,
        appPreferences = appPreferences,
        application = application,
    )
}
