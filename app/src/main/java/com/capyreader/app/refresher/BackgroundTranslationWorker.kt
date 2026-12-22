package com.capyreader.app.refresher

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationLanguages
import com.capyreader.app.translation.LanguageDecision
import com.capyreader.app.translation.LanguageDetector
import com.capyreader.app.translation.TranslationEngines
import com.capyreader.app.translation.TranslationLanguageGate
import com.jocmp.capy.Account
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * M12: translates what arrived with the last refresh, without the owner opening every article.
 *
 * Enqueued by [RefreshFeedsWorker] only when the owner picked "in the background after a refresh".
 * It runs under a network-and-battery constraint, and the work itself is bounded twice: a hard cap
 * on the articles and the characters of one run (independent of the daily limit, so a limit of
 * zero cannot turn it into an endless pass) and the shared [TranslationBudget], which stops it the
 * moment the day's requests are gone. Blocks already in the cache cost nothing and are not sent
 * again, so a repeated pass over the same articles makes no request.
 */
class BackgroundTranslationWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    private val appPreferences by inject<AppPreferences>()
    private val account by inject<Account>()
    private val engines by inject<TranslationEngines>()
    private val budget by inject<TranslationBudget>()
    private val aiKeyStore by inject<AiKeyStorage>()
    private val languageDetector by inject<LanguageDetector>()

    override suspend fun doWork(): Result {
        val translator = BackgroundTranslator(
            account = account,
            appPreferences = appPreferences,
            engines = engines,
            budget = budget,
            aiKeyStore = aiKeyStore,
            detectLanguage = { languageDetector.detect(it) },
        )

        return try {
            translator.run()
            Result.success()
        } catch (e: Exception) {
            CapyLog.error("background_translation", e)
            Result.failure()
        }
    }

    companion object {
        const val WORK_NAME = "background_translation"

        /** Fired from the end of a refresh; a pass already queued is not queued twice. */
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request(),
            )
        }

        fun request(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<BackgroundTranslationWorker>()
            .setConstraints(
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .build()
    }
}

/**
 * The pass behind [BackgroundTranslationWorker], kept apart from WorkManager so the caps, the cache
 * and the budget can be exercised without a worker. [detectLanguage] is the platform detector: an
 * undetected language never matches the target, so the article is translated.
 */
class BackgroundTranslator(
    private val account: Account,
    private val appPreferences: AppPreferences,
    private val engines: TranslationEngines,
    private val budget: TranslationBudget,
    private val aiKeyStore: AiKeyStorage,
    private val detectLanguage: (String) -> String,
) {
    /**
     * Articles taken from the top of the unread list. A deep unread list would otherwise be scanned
     * in full for every cap-sized pass.
     */
    private val scanLimit = SCAN_LIMIT

    /** P10: normalize, then the alphabet, then the detector, then the engine's own policy. */
    private val gate = TranslationLanguageGate(detect = detectLanguage)

    suspend fun run(): Report {
        if (!appPreferences.translationAutoPass) {
            return skipped("not_background")
        }

        val option = engines.selectedOption(appPreferences.storedArticleEngine)

        if (option == TranslationEngineOption.MANUAL) return skipped("manual")

        val engine = engines.engineFor(option) ?: return skipped("no_engine")

        if (engine.engineTag == ArticleTranslator.TAG && !aiKeyStore.hasKey) {
            return skipped("no_key")
        }

        val dailyLimit = budget.limit()

        if (dailyLimit != 0 && budget.consumed() >= dailyLimit) return skipped("budget_spent")

        val target = targetLanguage()

        // An empty setting is "no language picked", never the system one: the pass has nowhere to
        // translate to and sends nothing.
        if (target.isBlank()) return skipped("no_target")

        val languages = appPreferences.translationLanguages.get()

        // P10: the on-device engine needs a source language to pick a model; the chat model does not.
        val onDevice = engine.engineTag == TranslationEngineOption.MLKIT.id

        var articles = 0
        var characters = 0
        var skippedByAlphabet = 0
        var failed = 0
        var error: TranslationError? = null

        // 0.5.36: a feed the owner excluded is left alone here exactly as it is in the headline pass
        // and on open.
        val disabledFeeds = appPreferences.translationDisabledFeeds.get()

        for (articleID in pendingArticleIDs()) {
            if (articles >= MAX_ARTICLES || characters >= MAX_CHARACTERS) break

            val article = account.findArticle(articleID = articleID) ?: continue

            if (article.feedID in disabledFeeds) continue

            val content = article.content

            if (content.isBlank()) continue

            if (characters + content.length > MAX_CHARACTERS) break

            // "All" drops the same-language check, here and inside the engine (which skips a
            // request whose detected language matches the target). P10: the body is judged by the
            // alphabet first, and a body nothing can name is not sent to the on-device engine.
            val decision = if (languages == TranslationLanguages.DIFFER) {
                withContext(Dispatchers.Default) {
                    gate.decide(text = content, target = target, onDevice = onDevice)
                }
            } else {
                null
            }

            if (decision != null &&
                (decision.action == LanguageDecision.Action.SAME_LANGUAGE ||
                    decision.action == LanguageDecision.Action.LEAVE_ORIGINAL)
            ) {
                continue
            }

            if (decision?.byAlphabet == true) skippedByAlphabet++

            characters += content.length

            val result = engine.translate(
                TranslationRequest(
                    articleID = article.id,
                    title = article.title,
                    html = content,
                    targetLanguage = target,
                    detectedLanguage = decision?.language,
                    skippedByAlphabet = skippedByAlphabet,
                )
            )

            // One article's failure is not the pass's: it is counted and the next article is
            // tried. The budget is the exception — it is spent for the whole run, so there is
            // nothing left to try.
            if (result.error != null) {
                if (error == null) error = result.error
                failed++
                if (result.error == TranslationError.BUDGET) break
                continue
            }

            articles++
        }

        CapyLog.info(
            "background_translation",
            mapOf(
                "articles" to articles,
                "failed" to failed,
                "characters" to characters,
                "error" to error?.name,
            )
        )

        return Report(articles = articles, characters = characters, error = error, failed = failed)
    }

    /** A pass that never started says why in the log; a silent early return hid the reason. */
    private fun skipped(reason: String): Report {
        CapyLog.info(
            "background_translation",
            mapOf(
                "articles" to 0,
                "failed" to 0,
                "characters" to 0,
                "error" to null,
                "skipped" to reason,
            )
        )

        return Report()
    }

    private suspend fun pendingArticleIDs(): List<String> = withContext(Dispatchers.IO) {
        account.unreadArticleIDs(
            filter = ArticleFilter.default(),
            range = MarkRead.All,
            sortOrder = SortOrder.NEWEST_FIRST,
            query = null,
        ).take(scanLimit)
    }

    /** The explicit code the owner picked, or an empty string while nothing is picked. */
    private fun targetLanguage(): String = appPreferences.translationTargetLanguage.get()

    data class Report(
        val articles: Int = 0,
        val characters: Int = 0,
        val error: TranslationError? = null,
        val failed: Int = 0,
    )

    companion object {
        /** Hard per-run cap: twenty articles, whatever the daily limit says. */
        const val MAX_ARTICLES = 20

        /** Hard per-run cap on source characters, so one pass never uploads a whole day of news. */
        const val MAX_CHARACTERS = 60_000

        internal const val SCAN_LIMIT = 60

        /** The platform detector's "could not tell"; the engine is left to detect it itself. */
        private const val UNDETECTED = "und"
    }
}
