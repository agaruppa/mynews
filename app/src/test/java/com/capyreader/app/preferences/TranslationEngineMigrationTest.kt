package com.capyreader.app.preferences

import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * P1: 0.5.8 had one engine for everything, stored as `translation_engine`. P7, the owner's note of
 * 2026-11-22 (p. 179), does not carry that key over: its value is moved once into the two P1 keys —
 * the owner's pick is not lost — and the old key is deleted, so nothing reads it as a source again.
 */
@RunWith(RobolectricTestRunner::class)
class TranslationEngineMigrationTest {
    private lateinit var appPreferences: AppPreferences

    @Before
    fun setUp() {
        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
        }
    }

    @After
    fun tearDown() {
        // The Koin context is global: a class that leaves it started breaks every later test.
        stopKoin()
    }

    @Test
    fun `the one engine of 0-5-8 is moved into both engines and the old key is deleted`() {
        legacyPreferences().edit().putString("translation_engine", "mlkit").commit()

        assertEquals(TranslationEngineOption.MLKIT, appPreferences.feedEngine.get())
        assertEquals(TranslationEngineOption.MLKIT, appPreferences.articleEngine.get())
        assertEquals(TranslationEngineOption.MLKIT, appPreferences.storedFeedEngine)
        assertEquals(TranslationEngineOption.MLKIT, appPreferences.storedArticleEngine)
        assertEquals(TranslationEngineMode.MIXED, appPreferences.translationEngineMode.get())
        assertEquals("mlkit", legacyPreferences().getString("translation_feed_engine", null))
        assertEquals("mlkit", legacyPreferences().getString("translation_article_engine", null))
        assertNull("the moved key is deleted, not read again", legacyPreferences().getString("translation_engine", null))
    }

    @Test
    fun `the old engine key is not a source of the engine any more`() {
        appPreferences.feedEngine.set(TranslationEngineOption.MLKIT)
        appPreferences.articleEngine.set(TranslationEngineOption.MLKIT)
        legacyPreferences().edit().putString("translation_engine", "manual").commit()

        // The move is looked for once, at the first engine read of a start: a new instance is what
        // an app start looks like, and the value it finds must not win over the stored answers.
        val restarted = AppPreferences(RuntimeEnvironment.getApplication())

        assertEquals(TranslationEngineOption.MLKIT, restarted.feedEngine.get())
        assertEquals(TranslationEngineOption.MLKIT, restarted.articleEngine.get())
        assertEquals(TranslationEngineOption.MLKIT, restarted.storedFeedEngine)
        assertNull(legacyPreferences().getString("translation_engine", null))
    }

    @Test
    fun `a split install reads each engine from its own key`() {
        legacyPreferences().edit().putString("translation_engine", "mlkit").commit()
        appPreferences.articleEngine.set(TranslationEngineOption.LLM)

        assertEquals(TranslationEngineOption.MLKIT, appPreferences.feedEngine.get())
        assertEquals(TranslationEngineOption.LLM, appPreferences.articleEngine.get())
        assertEquals(TranslationEngineOption.MLKIT, appPreferences.storedFeedEngine)
        assertEquals(TranslationEngineOption.LLM, appPreferences.storedArticleEngine)
    }

    @Test
    fun `an install from 0-5-8 reads never out of the old off`() {
        appPreferences.translationWhen.set(TranslationWhen.OFF)

        assertEquals(TranslationTrigger.NEVER, appPreferences.translationTrigger.get())
        assertFalse(appPreferences.translationAutoPass)
    }

    @Test
    fun `an install from 0-5-8 reads on open out of the old on-open answer`() {
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        assertEquals(TranslationTrigger.ON_OPEN, appPreferences.translationTrigger.get())
        assertFalse(appPreferences.translationAutoPass)
    }

    @Test
    fun `an install from 0-5-8 reads the background pass out of the old background answer`() {
        appPreferences.translationWhen.set(TranslationWhen.BACKGROUND)

        assertEquals(TranslationTrigger.BACKGROUND, appPreferences.translationTrigger.get())
        assertTrue(appPreferences.translationAutoPass)
    }

    @Test
    fun `the old translate-on-load switch on reads as the background pass`() {
        legacyPreferences().edit().putBoolean("translation_on_load", true).commit()

        assertEquals(TranslationTrigger.BACKGROUND, appPreferences.translationTrigger.get())
        assertTrue(appPreferences.translationAutoPass)
    }

    @Test
    fun `the old translate-on-load switch off is not a background pass`() {
        legacyPreferences().edit().putBoolean("translation_on_load", false).commit()

        assertEquals(TranslationTrigger.NEVER, appPreferences.translationTrigger.get())
        assertFalse(appPreferences.translationAutoPass)
    }

    @Test
    fun `a stored answer wins over both old keys`() {
        legacyPreferences().edit().putBoolean("translation_on_load", true).commit()
        appPreferences.translationWhen.set(TranslationWhen.BACKGROUND)
        appPreferences.translationTrigger.set(TranslationTrigger.NEVER)

        assertEquals(TranslationTrigger.NEVER, appPreferences.translationTrigger.get())
        assertFalse(appPreferences.translationAutoPass)
    }

    @Test
    fun `a fresh install translates nothing until the owner asks`() {
        assertEquals(TranslationTrigger.NEVER, appPreferences.translationTrigger.get())
        assertEquals(TranslationTrigger.default, appPreferences.translationTrigger.get())
    }

    @Test
    fun `the picker offers exactly four answers in the order the screen shows them`() {
        assertEquals(
            listOf(
                TranslationTrigger.NEVER,
                TranslationTrigger.ON_OPEN,
                TranslationTrigger.ON_BUTTON,
                TranslationTrigger.BACKGROUND,
            ),
            TranslationTrigger.entries.toList()
        )
        assertEquals(
            listOf("never", "on_open", "on_button", "background"),
            TranslationTrigger.entries.map { it.id }
        )
        assertEquals(TranslationTrigger.NEVER, TranslationTrigger.default)
    }

    /** The raw shared preferences, so a test can look like an install made before P1. */
    private fun legacyPreferences() =
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
}
