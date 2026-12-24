package com.capyreader.app.ui.settings.panels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineMode
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationLanguages
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.translation.TitlePassRunner
import com.capyreader.app.translation.TranslationDailyLimit
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.common.launchIO
import com.jocmp.capy.common.withUIContext
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.translation.ConnectionStatus
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.LlmProvider
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.normalizeEndpoint

/**
 * Backs the "AI and translation" settings panel. The saved key is never loaded into [keyInput]:
 * only its mask is displayed, and the field is meant for a fresh value.
 */
class AiSettingsViewModel(
    private val appPreferences: AppPreferences,
    private val aiKeyStorage: AiKeyStorage,
    private val llmClient: LlmClient,
    private val budget: TranslationBudget,
    private val translationEngines: TranslationEngines,
    private val titlePassRunner: TitlePassRunner? = null,
) : ViewModel() {
    var provider by mutableStateOf(savedProvider())
        private set

    /**
     * Models reported by the provider's `/models`. Memory only: they are not saved, so the picker
     * still works offline and a stale list never outlives the process.
     */
    var serverModels by mutableStateOf<List<String>?>(null)
        private set

    var isCustomModel by mutableStateOf(false)
        private set

    var endpoint by mutableStateOf(appPreferences.aiEndpoint.get())
        private set

    var model by mutableStateOf(appPreferences.aiModel.get())
        private set

    var keyInput by mutableStateOf("")
        private set

    var maskedKey by mutableStateOf(aiKeyStorage.masked())
        private set

    var isReplacingKey by mutableStateOf(false)
        private set

    var keyEvent by mutableStateOf<AiKeyEvent?>(null)
        private set

    var connectionStatus by mutableStateOf<ConnectionStatus?>(null)
        private set

    var isChecking by mutableStateOf(false)
        private set

    var targetLanguage by mutableStateOf(appPreferences.translationTargetLanguage.get())
        private set

    /** P1: one engine everywhere, or one for the feed and one for the article. */
    var engineMode by mutableStateOf(appPreferences.translationEngineMode.get())
        private set

    /** The engine of the feed — the headlines and the excerpts the list shows. */
    var feedEngine by mutableStateOf(
        translationEngines.resolve(translationEngines.selectedOption(appPreferences.storedFeedEngine))
    )
        private set

    /** The engine of the article body. */
    var articleEngine by mutableStateOf(
        translationEngines.resolve(translationEngines.selectedOption(appPreferences.storedArticleEngine))
    )
        private set

    /** P1: when a translation runs by itself — on open, on the button, in the background, or never. */
    var trigger by mutableStateOf(appPreferences.translationTrigger.get())
        private set

    var languages by mutableStateOf(appPreferences.translationLanguages.get())
        private set

    var dailyLimit by mutableStateOf(appPreferences.translationDailyLimit.get().toString())
        private set

    var requestsToday by mutableStateOf(budget.consumed())
        private set

    /** 0.5.38: the last pass over the headlines, verbatim, for the read-only line of the screen. */
    var titlePassReport by mutableStateOf(appPreferences.titlePassReport.get())
        private set

    /** 0.5.39: the last ask for a pass (`queued=… why=…`), written by the queue itself. */
    val titleQueueReport: String
        get() = appPreferences.titleQueueReport.get()

    /** 0.5.39: true while the "translate the headlines now" button runs its pass. */
    var titlePassRunning by mutableStateOf(false)
        private set

    /**
     * 0.5.39: the same pass the worker runs, in this screen coroutine and without WorkManager, so
     * the owner can tell "the worker never starts" from "the pass runs and finds nothing".
     */
    fun runTitlePass() {
        val runner = titlePassRunner ?: return

        if (titlePassRunning) return

        titlePassRunning = true

        viewModelScope.launchIO {
            try {
                runner.runAndReport()
            } catch (e: Throwable) {
                CapyLog.warn("title_translation", mapOf("stage" to "button", "error" to e.message))
            }

            val text = appPreferences.titlePassReport.get()

            withUIContext {
                titlePassReport = text
                titlePassRunning = false
            }
        }
    }

    val hasKey: Boolean
        get() = maskedKey != null

    /**
     * Engines this build has. A build without the on-device engine never offers it, so the picker
     * cannot point at an engine that is not there.
     */
    val availableEngines: List<TranslationEngineOption>
        get() = translationEngines.available

    /**
     * Provider models plus whatever the provider itself reported, in that order and without repeats.
     */
    val modelOptions: List<String>
        get() = (provider.models + serverModels.orEmpty()).distinct()

    val modelPlaceholder: String
        get() = provider.models.firstOrNull().orEmpty()

    fun onProviderChange(value: LlmProvider) {
        provider = value
        appPreferences.aiProvider.set(value.id)
        connectionStatus = null

        if (value.isCustom) {
            isCustomModel = true
            return
        }

        endpoint = value.baseUrl
        appPreferences.aiEndpoint.set(value.baseUrl)

        value.models.firstOrNull()?.let { first ->
            model = first
            appPreferences.aiModel.set(first)
            isCustomModel = false
        }
    }

    fun onEndpointChange(value: String) {
        endpoint = value
        appPreferences.aiEndpoint.set(value.trim())
        connectionStatus = null
    }

    /**
     * Leaving the field stores the normalized address, so the next visit and the reader both see
     * `https://api.deepseek.com/v1` rather than whichever spelling was typed.
     */
    fun onEndpointFocusLost() {
        val normalized = normalizeEndpoint(endpoint)

        if (normalized.isEmpty() || normalized == endpoint) return

        endpoint = normalized
        appPreferences.aiEndpoint.set(normalized)
    }

    fun onModelChange(value: String) {
        model = value
        isCustomModel = true
        appPreferences.aiModel.set(value.trim())
        connectionStatus = null
    }

    fun onModelSelected(value: String) {
        model = value
        isCustomModel = false
        appPreferences.aiModel.set(value)
        connectionStatus = null
    }

    fun onCustomModelSelected() {
        isCustomModel = true
    }

    /**
     * Fills the picker from the provider's `/models`. Optional: a provider without that endpoint
     * simply leaves the built-in list.
     */
    fun loadServerModels() {
        viewModelScope.launchIO {
            val models = llmClient.listModels(endpoint)

            withUIContext { serverModels = models }
        }
    }

    fun onKeyInputChange(value: String) {
        keyInput = value
    }

    fun startReplaceKey() {
        isReplacingKey = true
        keyInput = ""
    }

    fun cancelReplaceKey() {
        isReplacingKey = false
        keyInput = ""
    }

    fun saveKey() {
        if (keyInput.isBlank()) return

        runCatching { aiKeyStorage.save(keyInput) }
            .onSuccess {
                keyInput = ""
                maskedKey = aiKeyStorage.masked()
                isReplacingKey = false
                connectionStatus = null
                keyEvent = AiKeyEvent.SAVED
            }
            .onFailure { error ->
                // The key itself must never reach the log: only the failure type.
                CapyLog.warn(
                    "ai_key_save_failed",
                    mapOf("error_type" to error::class.simpleName),
                )
                keyEvent = AiKeyEvent.SAVE_FAILED
            }
    }

    fun onKeyEventShown() {
        keyEvent = null
    }

    fun deleteKey() {
        aiKeyStorage.delete()
        maskedKey = null
        keyInput = ""
        isReplacingKey = false
        connectionStatus = null
    }

    fun onTargetLanguageChange(value: String) {
        targetLanguage = value
        appPreferences.translationTargetLanguage.set(value)
    }

    fun onEngineModeChange(value: TranslationEngineMode) {
        engineMode = value
        appPreferences.translationEngineMode.set(value)
    }

    /**
     * In "one engine" mode the visible row writes both keys, so the split cannot drift while it is
     * hidden — switching back to "mixed" then shows the two engines the owner last saw.
     */
    fun onFeedEngineChange(value: TranslationEngineOption) {
        feedEngine = value
        appPreferences.feedEngine.set(value)

        if (engineMode == TranslationEngineMode.SINGLE) {
            articleEngine = value
            appPreferences.articleEngine.set(value)
        }
    }

    fun onArticleEngineChange(value: TranslationEngineOption) {
        articleEngine = value
        appPreferences.articleEngine.set(value)

        if (engineMode == TranslationEngineMode.SINGLE) {
            feedEngine = value
            appPreferences.feedEngine.set(value)
        }
    }

    fun onTriggerChange(value: TranslationTrigger) {
        trigger = value
        appPreferences.translationTrigger.set(value)
    }

    fun onLanguagesChange(value: TranslationLanguages) {
        languages = value
        appPreferences.translationLanguages.set(value)
    }

    /**
     * The limit comes from the ladder only: a number that is not a rung ([TranslationDailyLimit])
     * is ignored, so the screen cannot store a limit it does not offer.
     */
    fun onDailyLimitChange(value: String) {
        val limit = value.toIntOrNull()?.takeIf { rung -> rung in TranslationDailyLimit.steps } ?: return

        dailyLimit = limit.toString()

        appPreferences.translationDailyLimit.set(limit)
    }

    fun checkConnection() {
        if (isChecking) return

        val normalized = normalizeEndpoint(endpoint)

        if (normalized.isNotEmpty()) {
            endpoint = normalized
            appPreferences.aiEndpoint.set(normalized)
        }

        isChecking = true
        connectionStatus = null

        viewModelScope.launchIO {
            val status = llmClient.check(LlmConfig(endpoint = normalized, model = model))

            withUIContext {
                connectionStatus = status
                isChecking = false
                requestsToday = budget.consumed()
            }

            if (status == ConnectionStatus.Working) {
                loadServerModels()
            }
        }
    }

    fun refreshUsage() {
        requestsToday = budget.consumed()
        dailyLimit = appPreferences.translationDailyLimit.get().toString()
    }

    private fun savedProvider(): LlmProvider {
        val stored = appPreferences.aiProvider.get()

        return if (stored.isBlank()) {
            LlmProvider.fromEndpoint(appPreferences.aiEndpoint.get())
        } else {
            LlmProvider.fromId(stored)
        }
    }
}

/**
 * What the panel says after a save attempt. A one-shot value: the panel shows it and clears it.
 */
enum class AiKeyEvent {
    SAVED,
    SAVE_FAILED,
}
