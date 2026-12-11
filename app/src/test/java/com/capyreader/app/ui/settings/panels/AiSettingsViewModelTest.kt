package com.capyreader.app.ui.settings.panels

import android.app.Application
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineMode
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationLanguages
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.preferences.TranslationWhen
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmProvider
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.koin.core.context.stopKoin
import org.robolectric.RuntimeEnvironment

/**
 * M11: the key is visible as a mask with its last four characters, only "replace" edits it, a
 * failing save never crashes the screen, and the provider list fills the endpoint and the model.
 */
@RunWith(RobolectricTestRunner::class)
class AiSettingsViewModelTest {
    private lateinit var application: Application
    private lateinit var appPreferences: AppPreferences
    private lateinit var llmClient: LlmClient
    private lateinit var budget: TranslationBudget

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        appPreferences = AppPreferences(application).also { it.clearAll() }
        llmClient = mockk(relaxed = true)
        budget = mockk(relaxed = true) {
            every { limit() } returns 0
            every { consumed() } returns 0
        }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `saveKey keeps only the mask`() {
        val storage = FakeKeyStorage()
        val viewModel = buildViewModel(storage)

        viewModel.onKeyInputChange(KEY)
        viewModel.saveKey()

        assertTrue(viewModel.hasKey)
        assertEquals("", viewModel.keyInput)
        assertFalse(viewModel.maskedKey.orEmpty().isBlank())
        assertFalse(viewModel.maskedKey.orEmpty().contains(KEY))
        assertTrue(viewModel.maskedKey.orEmpty().endsWith("abcd"))
        assertEquals(AiKeyEvent.SAVED, viewModel.keyEvent)
        assertEquals(1, storage.saveCalls)
    }

    @Test
    fun `deleteKey removes the key`() {
        val storage = FakeKeyStorage().apply { save(KEY) }
        val viewModel = buildViewModel(storage)

        viewModel.deleteKey()

        assertFalse(storage.hasKey)
        assertFalse(viewModel.hasKey)
    }

    @Test
    fun `an empty input never reaches the storage`() {
        val storage = FakeKeyStorage().apply { save(KEY) }
        val saveCallsBefore = storage.saveCalls
        val viewModel = buildViewModel(storage)

        viewModel.onKeyInputChange("   ")
        viewModel.saveKey()

        assertEquals(saveCallsBefore, storage.saveCalls)
        assertTrue(storage.hasKey)
        assertTrue(viewModel.hasKey)
    }

    @Test
    fun `a failing save is reported and does not crash`() {
        val storage = FakeKeyStorage().apply { failNextSave = true }
        val viewModel = buildViewModel(storage)

        viewModel.onKeyInputChange(KEY)
        viewModel.saveKey()

        assertEquals(AiKeyEvent.SAVE_FAILED, viewModel.keyEvent)
        assertFalse(viewModel.hasKey)
    }

    @Test
    fun `replacing the key shows the input again`() {
        val storage = FakeKeyStorage().apply { save(KEY) }
        val viewModel = buildViewModel(storage)

        assertTrue(viewModel.hasKey)
        assertFalse(viewModel.isReplacingKey)

        viewModel.startReplaceKey()

        assertTrue(viewModel.isReplacingKey)

        viewModel.onKeyInputChange("sk-new-9876")
        viewModel.saveKey()

        assertFalse(viewModel.isReplacingKey)
        assertTrue(viewModel.maskedKey.orEmpty().endsWith("9876"))
    }

    @Test
    fun `picking deepseek fills the endpoint and the first model`() {
        val viewModel = buildViewModel(FakeKeyStorage())

        viewModel.onProviderChange(LlmProvider.DEEPSEEK)

        assertEquals("https://api.deepseek.com/v1", viewModel.endpoint)
        assertEquals("deepseek-chat", viewModel.model)
        assertEquals("https://api.deepseek.com/v1", appPreferences.aiEndpoint.get())
        assertEquals("deepseek-chat", appPreferences.aiModel.get())
        assertEquals("deepseek", appPreferences.aiProvider.get())
    }

    @Test
    fun `the picked provider survives a restart`() {
        buildViewModel(FakeKeyStorage()).onProviderChange(LlmProvider.GROQ)

        val restarted = buildViewModel(FakeKeyStorage())

        assertEquals(LlmProvider.GROQ, restarted.provider)
        assertEquals("https://api.groq.com/openai/v1", restarted.endpoint)
        assertTrue(restarted.modelOptions.contains("llama-3.3-70b-versatile"))
    }

    @Test
    fun `an endpoint saved before the picker exists still resolves a provider`() {
        appPreferences.aiEndpoint.set("https://api.mistral.ai/v1")

        val viewModel = buildViewModel(FakeKeyStorage())

        assertEquals(LlmProvider.MISTRAL, viewModel.provider)
    }

    @Test
    fun `an unknown endpoint is the custom provider`() {
        appPreferences.aiEndpoint.set("https://gateway.example.com/v2")

        val viewModel = buildViewModel(FakeKeyStorage())

        assertEquals(LlmProvider.CUSTOM, viewModel.provider)
    }

    @Test
    fun `the endpoint is saved normalized`() {
        val viewModel = buildViewModel(FakeKeyStorage())

        viewModel.onEndpointChange("DeepSeek.com")
        viewModel.onEndpointFocusLost()

        assertEquals("https://DeepSeek.com/v1", viewModel.endpoint)
        assertEquals("https://DeepSeek.com/v1", appPreferences.aiEndpoint.get())
    }

    @Test
    fun `server models are memory only`() {
        val viewModel = buildViewModel(FakeKeyStorage())

        viewModel.onProviderChange(LlmProvider.DEEPSEEK)

        assertNull(viewModel.serverModels)
        assertTrue(viewModel.modelOptions.contains("deepseek-chat"))
    }

    @Test
    fun `an install from before M12 keeps translating on open when the old switch was on`() {
        legacyPreferences().edit().putBoolean(LEGACY_AUTO_ON_OPEN, true).commit()

        val viewModel = buildViewModel(FakeKeyStorage())

        assertEquals(TranslationWhen.ON_OPEN, appPreferences.translationWhen.get())
        assertEquals(TranslationTrigger.ON_OPEN, viewModel.trigger)
        assertFalse(legacyPreferences().contains(LEGACY_AUTO_ON_OPEN))
    }

    @Test
    fun `a fresh install keeps the declared defaults and translates nothing by itself`() {
        // The engines the shipped build binds, Google among them: what a fresh install really sees.
        val viewModel = buildViewModel(
            storage = FakeKeyStorage(),
            engines = listOf(
                FakeEngine(TranslationEngineOption.GOOGLE.id),
                FakeEngine(TranslationEngineOption.LLM.id),
            ),
        )

        assertEquals(TranslationWhen.OFF, appPreferences.translationWhen.get())
        assertEquals(TranslationLanguages.DIFFER, appPreferences.translationLanguages.get())
        // 0.5.20: a fresh install translates with Google, which needs no key and no account.
        assertEquals(TranslationEngineOption.GOOGLE, appPreferences.feedEngine.get())
        assertEquals(TranslationEngineOption.GOOGLE, viewModel.feedEngine)
        assertEquals(TranslationEngineOption.GOOGLE, viewModel.articleEngine)
        assertEquals(TranslationEngineMode.MIXED, viewModel.engineMode)
        assertEquals(TranslationTrigger.NEVER, viewModel.trigger)
        assertNull(appPreferences.storedFeedEngine)
    }

    @Test
    fun `the old switch left off keeps the new default instead of burying it`() {
        legacyPreferences().edit().putBoolean(LEGACY_AUTO_ON_OPEN, false).commit()

        val viewModel = buildViewModel(FakeKeyStorage())

        assertEquals(TranslationWhen.OFF, appPreferences.translationWhen.get())
        assertEquals(TranslationTrigger.NEVER, viewModel.trigger)
        assertFalse(legacyPreferences().contains(LEGACY_AUTO_ON_OPEN))
    }

    @Test
    fun `the default engine is the on-device one when the build binds it`() {
        val onDevice = buildViewModel(
            storage = FakeKeyStorage(),
            engines = listOf(
                FakeEngine(TranslationEngineOption.MLKIT.id),
                FakeEngine(TranslationEngineOption.LLM.id),
            ),
        )

        assertEquals(TranslationEngineOption.MLKIT, onDevice.feedEngine)
        assertEquals(TranslationEngineOption.MLKIT, onDevice.articleEngine)
        assertNull(appPreferences.storedFeedEngine)
    }

    @Test
    fun `the migration runs once and never overwrites a later choice`() {
        legacyPreferences().edit().putBoolean(LEGACY_AUTO_ON_OPEN, true).commit()

        appPreferences.translationWhen.get()

        appPreferences.translationWhen.set(TranslationWhen.BACKGROUND)

        assertEquals(TranslationWhen.BACKGROUND, appPreferences.translationWhen.get())
        assertEquals(
            TranslationTrigger.BACKGROUND,
            buildViewModel(FakeKeyStorage()).trigger,
        )
    }

    @Test
    fun `the translation settings are written and read back after a restart`() {
        val viewModel = buildViewModel(FakeKeyStorage(), engines = bothEngines())

        viewModel.onEngineModeChange(TranslationEngineMode.MIXED)
        viewModel.onFeedEngineChange(TranslationEngineOption.MLKIT)
        viewModel.onArticleEngineChange(TranslationEngineOption.MANUAL)
        viewModel.onTriggerChange(TranslationTrigger.ON_BUTTON)
        viewModel.onLanguagesChange(TranslationLanguages.ALL)

        assertEquals(TranslationEngineOption.MLKIT, appPreferences.feedEngine.get())
        assertEquals(TranslationEngineOption.MANUAL, appPreferences.articleEngine.get())
        assertEquals(TranslationEngineMode.MIXED, appPreferences.translationEngineMode.get())
        assertEquals(TranslationTrigger.ON_BUTTON, appPreferences.translationTrigger.get())
        assertEquals(TranslationLanguages.ALL, appPreferences.translationLanguages.get())

        val restarted = buildViewModel(FakeKeyStorage(), engines = bothEngines())

        assertEquals(TranslationEngineOption.MLKIT, restarted.feedEngine)
        // The dead value is not migrated: it stays in the store and is read as the default engine.
        assertEquals(TranslationEngineOption.MANUAL, appPreferences.storedArticleEngine)
        assertEquals(TranslationEngineOption.MLKIT, restarted.articleEngine)
        assertEquals(TranslationEngineMode.MIXED, restarted.engineMode)
        assertEquals(TranslationTrigger.ON_BUTTON, restarted.trigger)
        assertEquals(TranslationLanguages.ALL, restarted.languages)
    }

    @Test
    fun `the picker shows the default engine when the stored one is dead`() {
        appPreferences.feedEngine.set(TranslationEngineOption.MANUAL)
        appPreferences.articleEngine.set(TranslationEngineOption.MANUAL)

        val viewModel = buildViewModel(FakeKeyStorage(), engines = bothEngines())

        assertEquals(TranslationEngineOption.MANUAL, appPreferences.storedFeedEngine)
        assertEquals(TranslationEngineOption.MANUAL, appPreferences.storedArticleEngine)
        assertEquals(TranslationEngineOption.MLKIT, viewModel.feedEngine)
        assertEquals(TranslationEngineOption.MLKIT, viewModel.articleEngine)
    }

    @Test
    fun `one engine mode writes the same engine for the feed and the article`() {
        val viewModel = buildViewModel(FakeKeyStorage(), engines = bothEngines())

        viewModel.onEngineModeChange(TranslationEngineMode.SINGLE)
        viewModel.onArticleEngineChange(TranslationEngineOption.MLKIT)

        assertEquals(TranslationEngineOption.MLKIT, appPreferences.feedEngine.get())
        assertEquals(TranslationEngineOption.MLKIT, appPreferences.articleEngine.get())
        assertEquals(TranslationEngineOption.MLKIT, viewModel.feedEngine)
    }

    private fun bothEngines() = listOf(
        FakeEngine(TranslationEngineOption.LLM.id),
        FakeEngine(TranslationEngineOption.MLKIT.id),
    )

    @Test
    fun `an engine this build does not have is not offered`() {
        val viewModel = buildViewModel(FakeKeyStorage())

        assertTrue(viewModel.availableEngines.contains(TranslationEngineOption.LLM))
        assertFalse(viewModel.availableEngines.contains(TranslationEngineOption.MLKIT))
    }

    @Test
    fun `the manual engine is not offered in the settings picker`() {
        val viewModel = buildViewModel(FakeKeyStorage(), engines = bothEngines())

        assertFalse(viewModel.availableEngines.contains(TranslationEngineOption.MANUAL))
        assertTrue(viewModel.availableEngines.contains(TranslationEngineOption.LLM))
    }

    @Test
    fun `an on-device engine shows up once it is bound`() {
        val viewModel = buildViewModel(
            storage = FakeKeyStorage(),
            engines = listOf(FakeEngine(TranslationEngineOption.MLKIT.id)),
        )

        assertTrue(viewModel.availableEngines.contains(TranslationEngineOption.MLKIT))
    }

    @Test
    fun `a chosen model is remembered`() {
        val viewModel = buildViewModel(FakeKeyStorage())

        viewModel.onModelSelected("deepseek-reasoner")

        assertEquals("deepseek-reasoner", appPreferences.aiModel.get())
        assertFalse(viewModel.isCustomModel)
    }

    private fun buildViewModel(
        storage: AiKeyStorage,
        engines: List<TranslationEngine> = listOf(FakeEngine(TranslationEngineOption.LLM.id)),
    ) = AiSettingsViewModel(
        appPreferences = appPreferences,
        aiKeyStorage = storage,
        llmClient = llmClient,
        budget = budget,
        translationEngines = TranslationEngines(engines),
    )

    /** The raw shared preferences, so a test can look like an install made before M12. */
    private fun legacyPreferences() =
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(application)

    private class FakeEngine(override val engineTag: String) : TranslationEngine {
        override suspend fun translate(request: TranslationRequest) = TranslationResult(
            html = request.html,
            title = request.title,
            translated = 0,
            total = 0,
        )
    }

    private class FakeKeyStorage : AiKeyStorage {
        private var key: String? = null

        var saveCalls = 0
            private set

        var failNextSave = false

        override val hasKey: Boolean
            get() = key != null

        override fun save(key: String) {
            saveCalls++

            if (failNextSave) {
                failNextSave = false
                throw IllegalStateException("keystore unavailable")
            }

            this.key = key.trim().ifEmpty { null }
        }

        override fun read(): String? = key

        override fun delete() {
            key = null
        }

        override fun masked(): String? = key?.let { "••••" + it.takeLast(4) }
    }

    companion object {
        private const val KEY = "sk-x1234567890abcd"
        private const val LEGACY_AUTO_ON_OPEN = "translation_auto_on_open"
    }
}
