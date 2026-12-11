package com.capyreader.app.translation

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.common.isOnWifi
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.refresher.TitlePassOutcome
import com.capyreader.app.refresher.shouldTranslateTitles
import com.jocmp.capy.Account
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationSegmentStatus
import com.jocmp.capy.translation.fragmentHash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Translates the two lines the list draws for an article — the headline and the excerpt under it —
 * right after a feed refresh, with the feed engine. No body is fetched and the pass never touches
 * the article engine. A headline needs no key while the feed translates on the device; the chat
 * model is asked for one only when it is the engine of this pass. The work is bounded by
 * [TitleTranslator.MAX_TITLES] articles.
 */
class TitleTranslationWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    private val appPreferences by inject<AppPreferences>()
    private val account by inject<Account>()
    private val engines by inject<TranslationEngines>()
    private val aiKeyStore by inject<AiKeyStorage>()
    private val languageDetector by inject<LanguageDetector>()

    override suspend fun doWork(): Result {
        val translator = TitleTranslator(
            source = AccountTitleSource(account),
            appPreferences = appPreferences,
            engines = engines,
            aiKeyStore = aiKeyStore,
            records = TranslationRecords(account.database),
            detectLanguage = { languageDetector.detect(it) },
            isOnWifi = { applicationContext.isOnWifi() },
        )

        return try {
            val report = translator.run()

            if (report.stoppedEarly && report.translatedLines > 0) {
                // The pass stopped on its own budget with the list unfinished. The next chunk is
                // chained behind this one instead of waiting for the next refresh, so a slow
                // phone still works through the backlog pass after pass.
                enqueue(applicationContext, append = true)
            }

            Result.success()
        } catch (e: CancellationException) {
            // WorkManager stopping the job is not a translation failure. It used to be logged as
            // one and answered with Result.failure(), so the pass was never retried and every
            // attempt began again at the same first article.
            CapyLog.info("title_translation", mapOf("why" to "CANCELLED"))
            throw e
        } catch (e: Exception) {
            CapyLog.error("title_translation", e)
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "title_translation"

        /**
         * No network constraint on purpose: the on-device engine works offline once its model is
         * there, and a pass that only reads the cache needs nothing at all.
         */
        fun enqueue(context: Context, append: Boolean = false) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
                request(),
            )
        }

        fun request(): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<TitleTranslationWorker>().build()
    }
}

/** Where the lines of a pass come from: the account in the app, a plain list in a test. */
interface TitleSource {
    suspend fun articleIDs(): List<String>

    suspend fun title(articleID: String): String?

    /** P7: the excerpt the list draws under the headline, translated in the same pass. */
    suspend fun summary(articleID: String): String?

    /**
     * P10: the feed the article belongs to. A headline with no excerpt under it borrows the
     * language of its own feed, so the feed has to be named; a source that cannot name one (a test,
     * a lookup that failed) leaves the headline to the detector.
     */
    suspend fun feedID(articleID: String): String? = null
}

/** The newest unread articles, the same order the list shows. */
class AccountTitleSource(private val account: Account) : TitleSource {
    override suspend fun articleIDs(): List<String> = withContext(Dispatchers.IO) {
        account.unreadArticleIDs(
            filter = ArticleFilter.default(),
            range = MarkRead.All,
            sortOrder = SortOrder.NEWEST_FIRST,
            query = null,
        ).take(SCAN_LIMIT)
    }

    override suspend fun title(articleID: String): String? = withContext(Dispatchers.IO) {
        account.findArticle(articleID = articleID)?.title
    }

    override suspend fun summary(articleID: String): String? = withContext(Dispatchers.IO) {
        account.findArticle(articleID = articleID)?.summary
    }

    override suspend fun feedID(articleID: String): String? = withContext(Dispatchers.IO) {
        account.findArticle(articleID = articleID)?.feedID
    }

    private companion object {
        const val SCAN_LIMIT = 500
    }
}

/**
 * The pass behind [TitleTranslationWorker], kept apart from WorkManager so the caps and the engine
 * choice can be exercised without a worker.
 *
 * A line already in the target language is skipped: there is nothing to translate, and the
 * on-device engine has no model that translates a language onto itself. That skip is written down
 * (P9), so the next pass reads it from the cache instead of running the detector on the line again.
 * A line already in the cache costs no request — the engine answers it from `translation_segments`
 * before it looks at its model.
 */
class TitleTranslator(
    private val source: TitleSource,
    private val appPreferences: AppPreferences,
    private val engines: TranslationEngines,
    private val aiKeyStore: AiKeyStorage,
    private val detectLanguage: (String) -> String,
    /** P7: the model of the on-device engine is downloaded on Wi-Fi; nothing is tried without it. */
    private val isOnWifi: () -> Boolean = { true },
    /**
     * P9: the cache the pass reads a line's status from and writes a same-language line into. Null
     * in a test that has no database: the pass then behaves as it did before the column existed.
     */
    private val records: TranslationRecords? = null,
    /**
     * P10: the languages this process has already seen per feed. A headline with no excerpt under it
     * takes its language from here instead of being detected on its own few words.
     */
    private val feedLanguages: FeedLanguageCache = FeedLanguageCache.shared,
    /**
     * P11: how long one pass may translate. A pass used to run until three hundred articles were
     * done — six minutes on this phone at 0.77 s a line — and WorkManager stopped it at 55-90 s
     * with `Job was cancelled` every time. No pass ever reached its summary, so no headline after
     * 26.11 was translated. A pass now stops on its own budget, writes what it did, and chains the
     * next chunk behind itself (see [TitleTranslationWorker.doWork]).
     */
    private val budgetMillis: Long = PASS_BUDGET_MILLIS,
) {
    private val gate = TranslationLanguageGate(
        detect = detectLanguage,
        feedLanguages = feedLanguages,
    )

    suspend fun run(): Report {
        // The mode says when a body is translated; the headline of a list row follows every
        // mode but "never" (see [shouldTranslateTitles]).
        if (!shouldTranslateTitles(appPreferences.translationTrigger.get())) {
            return skipped(TitlePassOutcome.OFF)
        }

        // The target language is an explicit code. An empty setting is "not picked", not "the
        // language of the system": the phone's own language says nothing about where the owner
        // wants the news, and falling back to it made English headlines look translated already.
        val target = targetLanguage()

        if (target.isBlank()) {
            return skipped(TitlePassOutcome.NO_TARGET)
        }

        val option = engines.selectedOption(appPreferences.storedFeedEngine)

        if (option == TranslationEngineOption.MANUAL) return skipped(TitlePassOutcome.MANUAL)

        val engine = engines.engineFor(option) ?: return skipped(TitlePassOutcome.NO_ENGINE)

        // The on-device engine needs no key; only the chat model does. A pass on ML Kit used to
        // wait for a key that a free, offline engine never asks for.
        if (engine.engineTag == ArticleTranslator.TAG && !aiKeyStore.hasKey) {
            return skipped(TitlePassOutcome.NO_KEY)
        }

        // P10: the engine this pass writes for decides what an unnamed text costs.
        val onDevice = engine.engineTag == TranslationEngineOption.MLKIT.id

        // P7: whether the model is on the phone is decided before the first request, not from a
        // failure that may never come. The download waits for Wi-Fi and returns nothing until there
        // is one, so a pass on mobile data without the model does not start at all: it writes the
        // wait down (the screen turns that into a message) and ends, instead of hanging on a
        // download that no network will ever finish.
        if (onDevice && !appPreferences.translationModelDownloaded.get() && !isOnWifi()) {
            appPreferences.translationModelPending.set(true)

            return skipped(TitlePassOutcome.WAITING_MODEL)
        }

        var titles = 0
        var summaries = 0
        var sameLanguage = 0
        var cachedSame = 0
        var cachedUnsupported = 0
        var skippedByAlphabet = 0
        var sentUndetected = 0
        var failed = 0
        var error: TranslationError? = null
        var budgetSpent = false
        var examined = 0
        var stoppedEarly = false

        val deadline = System.nanoTime() + budgetMillis * 1_000_000L

        // P10: the on-device engine needs a source language to pick a model, so a text no detector
        // could name is left where it is; the chat model is asked anyway (see [onDevice]).

        for (articleID in source.articleIDs()) {
            if (titles >= MAX_TITLES || budgetSpent) break

            if (System.nanoTime() >= deadline) {
                stoppedEarly = true

                break
            }

            val title = source.title(articleID)?.trim().orEmpty()
            val summary = source.summary(articleID)?.trim().orEmpty()

            // The headline first, the excerpt second, each a segment of its own in the cache: the
            // key is the hash of the text, so an excerpt can never be read as the headline of the
            // same article. An excerpt that repeats the headline is the same text and the same
            // key, so it is not asked for twice.
            val lines = listOfNotNull(
                title.takeIf { it.isNotEmpty() }?.let { Line(text = it, isTitle = true) },
                summary.takeIf { it.isNotEmpty() && it != title }?.let { Line(text = it, isTitle = false) },
            )

            // P9: one read of the cache for the lines of this article, before anything is asked of
            // the detector. A line the cache has already settled costs nothing on this pass.
            val statuses = cachedStatuses(
                texts = lines.map { it.text },
                target = target,
                engine = engine.engineTag,
            )

            // P10: the language of the row is decided on the headline glued to the excerpt — a bare
            // headline is too few words and a Latin product name in it read as Russian. A row with
            // no excerpt borrows the language of its own feed; until the feed has told this process
            // anything, the headline is all there is.
            val sample = if (summary.isEmpty()) title else "$title ${summary.take(SAMPLE_CHARACTERS)}"
            val feedID = if (summary.isEmpty()) source.feedID(articleID) else null

            var decision: LanguageDecision? = null

            for (line in lines) {
                examined++

                if (System.nanoTime() >= deadline) {
                    stoppedEarly = true

                    break
                }

                val cachedStatus = statuses[fragmentHash(line.text)]

                // Already in the target language: the cache says so, and the detector is not asked
                // about a line it has already answered.
                if (cachedStatus == TranslationSegmentStatus.SAME_LANGUAGE) {
                    cachedSame++
                    continue
                }

                // This engine has no way to translate the line: it is not asked for it again.
                if (cachedStatus == TranslationSegmentStatus.UNSUPPORTED) {
                    cachedUnsupported++
                    continue
                }

                // P10: one decision for the row, taken the first time a line needs it — the excerpt
                // of a headline already in the target language is the same language.
                val row = decision ?: withContext(Dispatchers.Default) {
                    gate.decide(
                        text = sample,
                        target = target,
                        onDevice = onDevice,
                        known = gate.dominantLanguage(feedID),
                    )
                }.also { decision = it }

                if (row.language != null) {
                    gate.remember(feedID = feedID, language = row.language)
                }

                if (row.action == LanguageDecision.Action.LEAVE_ORIGINAL) {
                    // P10: the on-device engine cannot translate from a language it cannot name, so
                    // the line keeps its words and nothing is written to the cache — a later pass
                    // tries again, when the feed has a language to lend.
                    continue
                }

                if (row.byAlphabet) skippedByAlphabet++

                // Text already in the target language is left alone. Under "translate all articles"
                // the body may still be translated on open.
                if (row.action == LanguageDecision.Action.SAME_LANGUAGE) {
                    sameLanguage++

                    // P9: written down, so the next pass reads the answer instead of running the
                    // detector on the same line again. The row is the line itself, under the engine
                    // of this pass — the same key a translated line is cached by.
                    writeSameLanguage(
                        articleID = articleID,
                        line = line,
                        target = target,
                        engine = engine.engineTag,
                    )

                    continue
                }

                if (row.undetected) sentUndetected++

                val result = translate(
                    engine = engine,
                    articleID = articleID,
                    line = line,
                    target = target,
                    detected = row.language,
                    skippedByAlphabet = skippedByAlphabet,
                )

                if (result.error != null) {
                    error = error ?: result.error
                    failed++
                    if (result.error == TranslationError.BUDGET) {
                        budgetSpent = true
                        break
                    }
                    continue
                }

                if (result.translated > 0) {
                    if (line.isTitle) titles++ else summaries++
                }
            }
        }

        // P7: the pass tells the owner later what it found. A line translated means the model is on
        // the phone; a connection or model failure means it is not, and the next pass waits for
        // Wi-Fi instead of knocking on the network again.
        if (onDevice) {
            when {
                titles + summaries > 0 -> {
                    appPreferences.translationModelDownloaded.set(true)
                    appPreferences.translationModelPending.set(false)
                }

                error == TranslationError.NETWORK || error == TranslationError.LOCAL_MODEL ->
                    appPreferences.translationModelPending.set(true)
            }
        }

        CapyLog.info(
            "title_translation",
            mapOf(
                "titles" to titles,
                "summaries" to summaries,
                "same_language" to sameLanguage,
                "cached_same" to cachedSame,
                "cached_unsupported" to cachedUnsupported,
                // P10: the rows the alphabet settled without the detector, and the lines sent
                // although no language could be named for them.
                "skipped_by_alphabet" to skippedByAlphabet,
                "sent_undetected" to sentUndetected,
                "failed" to failed,
                "error" to error?.name,
                "engine" to engine.engineTag,
                // Nothing was found to translate: the list had no line at all, and the
                // journal says so with a word of its own instead of a silent zero.
                "why" to TitlePassOutcome.NO_TITLES.logWord.takeIf { examined == 0 },
                // P11: the pass ran out of its own time before the list was finished.
                "stopped" to "deadline".takeIf { stoppedEarly },
            )
        )

        return Report(
            titles = titles,
            summaries = summaries,
            sameLanguage = sameLanguage,
            cachedSame = cachedSame,
            cachedUnsupported = cachedUnsupported,
            skippedByAlphabet = skippedByAlphabet,
            sentUndetected = sentUndetected,
            failed = failed,
            error = error,
            translatedLines = titles + summaries,
            stoppedEarly = stoppedEarly,
        )
    }

    /**
     * One line of the list, sent on its own. The line travels in the title field of the request —
     * the engine turns that field into one cached segment keyed by the hash of exactly this text,
     * which is the same key the list looks its translated headline up by. That is what lets an
     * excerpt be stored and found like a headline without a second cache or a second lookup.
     */
    private suspend fun translate(
        engine: TranslationEngine,
        articleID: String,
        line: Line,
        target: String,
        detected: String?,
        skippedByAlphabet: Int = 0,
    ) = engine.translate(
        TranslationRequest(
            articleID = articleID,
            title = line.text,
            html = "",
            targetLanguage = target,
            detectedLanguage = detected,
            skippedByAlphabet = skippedByAlphabet,
        )
    )

    /** The status of every line in the cache, keyed by the hash an engine caches a segment by. */
    private suspend fun cachedStatuses(
        texts: List<String>,
        target: String,
        engine: String,
    ): Map<String, TranslationSegmentStatus> {
        val cache = records ?: return emptyMap()

        if (texts.isEmpty()) return emptyMap()

        return cache.findSegments(
            sourceHashes = texts.map(::fragmentHash).distinct(),
            targetLanguage = target,
            engine = engine,
        ).mapValues { (_, cached) -> cached.status }
    }

    /** The line is already in the target language, and the cache says so from now on. */
    private suspend fun writeSameLanguage(
        articleID: String,
        line: Line,
        target: String,
        engine: String,
    ) {
        val cache = records ?: return

        cache.upsert(
            sourceHash = fragmentHash(line.text),
            targetLanguage = target,
            articleID = articleID,
            translatedHTML = line.text,
            engine = engine,
            status = TranslationSegmentStatus.SAME_LANGUAGE,
        )
    }

    /**
     * One journal line for a pass that does nothing, with the word the queue uses too: the owner
     * reads `why=OFF` or `why=NO_KEY` and knows which switch to look at.
     */
    private fun skipped(reason: TitlePassOutcome): Report {
        CapyLog.info("title_translation", mapOf("lines" to 0, "why" to reason.logWord))

        return Report()
    }

    /**
     * The language the pass translates onto — an explicit code the owner picked, or an empty
     * string while nothing is picked. No system fallback: [run] stops with `why=NO_TARGET` and
     * sends nothing instead.
     */
    private fun targetLanguage(): String = appPreferences.translationTargetLanguage.get()

    /** The headline or the excerpt under it: the two lines the list draws for an article. */
    private data class Line(val text: String, val isTitle: Boolean)

    data class Report(
        val titles: Int = 0,
        val summaries: Int = 0,
        val sameLanguage: Int = 0,
        /** P9: lines the cache had already settled — already in the target language. */
        val cachedSame: Int = 0,
        /** P9: lines the cache has marked as untranslatable by this engine. */
        val cachedUnsupported: Int = 0,
        /** P10: rows the alphabet settled — the detector was never asked about them. */
        val skippedByAlphabet: Int = 0,
        /** P10: lines sent although nothing could name their language. */
        val sentUndetected: Int = 0,
        val failed: Int = 0,
        val error: TranslationError? = null,
        /** P11: lines this pass translated itself — the cache does not count. */
        val translatedLines: Int = 0,
        /** P11: the pass hit its own time budget with the list unfinished. */
        val stoppedEarly: Boolean = false,
    )

    companion object {
        /** Hard per-pass cap: three hundred articles, whatever the feeds hold. */
        const val MAX_TITLES = 300

        /**
         * P11: how long one pass may translate, in milliseconds. WorkManager stops the job well
         * before a six-minute pass could finish; forty-five seconds leaves room to write the
         * summary and chain the next chunk.
         */
        const val PASS_BUDGET_MILLIS = 45_000L

        /** How much of the excerpt the detector reads: the headline plus the first lines of it. */
        const val SAMPLE_CHARACTERS = 200
    }
}
