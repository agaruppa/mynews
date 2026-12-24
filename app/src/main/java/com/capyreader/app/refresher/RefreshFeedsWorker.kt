package com.capyreader.app.refresher

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.logging.CapyLog
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class RefreshFeedsWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    private val refresher by inject<FeedRefresher>()
    private val appPreferences by inject<AppPreferences>()
    private val aiKeyStore by inject<AiKeyStorage>()
    private val engines by inject<TranslationEngines>()
    private val titleQueue by inject<TitleTranslationQueue>()

    override suspend fun doWork(): Result {
        CapyLog.info("refresh_feeds_worker:start")
        return try {
            refresher.refresh()
            enqueueTitleTranslation()
            enqueueBackgroundTranslation()
            CapyLog.info("refresh_feeds_worker:success")
            Result.success()
        } catch (e: Exception) {
            CapyLog.error("refresh_feeds_worker", e)
            Result.failure()
        }
    }

    /**
     * The headlines the list shows, on the feed engine, and nothing else. P7: the rule lives in
     * [TitleTranslationQueue], so the planned refresh, the manual one and "important news" all ask
     * the same question. A build with ML Kit queues it without any chat-model key: the key is asked
     * for only when the chat model really is the engine of this pass.
     */
    private fun enqueueTitleTranslation() {
        titleQueue.afterRefresh()
    }

    /**
     * M12: the background translation follows the refresh, and only when the owner asked for it:
     * "in the background" in the settings (P1), a real article engine, and — for the chat model
     * only — a key. The on-device engine carries its own model, so a key requirement kept it from
     * ever running. The pass itself re-checks all of this, so a queued run that no longer applies
     * does nothing.
     */
    private fun enqueueBackgroundTranslation() {
        if (!appPreferences.translationAutoPass) return

        // The engine the build will really use: an untouched setting means the build's default
        // (the on-device engine when it is bound), not "no engine at all".
        val option = engines.selectedOption(appPreferences.storedArticleEngine)

        if (option == TranslationEngineOption.MANUAL) return
        if (option == TranslationEngineOption.LLM && !aiKeyStore.hasKey) return

        BackgroundTranslationWorker.enqueue(applicationContext)
    }
}
