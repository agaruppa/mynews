package com.capyreader.app.translation

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import com.capyreader.app.preferences.AppPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.koin.core.context.stopKoin
import org.robolectric.RuntimeEnvironment

/**
 * 3B: the daily limit is picked in characters of source text, from exactly seven rungs, and a number
 * stored off the ladder by an older build is read as the nearest higher rung — the settings screen
 * and the budget see the same limit.
 */
@RunWith(RobolectricTestRunner::class)
class TranslationDailyLimitTest {
    private lateinit var application: Application
    private lateinit var appPreferences: AppPreferences

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        appPreferences = AppPreferences(application).also { it.clearAll() }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `the ladder is exactly seven rungs and starts at no limit`() {
        assertEquals(7, TranslationDailyLimit.steps.size)
        assertEquals(
            listOf(0, 20_000, 50_000, 100_000, 250_000, 500_000, 1_000_000),
            TranslationDailyLimit.steps,
        )
    }

    @Test
    fun `a fresh install allows a hundred thousand characters a day`() {
        assertEquals(100_000, appPreferences.translationDailyLimit.get())
        assertEquals(100_000, PreferencesTranslationBudget(appPreferences).limit())
    }

    @Test
    fun `the counter of a fresh day starts at zero characters`() {
        assertEquals(0, PreferencesTranslationBudget(appPreferences).consumed())
    }

    @Test
    fun `an off-ladder number reads as the nearest higher rung`() {
        storeRaw(37)

        assertEquals(20_000, appPreferences.translationDailyLimit.get())
        assertEquals(20_000, PreferencesTranslationBudget(appPreferences).limit())
    }

    @Test
    fun `a stored zero stays zero`() {
        storeRaw(0)

        assertEquals(0, appPreferences.translationDailyLimit.get())
        assertEquals(0, PreferencesTranslationBudget(appPreferences).limit())
    }

    @Test
    fun `a number above the top rung reads as the top rung`() {
        storeRaw(99_000)

        assertEquals(100_000, appPreferences.translationDailyLimit.get())
    }

    @Test
    fun `a rung is read as itself`() {
        storeRaw(50_000)

        assertEquals(50_000, appPreferences.translationDailyLimit.get())
        assertEquals(50_000, PreferencesTranslationBudget(appPreferences).limit())
    }

    /** The store as an older build left it: the raw number, not through the preference property. */
    private fun storeRaw(value: Int) {
        PreferenceManager.getDefaultSharedPreferences(application as Context)
            .edit()
            .putInt("translation_daily_limit", value)
            .commit()
    }
}
