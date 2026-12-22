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
import com.capyreader.app.preferences.TranslationEngineMode
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.refresher.TitlePassOutcome
import com.capyreader.app.refresher.shouldTranslateTitles
import com.jocmp.capy.Account
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.TitleBatch
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import com.jocmp.capy.translation.TranslationSegmentStatus
import com.jocmp.capy.translation.fragmentHash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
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
    private val runner by inject<TitlePassRunner>()

    override suspend fun doWork(): Result {
        // 0.5.39: the pass and its report live in TitlePassRunner, so the settings button runs the
        // very same pass without WorkManager, and every exit of this worker — success, failure, a
        // worker stopped by the system — leaves its line in title_pass_report.
        val report = runner.runAndReport() ?: return Result.retry()

        val budgetSpent = report.error == TranslationError.BUDGET
        val unfinished = report.stoppedEarly || report.remaining > 0
        val madeProgress = report.translatedLines > 0

        if (unfinished && madeProgress && !budgetSpent) {
            enqueue(applicationContext, append = true)
        }

        return Result.success()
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

    /**
     * 0.5.41: where a row comes from — the channel's title and the priority the server gave it.
     * The report names the channels the rows of a pass were taken from, so "rows=300" can be read
     * as "…MacRumors[main]=40, arXiv cs.AI[feed]=…" instead of a number to guess at. Null when the
     * source cannot name one (a test, a lookup that failed).
     */
    suspend fun feedTag(feedID: String): TitleFeed? = null
}

/** 0.5.41: a channel as the pass report names it. */
data class TitleFeed(val title: String, val priority: String)

/**
 * Every unread article of the account, newest first, the order the lists draw them.
 *
 * 0.5.41: this used to be `ArticleFilter.default()` (the Articles filter, which keeps main/important
 * feeds only) cut to the first five hundred ids of a query that had no ORDER BY at all. A folder
 * list has drawn every priority since 0.5.36 (ArticlePagerFactory.folderSource: FeedPriority.FEED),
 * so an arXiv channel the server marks `feed` was on the screen and never in a pass: it was dropped
 * by the priority clause before the cap, and `remaining=0` said the pass had nothing left to do.
 * The pass now asks for the same set a folder shows ([FeedPriority.FEED] = every priority) and for
 * all of it: the cap on what one pass translates is the translator's, not the source's.
 */
class AccountTitleSource(private val account: Account) : TitleSource {
    @Volatile
    private var feeds: Map<String, TitleFeed>? = null

    override suspend fun articleIDs(): List<String> = withContext(Dispatchers.IO) {
        account.unreadArticleIDs(
            filter = ArticleFilter.default(),
            range = MarkRead.All,
            sortOrder = SortOrder.NEWEST_FIRST,
            query = null,
            priority = FeedPriority.FEED,
        )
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

    override suspend fun feedTag(feedID: String): TitleFeed? = withContext(Dispatchers.IO) {
        val byID = feeds ?: account.feeds.first()
            .associate { feed ->
                feed.id to TitleFeed(title = feed.title, priority = feed.priority?.value ?: "null")
            }
            .also { feeds = it }

        byID[feedID]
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

        val counts = Counts()
        val startedAt = System.nanoTime()
        val deadline = startedAt + budgetMillis * 1_000_000L

        // 0.5.38: the engines behind the picked one, in the order the article pass tries them. The
        // headline pass used to call the picked engine and nothing else, so a refused engine left
        // the headlines in their own language while the same engine's refusal on the body was
        // answered by the next engine of the chain.
        val chain = engines.chain(option)

        val pass = Pass(
            engine = engine,
            option = option,
            chain = chain,
            target = target,
            onDevice = onDevice,
            batches = supportsBatches(engine),
            deadline = deadline,
            counts = counts,
        )

        // P10: the on-device engine needs a source language to pick a model, so a text no detector
        // could name is left where it is; the chat model is asked anyway (see [onDevice]).

        // 0.5.40: the cache is a cache. Nothing used to prune it: `deleteOlderThan` was never
        // called from the app, so translation_segments only ever grew. Every pass now drops the
        // rows older than [CACHE_RETENTION_DAYS] days (starred articles are kept by the query
        // itself), in batches, before it reads anything.
        val pruned = records?.let { cache ->
            runCatching {
                cache.deleteOlderThan(before = System.currentTimeMillis() - CACHE_RETENTION_DAYS * DAY_MILLIS)
            }.getOrDefault(0L)
        } ?: 0L

        if (pruned > 0) {
            CapyLog.info("title_translation", mapOf("stage" to "cache_pruned", "rows" to pruned))
        }

        val rows = rows(
            target = target,
            engine = engine,
            deadline = deadline,
            counts = counts,
        )

        // 0.5.31: every headline first, the excerpts under them second. One loop over the articles
        // used to translate a headline and the excerpt under it together, so a pass that ran out of
        // its budget paid for excerpts of the top of the list while headlines further down were
        // never asked for. Two passes put the lines the list is read by in front of the rest; the
        // excerpts follow while the budget lasts.
        translateLines(pass, rows.mapNotNull { row -> row.line(isTitle = true) })
        translateLines(pass, rows.mapNotNull { row -> row.line(isTitle = false) })

        // P7: the pass tells the owner later what it found. A line translated means the model is on
        // the phone; a connection or model failure means it is not, and the next pass waits for
        // Wi-Fi instead of knocking on the network again.
        if (onDevice) {
            when {
                counts.titles + counts.summaries > 0 -> {
                    appPreferences.translationModelDownloaded.set(true)
                    appPreferences.translationModelPending.set(false)
                }

                counts.error == TranslationError.NETWORK || counts.error == TranslationError.LOCAL_MODEL ->
                    appPreferences.translationModelPending.set(true)
            }
        }

        CapyLog.info(
            "title_translation",
            mapOf(
                "titles" to counts.titles,
                "summaries" to counts.summaries,
                "same_language" to counts.sameLanguage,
                "cached_same" to counts.cachedSame,
                "cached_unsupported" to counts.cachedUnsupported,
                // P10: the rows the alphabet settled without the detector, and the lines sent
                // although no language could be named for them.
                "skipped_by_alphabet" to counts.skippedByAlphabet,
                // 0.5.37: lines the pass meant to translate and never sent (deadline, budget).
                "remaining" to counts.deferred,
                "sent_undetected" to counts.sentUndetected,
                "failed" to counts.failed,
                "error" to counts.error?.name,
                "engine" to engine.engineTag,
                // 0.5.31: how much of the pass travelled in shared requests, and how many requests
                // it took: one line per request before, one per batch of lines now.
                "batched" to counts.batchedLines,
                "requests" to counts.requests,
                // 0.5.38: what the pass actually looked at, so a pass that translated nothing can
                // be read without guessing: the rows the list gave, the lines examined, the lines
                // that went to an engine, the engine that was picked and the one that answered.
                "rows" to rows.size,
                "examined" to counts.examined,
                "sent" to counts.sentLines,
                "target" to target,
                "picked" to option.id,
                "answered_by" to counts.answeredBy,
                "fallback" to counts.fallbackIndex.takeIf { it > 0 },
                "elapsed_ms" to ((System.nanoTime() - startedAt) / 1_000_000L),
                // Nothing was found to translate: the list had no line at all, and the
                // journal says so with a word of its own instead of a silent zero.
                "why" to TitlePassOutcome.NO_TITLES.logWord.takeIf { counts.examined == 0 },
                // P11: the pass ran out of its own time before the list was finished.
                "stopped" to "deadline".takeIf { counts.stoppedEarly },
            )
        )

        val verified = verify(rows = rows, target = target, pass = pass)

        return Report(
            titles = counts.titles,
            summaries = counts.summaries,
            sameLanguage = counts.sameLanguage,
            cachedSame = counts.cachedSame,
            cachedUnsupported = counts.cachedUnsupported,
            skippedByAlphabet = counts.skippedByAlphabet,
            sentUndetected = counts.sentUndetected,
            failed = counts.failed,
            error = counts.error,
            translatedLines = counts.titles + counts.summaries,
            stoppedEarly = counts.stoppedEarly,
            // 0.5.41: what the cap left of the list is remaining work as well — the worker reads
            // this number to chain the next chunk, and the cap used to end a pass with
            // `remaining=0` while rows below the three hundredth had never been looked at.
            remaining = counts.deferred + counts.leftoverRows,
            rows = rows.size,
            examined = counts.examined,
            sent = counts.sentLines,
            requests = counts.requests,
            engineTag = counts.answeredBy ?: engine.engineTag,
            pickedEngine = option.id,
            elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000L,
            target = target,
            untranslated = counts.untranslated,
            mode = appPreferences.translationEngineMode.get().id,
            samples = samples(rows = rows, target = target, pass = pass),
            received = counts.received,
            parsedOk = counts.parsedOk,
            persistedOk = verified.first,
            readbackOk = verified.second,
            uiTranslated = verified.third,
            config = configLine(pass = pass, target = target),
            buckets = bucketsLine(counts),
            rowsFirst = counts.firstArticleID.orEmpty(),
            rowsFeeds = rowsFeedsLine(counts),
            cache = cacheLine() + if (pruned > 0) " pruned=" + pruned else "",
        )
    }

    /**
     * 0.5.40: the settings the pass really ran with, written next to what it did — the raw keys,
     * the effective engines, the target, the trigger, the language filter and WHY the feed engine
     * is the one it is. No secrets: no key, no endpoint, no model name.
     */
    private fun configLine(pass: Pass, target: String): String {
        val mode = appPreferences.translationEngineMode.get()
        val storedFeed = appPreferences.feedEngine.let { if (it.isSet()) it.get().id else "NULL" }
        val storedArticle = appPreferences.articleEngine.let { if (it.isSet()) it.get().id else "NULL" }
        val effectiveFeed = appPreferences.storedFeedEngine?.id ?: "NULL"
        val effectiveArticle = appPreferences.storedArticleEngine?.id ?: "NULL"
        val reason = when {
            mode == TranslationEngineMode.SINGLE && appPreferences.storedArticleEngine != null ->
                "ENGINE_MODE(single)"

            appPreferences.storedFeedEngine != null -> "STORED_FEED_ENGINE"
            else -> "DEFAULT_ORDER"
        }

        return "cfg: engine_mode=" + mode.id +
            " stored_feed_engine=" + storedFeed +
            " stored_article_engine=" + storedArticle +
            " effective_feed_engine=" + effectiveFeed +
            " effective_article_engine=" + effectiveArticle +
            " target_language=" + target +
            " trigger=" + appPreferences.translationTrigger.get().id +
            " language_filter=" + appPreferences.translationLanguages.get().id +
            " reason=" + reason +
            " answered=" + pass.engine.engineTag
    }

    /**
     * 0.5.40: the translation cache itself — how many rows, of which kind, how big, from when to
     * when. Nothing purged it until now (the maintenance pass never called the prune), so the
     * owner's question "is the cache stuffed" is answered here in numbers instead of guessed at.
     */
    private suspend fun cacheLine(): String {
        val cache = records ?: return ""

        val byStatus = cache.countByStatus()

        val oldest = cache.oldestCreatedAt()
        val newest = cache.newestCreatedAt()

        fun stampText(at: Long): String = if (at > 0) TitlePassReportText.stampText(at) else "-"
        return "cache: rows=" + cache.countAll() +
            " ok=" + (byStatus[TranslationSegmentStatus.OK] ?: 0) +
            " same_language=" + (byStatus[TranslationSegmentStatus.SAME_LANGUAGE] ?: 0) +
            " unsupported=" + (byStatus[TranslationSegmentStatus.UNSUPPORTED] ?: 0) +
            " bytes=" + cache.totalBytes() +
            " oldest=" + stampText(oldest) +
            " newest=" + stampText(newest)
    }

    /** 0.5.40: what sat in the two buckets the owner asks about, by kind and with one example. */
    private fun bucketsLine(counts: Counts): String =
        "buckets: skipped_by_alphabet=" + counts.skippedByAlphabet +
            " (titles=" + counts.alphaTitles + " summaries=" + counts.alphaSummaries +
            " sample=\"" + (counts.alphaSample ?: "-") + "\")" +
            " cached_same=" + counts.cachedSame +
            " (titles=" + counts.cachedSameTitles + " summaries=" + counts.cachedSameSummaries +
            " sample=\"" + (counts.cachedSameSample ?: "-") + "\")" +
            " rows_first=" + rowsFirstText(counts) +
            " scan_ids=" + counts.scanIDs +
            " settled_rows=" + counts.settledRows +
            " left_rows=" + counts.leftoverRows

    /** 0.5.41: the first row of the pass — the article the list draws first and its own headline. */
    private fun rowsFirstText(counts: Counts): String {
        val id = counts.firstArticleID ?: return "-"

        return id + " \"" + short(counts.firstTitle.orEmpty()) + "\""
    }

    /**
     * 0.5.41: the channels the rows of the pass came from, five at most, and the priorities they
     * carry — the answer to "rows=300: из каких лент". A channel the server marks `feed` is named
     * here with that word, so a pass that still misses one is visible in its own report.
     */
    private fun rowsFeedsLine(counts: Counts): String {
        if (counts.rowsByFeed.isEmpty()) return ""

        val top = counts.rowsByFeed.entries
            .sortedByDescending { it.value }
            .take(FEED_ROWS_SHOWN)
            .joinToString(separator = ", ") { (key, count) -> key + "=" + count }

        val priorities = counts.rowsByPriority.entries
            .sortedByDescending { it.value }
            .joinToString(separator = ", ") { (key, count) -> key + "=" + count }

        return "rows_feeds: top=" + top +
            " (of " + counts.rowsByFeed.size + " channels)" +
            " priorities: " + priorities
    }

    /**
     * 0.5.40: after the pass, the cache is asked what it really holds for the headlines of the
     * rows, through the two reads the app has: the pass engine's own rows (status OK) and the read
     * the list makes ([TranslationRecords.findByHashesAnyEngine]). Three numbers, three stages:
     * written, readable, drawn.
     */
    private suspend fun verify(rows: List<Row>, target: String, pass: Pass): Triple<Int, Int, Int> {
        val cache = records ?: return Triple(0, 0, 0)

        val titles = rows.mapNotNull { row -> row.title.takeIf { it.isNotBlank() } }.distinct()

        if (titles.isEmpty()) return Triple(0, 0, 0)

        val hashes = titles.map(::fragmentHash)

        val written = cache.findSegments(
            sourceHashes = hashes,
            targetLanguage = target,
            engine = pass.engine.engineTag,
        ).values.count { it.status == TranslationSegmentStatus.OK }

        val readable = cache.findByHashesAnyEngine(
            sourceHashes = hashes,
            targetLanguage = target,
            preferredEngine = pass.option.id,
        )

        val drawn = rows.count { row ->
            row.title.isNotBlank() && readable.containsKey(fragmentHash(row.title))
        }

        return Triple(written, readable.size, drawn)
    }

    /**
     * 0.5.40: the first two headlines of the pass, traced end to end: the line, the hash the cache
     * keys it by, the row the cache of the pass engine holds (status, engine, the text itself) and
     * the text the list picks through `findByHashesAnyEngine`. Two lines are enough to tell "the
     * engine wrote nothing" from "the engine wrote the line itself" from "the list cannot see the
     * row", and both fit the report the settings screen already shows.
     */
    private suspend fun samples(rows: List<Row>, target: String, pass: Pass): List<String> {
        val cache = records ?: return emptyList()

        return rows.mapNotNull { row -> row.title.takeIf { it.isNotBlank() } }
            .distinct()
            .take(SAMPLE_LINES)
            .mapIndexed { position, title ->
                val hash = fragmentHash(title)

                val own = cache.findSegments(
                    sourceHashes = listOf(hash),
                    targetLanguage = target,
                    engine = pass.engine.engineTag,
                )[hash]

                val list = cache.findByHashesAnyEngine(
                    sourceHashes = listOf(hash),
                    targetLanguage = target,
                    preferredEngine = pass.option.id,
                )[hash]

                "sample " + (position + 1) +
                    ": title_raw=\"" + short(title) + "\" len=" + title.length +
                    " hash_write=" + hash.take(8) +
                    " target_write=" + target +
                    " engine_at_write=" + pass.engine.engineTag +
                    " engine_out=" + when {
                        own == null -> "none"
                        own.translatedHTML == title -> "unchanged(same=true)"
                        else -> "\"" + short(own.translatedHTML) + "\"(same=false)"
                    } +
                    " db_after=" + (own?.let { it.status.name + ":" + pass.engine.engineTag } ?: "none") +
                    " found=" + (own != null) +
                    " list_hash=" + hash.take(8) +
                    " list_hit=" + (list != null) +
                    " list_text=" + (list?.let { "\"" + short(it) + "\"" } ?: "none")
            }
    }

    /** A line of a sample cut to a length the report can carry on one line. */
    private fun short(text: String): String =
        text.replace("\n", " ").take(SAMPLE_CHARS)

    /**
     * The rows of the pass: the headline and the excerpt of each article, with the cache status of
     * both lines read once. The rows are loaded before anything is sent, so the headline pass can
     * walk the whole list and the excerpt pass can follow it.
     */
    private suspend fun rows(
        target: String,
        engine: TranslationEngine,
        deadline: Long,
        counts: Counts,
    ): List<Row> {
        val rows = mutableListOf<Row>()

        // 0.5.36: a feed the owner told the app not to translate sends nothing and gets no
        // headline: the row is skipped before the cache, the detector and the budget see it.
        val disabledFeeds = appPreferences.translationDisabledFeeds.get()

        // 0.5.41: the whole unread list the source hands over — newest first, every priority, not
        // the first five hundred ids of an unordered query.
        val ids = source.articleIDs()

        counts.scanIDs = ids.size

        for ((index, articleID) in ids.withIndex()) {
            if (System.nanoTime() >= deadline) {
                counts.stoppedEarly = true
                counts.deferred += ids.size - index

                break
            }

            val title = source.title(articleID)?.trim().orEmpty()
            val summary = source.summary(articleID)?.trim().orEmpty()
            val rowFeedID = source.feedID(articleID)

            if (rowFeedID != null && rowFeedID in disabledFeeds) continue

            // P10: the language of the row is decided on the headline glued to the excerpt — a bare
            // headline is too few words and a Latin product name in it read as Russian. A row with
            // no excerpt borrows the language of its own feed; until the feed has told this process
            // anything, the headline is all there is.
            val sample = if (summary.isEmpty()) title else "$title ${summary.take(SAMPLE_CHARACTERS)}"
            val feedID = if (summary.isEmpty()) rowFeedID else null

            // The headline first, the excerpt second, each a segment of its own in the cache: the
            // key is the hash of the text, so an excerpt can never be read as the headline of the
            // same article. An excerpt that repeats the headline is the same text and the same
            // key, so it is not asked for twice.
            val texts = listOfNotNull(
                title.takeIf { it.isNotEmpty() },
                summary.takeIf { it.isNotEmpty() && it != title },
            )

            // P9: one read of the cache for the lines of this article, before anything is asked
            // of the detector. A line the cache has already settled costs nothing on this pass.
            val statuses = cachedStatuses(
                texts = texts,
                target = target,
                engine = engine.engineTag,
            )

            // 0.5.41: a row whose every line the cache has already settled (translated, already in
            // the target language, or untranslatable by this engine) is counted and left where it
            // is. It takes no place of the [MAX_TITLES] of this pass: the first three hundred rows
            // of the list used to fill the pass on their own — every one of them already cached —
            // so the pass ended with `rows=300 remaining=0` and never looked at a row below them.
            val settled = settledLines(texts = texts, statuses = statuses, target = target)

            if (settled != null) {
                counts.settledRows++

                countSettled(counts = counts, title = title, settled = settled)

                continue
            }

            if (rows.size >= MAX_TITLES) {
                // The cap is on rows with work to do. What is left of the list is the next pass's.
                counts.leftoverRows = ids.size - index

                break
            }

            counts.firstArticleID = counts.firstArticleID ?: articleID
            counts.firstTitle = counts.firstTitle ?: title

            val tag = rowFeedID?.let { source.feedTag(it) }

            counts.countFeed(tag = tag, feedID = rowFeedID)

            rows += Row(
                articleID = articleID,
                title = title,
                summary = summary,
                sample = sample,
                feedID = feedID,
                statuses = statuses,
                feedTitle = tag?.title.orEmpty(),
                feedPriority = tag?.priority ?: "null",
            )
        }

        return rows
    }

    /**
     * 0.5.41: the lines of a row the cache has already settled, or null when at least one of them
     * still needs the pass. Mirrors the two rules of [prepare]: a line with no row in the cache is
     * work, and a `SAME_LANGUAGE` row whose own letters carry none of the target's script is a
     * wrong verdict taken back and asked again (0.5.38) — that one is work as well.
     */
    private fun settledLines(
        texts: List<String>,
        statuses: Map<String, TranslationSegmentStatus>,
        target: String,
    ): List<Pair<String, TranslationSegmentStatus>>? {
        val settled = ArrayList<Pair<String, TranslationSegmentStatus>>(texts.size)

        for (text in texts) {
            val status = statuses[fragmentHash(text)] ?: return null

            if (
                status == TranslationSegmentStatus.SAME_LANGUAGE &&
                AlphabetRules.verdict(text, target) == AlphabetVerdict.NOT_TARGET
            ) {
                return null
            }

            settled += text to status
        }

        return settled
    }

    /** 0.5.41: what a settled row would have counted in [prepare], counted here instead. */
    private fun countSettled(
        counts: Counts,
        title: String,
        settled: List<Pair<String, TranslationSegmentStatus>>,
    ) {
        counts.examined += settled.size

        for ((text, status) in settled) {
            when (status) {
                TranslationSegmentStatus.SAME_LANGUAGE -> {
                    counts.cachedSame++

                    if (text == title) counts.cachedSameTitles++ else counts.cachedSameSummaries++
                    counts.cachedSameSample = counts.cachedSameSample ?: short(text)
                }

                TranslationSegmentStatus.UNSUPPORTED -> counts.cachedUnsupported++

                else -> Unit
            }
        }
    }

    /**
     * One phase of the pass — the headlines, then the excerpts. A line the cache has settled is
     * closed here, a line in the target language is written down and left alone, and everything
     * else goes to the engine, alone or in a batch of neighbouring lines.
     */
    private suspend fun translateLines(pass: Pass, lines: List<Line>) {
        val batch = mutableListOf<Pending>()
        val ready = mutableListOf<List<Pending>>()

        suspend fun flush() {
            if (batch.isEmpty()) return

            val sending = batch.toList()

            batch.clear()

            if (!pass.batches) {
                send(pass, sending)

                return
            }

            ready += sending

            // 0.5.37: a wave of [PARALLEL_BATCHES] requests goes out as soon as it is full, while
            // the scan of the list goes on for the next one. The model is the slow part of the
            // pass, and a list whose rows are all read before the first request leaves the phone
            // waits for the detector of every row before it is told anything.
            if (ready.size >= PARALLEL_BATCHES) {
                sendWave(pass, ready)
            }
        }

        for (line in lines) {
            if (pass.counts.budgetSpent || pass.counts.stoppedEarly) break

            if (System.nanoTime() >= pass.deadline) {
                pass.counts.stoppedEarly = true

                break
            }

            val pending = prepare(pass, line)

            if (pending == null) {
                // A line the pass settled here (already in the target language, not translatable by
                // this engine, left alone for its language) is not "remaining": it needs no pass.
                continue
            }

            // The on-device engine translates one text per call and has no request that carries
            // several: a line goes on its own, exactly as it did before.
            if (!pass.batches) {
                send(pass, listOf(pending))

                continue
            }

            if (batch.isNotEmpty() && !joins(batch, pending)) {
                flush()

                if (pass.counts.budgetSpent || pass.counts.stoppedEarly) break
            }

            batch += pending
        }

        if (!pass.counts.budgetSpent && !pass.counts.stoppedEarly) {
            flush()
        }

        // The lines still waiting are not lost: they are what the next pass is chained for.
        if (ready.isNotEmpty()) {
            sendWave(pass, ready)
        }
    }

    /**
     * 0.5.37: one wave of the pass — up to [PARALLEL_BATCHES] requests at once, each on
     * [Dispatchers.IO] and each counting into a copy of its own ([Counts.merge] folds the copies
     * back in the order the batches were built). The pass coroutine stays the only one that touches
     * the numbers of the pass, the deadline and the switch that ends it, so a wave cannot race the
     * scan of the list.
     *
     * What ends a wave early is unchanged: the allowance spent, the deadline passed. A batch that
     * came back in fewer parts than it was sent is asked for line by line inside its own copy, as
     * before — a mismatch never leaks onto its neighbours in the wave.
     */
    private suspend fun sendWave(pass: Pass, batches: MutableList<List<Pending>>) {
        if (batches.isEmpty()) return

        val sending = batches.toList()

        batches.clear()

        if (pass.counts.budgetSpent || pass.counts.stoppedEarly) {
            // Nothing was sent: every line of the wave is work for the next pass.
            pass.counts.deferred += sending.sumOf { it.size }

            return
        }

        if (System.nanoTime() >= pass.deadline) {
            pass.counts.stoppedEarly = true
            pass.counts.deferred += sending.sumOf { it.size }

            return
        }

        val outcomes = coroutineScope {
            sending.map { one ->
                async(Dispatchers.IO) {
                    val counts = Counts()
                    val local = Pass(
                        engine = pass.engine,
                        option = pass.option,
                        chain = pass.chain,
                        target = pass.target,
                        onDevice = pass.onDevice,
                        batches = pass.batches,
                        deadline = pass.deadline,
                        counts = counts,
                    )

                    send(local, one)

                    counts
                }
            }.awaitAll()
        }

        outcomes.forEach { outcome ->
            pass.counts.merge(outcome)

            // A wave element that did not finish its lines (allowance spent, deadline passed) is
            // the same "remaining" the scan loop counts: the next pass picks them up.
            if (outcome.budgetSpent || outcome.stoppedEarly) {
                pass.counts.deferred += outcome.deferred
            }
        }
    }

    /**
     * Whether [pending] may travel in the same request as [batch]: the same source language, a
     * ceiling of [BATCH_MAX_LINES] lines and of [BATCH_MAX_CHARS] characters, and no line the
     * engine would drop from a batch — a text of one letter or of digits only is not a segment of
     * the engine at all, and its absence would shift every answer behind it onto its neighbour.
     */
    private fun joins(batch: List<Pending>, pending: Pending): Boolean {
        if (batch.size >= BATCH_MAX_LINES) return false

        // One source language per request: the engine is told it once for the whole batch, and a
        // request that named one language for lines of two would translate half of them wrong.
        if (batch.first().detected != pending.detected) return false

        if (!GoogleGtxEngine.isWorthSending(pending.text)) return false

        if (batch.any { !GoogleGtxEngine.isWorthSending(it.text) }) return false

        val length = batch.sumOf { it.text.length + PARAGRAPH_OVERHEAD } +
            pending.text.length + PARAGRAPH_OVERHEAD

        return length <= BATCH_MAX_CHARS
    }

    /**
     * The checks a line goes through before it is sent: the cache, then the row's language
     * decision. Returns `null` when the line is settled here — already in the target language, not
     * translatable by this engine, or left alone because no language could be named for it.
     */
    private suspend fun prepare(pass: Pass, line: Line): Pending? {
        val counts = pass.counts
        val row = line.row

        counts.examined++

        val cachedStatus = row.statuses[fragmentHash(line.text)]

        // Already in the target language: the cache says so, and the detector is not asked
        // about a line it has already answered.
        //
        // 0.5.38: unless the letters of the line prove the cache wrong. A row that says "already
        // in the target language" for a line with none of the target's script is a wrong verdict
        // (the detector named the target for a short Latin headline), and left in place it freezes
        // the line for ever: this pass, the article pass and the list all read it and none of them
        // asks for a translation again. The row is taken back and the line goes on to the engine.
        if (cachedStatus == TranslationSegmentStatus.SAME_LANGUAGE) {
            val contradicts = AlphabetRules.verdict(line.text, pass.target) == AlphabetVerdict.NOT_TARGET

            if (!contradicts) {
                counts.cachedSame++

                // 0.5.40: the bucket is split by kind and keeps one example, so "cached_same=348"
                // can be read as "348 Russian summaries, e.g. …" instead of a number to guess at.
                if (line.isTitle) counts.cachedSameTitles++ else counts.cachedSameSummaries++
                counts.cachedSameSample = counts.cachedSameSample ?: short(line.text)

                return null
            }

            records?.deleteSegment(
                sourceHash = fragmentHash(line.text),
                targetLanguage = pass.target,
                engine = pass.engine.engineTag,
            )

            counts.staleSame++

            CapyLog.warn(
                "title_translation",
                mapOf("stage" to "stale_same_language", "engine" to pass.engine.engineTag),
            )
        }

        // This engine has no way to translate the line: it is not asked for it again.
        if (cachedStatus == TranslationSegmentStatus.UNSUPPORTED) {
            counts.cachedUnsupported++

            return null
        }

        // P10: one decision for the row, taken the first time a line needs it — the excerpt of a
        // headline already in the target language is the same language, and the second phase of the
        // pass reads the decision the first one took instead of asking the detector again.
        val decision = row.decision ?: withContext(Dispatchers.Default) {
            gate.decide(
                text = row.sample,
                target = pass.target,
                onDevice = pass.onDevice,
                known = gate.dominantLanguage(row.feedID),
            )
        }.also { row.decision = it }

        if (decision.language != null) {
            gate.remember(feedID = row.feedID, language = decision.language)
        }

        if (decision.action == LanguageDecision.Action.LEAVE_ORIGINAL) {
            // P10: the on-device engine cannot translate from a language it cannot name, so the
            // line keeps its words and nothing is written to the cache — a later pass tries again,
            // when the feed has a language to lend.
            return null
        }

        if (decision.byAlphabet) {
            counts.skippedByAlphabet++

            if (line.isTitle) counts.alphaTitles++ else counts.alphaSummaries++
            counts.alphaSample = counts.alphaSample ?: short(line.text)
        }

        // Text already in the target language is left alone. Under "translate all articles" the
        // body may still be translated on open.
        if (decision.action == LanguageDecision.Action.SAME_LANGUAGE) {
            // 0.5.40: the decision is taken on the row's sample — the headline glued to the excerpt.
            // A Russian excerpt under an English headline names the target for the whole row, and
            // the headline was settled as SAME_LANGUAGE (written down as such, or taken from the
            // cache) on every pass: the owner's report showed `stale_same=0` while the headlines
            // stayed English. The line's own letters win — a line with none of the target's script
            // is sent, unnamed, and never written down as the target.
            if (AlphabetRules.verdict(line.text, pass.target) == AlphabetVerdict.NOT_TARGET) {
                counts.staleSame++

                CapyLog.warn(
                    "title_translation",
                    mapOf(
                        "stage" to "same_language_contradicted",
                        "engine" to pass.engine.engineTag,
                        "is_title" to line.isTitle.toString(),
                    ),
                )

                return Pending(
                    row = row,
                    text = line.text,
                    isTitle = line.isTitle,
                    detected = null,
                    skippedByAlphabet = counts.skippedByAlphabet,
                )
            }

            counts.sameLanguage++

            // P9: written down, so the next pass reads the answer instead of running the detector
            // on the same line again. The row is the line itself, under the engine of this pass —
            // the same key a translated line is cached by.
            writeSameLanguage(
                articleID = row.articleID,
                line = line,
                target = pass.target,
                engine = pass.engine.engineTag,
            )

            return null
        }

        if (decision.undetected) counts.sentUndetected++

        return Pending(
            row = row,
            text = line.text,
            isTitle = line.isTitle,
            detected = decision.language,
            skippedByAlphabet = counts.skippedByAlphabet,
        )
    }

    /**
     * One request of the pass: a single line goes in the title field on its own, a batch of lines
     * goes as one request with the rest of the lines as paragraphs of the body. The answers are put
     * back on the lines they came from and counted one by one.
     */
    private suspend fun send(pass: Pass, batch: List<Pending>) {
        val counts = pass.counts

        if (batch.isEmpty()) return

        // 0.5.37: a line that never left the phone — the allowance was spent or the pass ran out
        // of its own time — is "remaining": the worker chains the next pass for it. A line that was
        // sent and failed is not: it is counted as failed, and the next refresh asks again.
        if (counts.budgetSpent || counts.stoppedEarly) {
            counts.deferred += batch.size

            return
        }

        if (System.nanoTime() >= pass.deadline) {
            counts.stoppedEarly = true
            counts.deferred += batch.size

            return
        }

        counts.sentLines += batch.size

        var index = counts.fallbackIndex.coerceIn(0, maxOf(0, pass.chain.size - 1))
        var result = request(pass = pass, index = index, batch = batch)

        // 0.5.38: a batch the picked engine could not answer is asked of the next engine of the
        // chain, the same order the body goes through. A refused chat model (a rejected key, a
        // model name the provider does not serve, a 429, a timeout) used to mean "no headlines at
        // all" while the body of the article was still translated by the stand-in engine behind
        // it — a translated article over an original headline, pass after pass.
        while (
            result.error != null &&
            result.error != TranslationError.BUDGET &&
            index + 1 < pass.chain.size
        ) {
            index++
            counts.fallbackIndex = index

            CapyLog.warn(
                "title_translation",
                mapOf(
                    "stage" to "fallback",
                    "engine" to pass.chain[index].second.engineTag,
                    "error" to result.error?.name,
                ),
            )

            result = request(pass = pass, index = index, batch = batch)
        }

        counts.answeredBy = pass.chain.getOrNull(index)?.second?.engineTag ?: pass.engine.engineTag
        counts.requests += maxOf(1, result.requests)

        val failure = result.error

        if (failure == null) counts.received += batch.size

        // 0.5.40: the engine answered, and the answer was the line itself — nothing was translated.
        // It is a line the pass meant to translate and did not, so the next pass asks again, and
        // the report says how many such answers there were instead of counting them as titles.
        if (failure == null && result.untranslated > 0) {
            counts.untranslated += result.untranslated
        }

        if (failure != null) {
            counts.error = counts.error ?: failure

            if (failure == TranslationError.BUDGET) {
                counts.budgetSpent = true
                counts.failed += batch.size

                return
            }

            // 0.5.37: a shared request that failed is not the end of its lines. A batch is the
            // fragile shape of this pass — one answer for sixteen lines, cut at a token ceiling,
            // refused by the provider, answered in the wrong number of paragraphs — and the pass
            // has no fallback chain behind it, so a failed batch used to be a handful of headlines
            // left in their own language, silently. Each line is asked for on its own instead: a
            // single line is the shape the pass has always translated a headline in.
            if (batch.size > 1) {
                CapyLog.warn(
                    "title_translation",
                    mapOf(
                        "stage" to "batch_error",
                        "sent" to batch.size.toString(),
                        "error" to failure.name,
                    )
                )

                batch.forEach { line ->
                    if (pass.counts.budgetSpent || pass.counts.stoppedEarly) return@forEach

                    if (System.nanoTime() >= pass.deadline) {
                        pass.counts.stoppedEarly = true

                        return@forEach
                    }

                    send(pass, listOf(line))
                }

                return
            }

            counts.failed++
            CapyLog.warn(
                "title_translation",
                mapOf("stage" to "single_error", "error" to failure.name)
            )

            return
        }

        val texts = if (batch.size == 1) {
            // One line: the engine's own count says whether it came back translated. 0.5.37: a
            // single line is also taken when the answer is a non-blank title other than the source
            // — the cache is written by the engine either way, and a count of zero for a one-line
            // request used to drop a translation the engine really had made.
            when {
                result.translated > 0 -> listOf(result.title)
                result.title.isNotBlank() && result.title != batch.first().text -> listOf(result.title)
                else -> null
            }
        } else {
            TitleBatch.parts(html = result.html, expected = batch.size - 1)
                ?.let { rest -> listOf(result.title) + rest }
        }

        if (texts == null) {
            if (batch.size == 1) return

            // The answer did not come back in as many parts as were sent: every line is asked for on
            // its own instead of being shifted onto its neighbour. Nothing is lost but the speed.
            CapyLog.warn(
                "title_translation",
                mapOf("stage" to "batch_mismatch", "sent" to batch.size.toString())
            )

            batch.forEach { line -> send(pass, listOf(line)) }

            return
        }

        counts.parsedOk += batch.size

        if (batch.size > 1) counts.batchedLines += batch.size

        batch.forEachIndexed { position, line ->
            // A blank answer is no translation: the line keeps its words and is not counted.
            val text = texts.getOrNull(position)?.takeIf { it.isNotBlank() } ?: return@forEachIndexed

            if (line.isTitle) counts.titles++ else counts.summaries++
        }
    }

    /**
     * One batch on one engine of the chain: a single line goes in the title field on its own, a
     * batch of lines goes as one request with the rest of them as paragraphs of the body.
     */
    private suspend fun request(pass: Pass, index: Int, batch: List<Pending>): TranslationResult {
        val engine = pass.chain.getOrNull(index)?.second ?: pass.engine

        if (batch.size == 1) {
            val single = batch.first()

            return translate(
                engine = engine,
                articleID = single.row.articleID,
                text = single.text,
                target = pass.target,
                detected = single.detected,
                skippedByAlphabet = single.skippedByAlphabet,
            )
        }

        return translateBatch(pass = pass, engine = engine, batch = batch)
    }

    /**
     * One batch of lines in a single request. The first line travels in the title field and the
     * rest as paragraphs of the body, which is the shape both engines that can carry several
     * segments in one call already work with: the page is cut into text nodes, each node is a
     * segment, each answer goes back into the node it came from, and each one is cached under the
     * hash of its own text — the same key this pass looks a line up by, whatever the article id on
     * the request says. A batch of one never takes this path.
     */
    private suspend fun translateBatch(
        pass: Pass,
        engine: TranslationEngine,
        batch: List<Pending>,
    ) = engine.translate(
        TranslationRequest(
            articleID = batch.first().row.articleID,
            title = batch.first().text,
            html = TitleBatch.html(batch.drop(1).map { it.text }),
            targetLanguage = pass.target,
            detectedLanguage = batch.first().detected,
            skippedByAlphabet = batch.first().skippedByAlphabet,
        )
    )

    /**
     * The engines that take more than one text in a single request: Google and the chat model both
     * cut a request into segments already, and one request for a batch of headlines is what makes a
     * pass of a hundred lines take seconds instead of a minute. The on-device engine translates one
     * text per call and offers no batch entry point, so a pass on it keeps asking line by line.
     */
    private fun supportsBatches(engine: TranslationEngine): Boolean =
        engine.engineTag == GoogleGtxEngine.TAG || engine.engineTag == ArticleTranslator.TAG

    /**
     * One line of the list, sent on its own. The line travels in the title field of the request —
     * the engine turns that field into one cached segment keyed by the hash of exactly this text,
     * which is the same key the list looks its translated headline up by. That is what lets an
     * excerpt be stored and found like a headline without a second cache or a second lookup.
     */
    private suspend fun translate(
        engine: TranslationEngine,
        articleID: String,
        text: String,
        target: String,
        detected: String?,
        skippedByAlphabet: Int = 0,
    ) = engine.translate(
        TranslationRequest(
            articleID = articleID,
            title = text,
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

        return Report(outcome = reason)
    }

    /**
     * The language the pass translates onto — an explicit code the owner picked, or an empty
     * string while nothing is picked. No system fallback: [run] stops with `why=NO_TARGET` and
     * sends nothing instead.
     */
    private fun targetLanguage(): String = appPreferences.translationTargetLanguage.get()

    /** The headline or the excerpt under it: the two lines the list draws for an article. */
    private class Line(val row: Row, val text: String, val isTitle: Boolean)

    /**
     * One row of the list: the headline, the excerpt under it, and what the pass already knows
     * about the two — the cache status of each line and the language decision taken for the row.
     * The decision is kept on the row so the second phase of the pass, the excerpts, reads the
     * answer the first one got instead of running the detector on the same words again.
     */
    private class Row(
        val articleID: String,
        val title: String,
        val summary: String,
        /** The headline glued to the first lines of the excerpt: what the language is decided on. */
        val sample: String,
        /** The feed the row belongs to, when the row has no excerpt to tell its language by. */
        val feedID: String?,
        val statuses: Map<String, TranslationSegmentStatus>,
        /** 0.5.41: the channel of the row and its priority, for the report's breakdown. */
        val feedTitle: String = "",
        val feedPriority: String = "null",
    ) {
        var decision: LanguageDecision? = null

        fun line(isTitle: Boolean): Line? = if (isTitle) {
            title.takeIf { it.isNotEmpty() }?.let { Line(row = this, text = it, isTitle = true) }
        } else {
            summary.takeIf { it.isNotEmpty() && it != title }
                ?.let { Line(row = this, text = it, isTitle = false) }
        }
    }

    /** A line the pass is about to send, with the row it belongs to and the language it is in. */
    private class Pending(
        val row: Row,
        val text: String,
        val isTitle: Boolean,
        val detected: String?,
        val skippedByAlphabet: Int,
    )

    /** What one pass is working with: the engine, the target and the budget it must stay inside. */
    private class Pass(
        val engine: TranslationEngine,
        /** The engine the owner picked — the one the chain was built from. */
        val option: TranslationEngineOption,
        /** 0.5.38: the picked engine first, then the engines behind it. */
        val chain: List<Pair<TranslationEngineOption, TranslationEngine>>,
        val target: String,
        val onDevice: Boolean,
        /** Whether the engine takes several lines in one request. */
        val batches: Boolean,
        val deadline: Long,
        val counts: Counts,
    )

    /**
     * The numbers of the pass, and the two switches that end it.
     *
     * 0.5.37: a wave of requests runs on its own copy of these numbers ([merge] folds it back in),
     * so nothing here is written from two coroutines at once: the scan loop and the merging run in
     * the one coroutine that owns the pass, and each request of a wave counts into a copy of its own.
     */
    private class Counts {
        var titles = 0
        var summaries = 0
        var sameLanguage = 0
        var cachedSame = 0
        var cachedUnsupported = 0
        var skippedByAlphabet = 0
        var sentUndetected = 0

        /** 0.5.40: lines an engine answered with the line itself — sent, answered, not translated. */
        var untranslated = 0

        /** 0.5.40: stage counters of the pass — the chain from a request to a line on the screen. */
        var received = 0
        var parsedOk = 0

        /** 0.5.40: what the two buckets the owner asks about really hold. */
        var alphaTitles = 0
        var alphaSummaries = 0
        var alphaSample: String? = null
        var cachedSameTitles = 0
        var cachedSameSummaries = 0
        var cachedSameSample: String? = null
        var firstArticleID: String? = null
        var firstTitle: String? = null

        /**
         * 0.5.41: the scan of the list — how many unread ids the source handed over, how many rows
         * the cache had already settled (they cost no request and take no place of the cap), and
         * how many rows with work were left for the next pass.
         */
        var scanIDs = 0
        var settledRows = 0
        var leftoverRows = 0

        /** 0.5.41: where the rows came from — channel title and priority, counted. */
        val rowsByFeed = mutableMapOf<String, Int>()
        val rowsByPriority = mutableMapOf<String, Int>()

        fun countFeed(tag: TitleFeed?, feedID: String?) {
            val key = when {
                tag != null -> tag.title + "[" + tag.priority + "]"
                feedID != null -> feedID
                else -> "(unknown)"
            }

            rowsByFeed[key] = (rowsByFeed[key] ?: 0) + 1

            val priority = tag?.priority ?: "null"
            rowsByPriority[priority] = (rowsByPriority[priority] ?: 0) + 1
        }

        var failed = 0
        var error: TranslationError? = null
        var budgetSpent = false
        var examined = 0
        var stoppedEarly = false

        /** 0.5.31: lines that travelled in a shared request, and requests the pass made. */
        var batchedLines = 0
        var requests = 0

        /** 0.5.38: lines handed to an engine, the engine that answered last, and how far the pass
         * had to walk down the chain; a stale "same language" row it took back. */
        var sentLines = 0
        var answeredBy: String? = null
        var fallbackIndex = 0
        var staleSame = 0

        /**
         * 0.5.37: lines the pass meant to translate and did not get to — the deadline or the
         * allowance came first, or the rows of the list were not even read. What the worker reads
         * to chain the next chunk.
         */
        var deferred = 0

        /** Folds one request's (or one wave element's) numbers back into the pass. */
        fun merge(other: Counts) {
            titles += other.titles
            summaries += other.summaries
            sameLanguage += other.sameLanguage
            cachedSame += other.cachedSame
            cachedUnsupported += other.cachedUnsupported
            skippedByAlphabet += other.skippedByAlphabet
            sentUndetected += other.sentUndetected
            untranslated += other.untranslated
            received += other.received
            parsedOk += other.parsedOk
            alphaTitles += other.alphaTitles
            alphaSummaries += other.alphaSummaries
            alphaSample = alphaSample ?: other.alphaSample
            cachedSameTitles += other.cachedSameTitles
            cachedSameSummaries += other.cachedSameSummaries
            cachedSameSample = cachedSameSample ?: other.cachedSameSample
            firstArticleID = firstArticleID ?: other.firstArticleID
            firstTitle = firstTitle ?: other.firstTitle
            scanIDs = maxOf(scanIDs, other.scanIDs)
            settledRows += other.settledRows
            leftoverRows = maxOf(leftoverRows, other.leftoverRows)
            other.rowsByFeed.forEach { (key, count) ->
                rowsByFeed[key] = (rowsByFeed[key] ?: 0) + count
            }
            other.rowsByPriority.forEach { (key, count) ->
                rowsByPriority[key] = (rowsByPriority[key] ?: 0) + count
            }
            failed += other.failed
            examined += other.examined
            batchedLines += other.batchedLines
            requests += other.requests
            sentLines += other.sentLines
            staleSame += other.staleSame
            answeredBy = answeredBy ?: other.answeredBy
            fallbackIndex = maxOf(fallbackIndex, other.fallbackIndex)
            error = error ?: other.error
            budgetSpent = budgetSpent || other.budgetSpent
            stoppedEarly = stoppedEarly || other.stoppedEarly
        }
    }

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
        /**
         * 0.5.37: lines the pass meant to translate and did not get to. More than zero means the
         * list still has work for another pass, whatever the reason the pass stopped for.
         */
        val remaining: Int = 0,
        /** 0.5.38: the rows the list gave the pass. */
        val rows: Int = 0,
        /** 0.5.38: lines the pass looked at (cached ones included). */
        val examined: Int = 0,
        /** 0.5.38: lines that went to an engine. */
        val sent: Int = 0,
        val requests: Int = 0,
        /** 0.5.38: the engine that answered the last request (picked one unless it fell back). */
        val engineTag: String? = null,
        val pickedEngine: String? = null,
        /** 0.5.38: what the pass said when it did nothing at all ("NO_KEY", "OFF", ...). */
        val outcome: TitlePassOutcome? = null,
        /** 0.5.38: what a stale "same language" row cost: taken back and asked again. */
        val staleSame: Int = 0,
        val elapsedMillis: Long = 0,
        /** 0.5.38: the language the pass was translating onto. */
        val target: String = "",
        /** 0.5.40: lines an engine answered with the line itself — sent, answered, not translated. */
        val untranslated: Int = 0,
        /** 0.5.40: the engine mode the pass ran in ("single" / "mixed"). */
        val mode: String = "",
        /**
         * 0.5.40: one or two headlines of the pass traced all the way to what the list draws —
         * the line, its cache key, the row the cache holds for it and the text the list picks. It
         * is the shortest answer to "the pass says translated and the list is still English".
         */
        val samples: List<String> = emptyList(),
        /** 0.5.40: stage counters — answers received, answers parsed, rows written/readable/drawn. */
        val received: Int = 0,
        val parsedOk: Int = 0,
        val persistedOk: Int = 0,
        val readbackOk: Int = 0,
        val uiTranslated: Int = 0,
        /** 0.5.40: the raw and effective settings the pass ran with, one line. */
        val config: String = "",
        /** 0.5.40: what the alphabet and the cache buckets held, one line. */
        val buckets: String = "",
        /** 0.5.40: the first article of the rows the pass walked (0.5.41: id and its headline). */
        val rowsFirst: String = "",
        /** 0.5.41: the channels and priorities the rows of the pass were taken from. */
        val rowsFeeds: String = "",
        /** 0.5.40: the translation cache itself — rows by kind, size, oldest and newest stamp. */
        val cache: String = "",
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

        /**
         * 0.5.32: how many lines one shared request may carry.
         * 0.5.36: sixteen, not forty, and the characters below at 1 500. A pass writes every batch
         * to the cache as it lands and the list re-reads it as the cache moves, so the first
         * headlines are on the screen after one short request instead of after a request that
         * carries the whole screen and more.
         */
        const val BATCH_MAX_LINES = 16

        /**
         * 0.5.36: the characters one shared request may carry, the paragraph markup of the extra
         * lines included. A request of a few hundred characters comes back in a second or two; the
         * 3 500 of 0.5.32 was a request the reader waited ten seconds for.
         */
        const val BATCH_MAX_CHARS = 1_500

        /** What one extra line costs in markup once it is wrapped as a paragraph of the body. */
        const val PARAGRAPH_OVERHEAD = 7

        /**
         * 0.5.37: requests in flight at once for a pass over the headlines — a wave of batches of
         * neighbouring lines, the same window the article pass uses. Enough to hide the latency of
         * the model on a list of a hundred rows, never a burst: four requests of at most
         * [BATCH_MAX_CHARS] characters at a time.
         */
        const val PARALLEL_BATCHES = 4

        /** 0.5.40: headlines traced into the pass report, and how much of one is shown. */
        const val SAMPLE_LINES = 2

        /** 0.5.41: how many channels the report names under `rows_feeds:`. */
        const val FEED_ROWS_SHOWN = 5
        const val SAMPLE_CHARS = 48

        /** 0.5.40: how long a translation row is kept before a pass drops it. */
        const val CACHE_RETENTION_DAYS = 30L
        const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    }
}

/**
 * 0.5.38: the last pass over the headlines, written as one short text. Every number here answers a
 * question the owner's report ("the headlines are not translated") raises: did the pass run at all
 * (`why`), what engine did it pick and which one answered (`picked`, `answered`), how many rows and
 * lines it saw, how many it sent, what the cache had already settled, what failed and why, and how
 * long it took. Nothing here is cut: the settings screen shows it whole.
 */
object TitlePassReportText {
    private val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)

    /** The one stamp shape: the queue line and a failure line carry the same one as a pass. */
    fun stampText(at: Long = System.currentTimeMillis()): String = stamp.format(java.util.Date(at))

    /**
     * 0.5.39: a pass that threw instead of finishing. Name, message and the first stack line, so a
     * pass that dies before its own summary still says what killed it.
     */
    fun failure(error: Throwable, at: Long = System.currentTimeMillis()): String {
        val first = error.stackTraceToString().lineSequence().firstOrNull()?.trim().orEmpty()
        val message = error.message.orEmpty().take(200).replace("\n", " ")

        return "title_pass " + stamp.format(java.util.Date(at)) + "  why=FAILED" +
            " error=" + (error::class.simpleName ?: "Throwable") +
            " message=" + message + "\nstack " + first
    }

    fun format(report: TitleTranslator.Report, at: Long = System.currentTimeMillis()): String {
        val first = buildString {
            append("title_pass ").append(stamp.format(java.util.Date(at)))
            report.outcome?.let { append("  why=").append(it.logWord) }
        }

        val engines = "picked=" + (report.pickedEngine ?: "?") +
            " answered=" + (report.engineTag ?: "?") +
            " target=" + (report.target ?: "?") +
            " mode=" + report.mode.ifBlank { "?" }

        val lines = "rows=" + report.rows +
            " examined=" + report.examined +
            " sent=" + report.sent +
            " titles=" + report.titles +
            " summaries=" + report.summaries

        val cache = "same_language=" + report.sameLanguage +
            " cached_same=" + report.cachedSame +
            " cached_unsupported=" + report.cachedUnsupported +
            " stale_same=" + report.staleSame +
            " skipped_by_alphabet=" + report.skippedByAlphabet +
            " undetected=" + report.sentUndetected

        val net = "requests=" + report.requests +
            " failed=" + report.failed +
            " error=" + (report.error?.name ?: "none") +
            " remaining=" + report.remaining +
            " stopped=" + (if (report.stoppedEarly) "deadline" else "no") +
            " untranslated=" + report.untranslated +
            " elapsed_ms=" + report.elapsedMillis

        val stages = "stages: sent=" + report.sent +
            " received=" + report.received +
            " parsed_ok=" + report.parsedOk +
            " unchanged=" + report.untranslated +
            " persisted_ok=" + report.persistedOk +
            " readback_ok=" + report.readbackOk +
            " ui_translated=" + report.uiTranslated

        val tail = listOfNotNull(
            report.rowsFeeds.takeIf { it.isNotBlank() },
            report.config.takeIf { it.isNotBlank() },
            report.buckets.takeIf { it.isNotBlank() },
            report.cache.takeIf { it.isNotBlank() },
        ) + report.samples

        return (listOf(first, engines, lines, cache, net, stages) + tail)
            .joinToString(separator = "\n")
    }
}


/**
 * 0.5.39: one pass over the headlines, run by the worker and by the settings button alike.
 *
 * The button exists because a pass that never reaches WorkManager and a pass that runs and finds
 * nothing look the same on the screen: this runner runs the very same [TitleTranslator] in the
 * screen own coroutine, writes the same `title_pass_report`, and the settings screen shows the
 * result at once. It also writes the report when the pass throws, which the worker used to answer
 * with `Result.retry()` and no line at all.
 */
class TitlePassRunner(
    private val appPreferences: AppPreferences,
    private val account: Account,
    private val engines: TranslationEngines,
    private val aiKeyStore: AiKeyStorage,
    private val languageDetector: LanguageDetector,
    private val isOnWifi: () -> Boolean,
) {
    suspend fun runAndReport(): TitleTranslator.Report? {
        val translator = TitleTranslator(
            source = AccountTitleSource(account),
            appPreferences = appPreferences,
            engines = engines,
            aiKeyStore = aiKeyStore,
            records = TranslationRecords(account.database),
            detectLanguage = { languageDetector.detect(it) },
            isOnWifi = isOnWifi,
        )

        return try {
            val report = translator.run()

            // 0.5.41: the pass report answers "откуда rows=300" itself — the whole unread set, the
            // list the owner was last on, and its first headline traced to what the list draws.
            val trace = try {
                TitlePassTrace.lines(
                    report = report,
                    account = account,
                    appPreferences = appPreferences,
                    engines = engines,
                    records = TranslationRecords(account.database),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                ""
            }

            val text = TitlePassReportText.format(report) + if (trace.isBlank()) "" else "\n" + trace

            writeReport(text)

            report
        } catch (e: CancellationException) {
            writeReport(TitlePassReportText.failure(e))
            throw e
        } catch (e: Exception) {
            writeReport(TitlePassReportText.failure(e))
            CapyLog.error("title_translation", e)
            null
        }
    }

    private fun writeReport(text: String) {
        try {
            appPreferences.titlePassReport.set(text)
        } catch (_: Throwable) {
            // The report is a diagnostic; it must never be the reason a pass fails.
        }
    }
}

/**
 * 0.5.41: the two lines the pass report was missing to answer "почему видимые заголовки не
 * переведены". The owner's list is a folder ("AI News", unread only), the pass walked the Articles
 * filter — two different sets of articles, and nothing in the report said so.
 *
 * `unread:` counts the three sets: what the Articles filter holds (`default`, main/important, the
 * set the pass used to walk), what a folder list can hold (every priority — the set the pass walks
 * now) and what the list the owner was last on holds. `folder_sample:` takes the first article of
 * that list and traces it the same way the pass traces its own rows: the headline, its cache key,
 * the row the engine's cache holds for it and the text the list picks through
 * `findByHashesAnyEngine`.
 */
object TitlePassTrace {
    suspend fun lines(
        report: TitleTranslator.Report,
        account: Account,
        appPreferences: AppPreferences,
        engines: TranslationEngines,
        records: TranslationRecords,
    ): String {
        val target = report.target

        if (target.isBlank()) return ""

        val option = engines.selectedOption(appPreferences.storedFeedEngine)
        val engineTag = engines.engineFor(option)?.engineTag ?: return ""

        val filter = try {
            appPreferences.filter.get()
        } catch (_: Throwable) {
            ArticleFilter.default()
        }

        val defaultIDs = runCatching {
            account.unreadArticleIDs(
                filter = ArticleFilter.default(),
                range = MarkRead.All,
                sortOrder = SortOrder.NEWEST_FIRST,
                query = null,
            )
        }.getOrDefault(emptyList())

        val allIDs = runCatching {
            account.unreadArticleIDs(
                filter = ArticleFilter.default(),
                range = MarkRead.All,
                sortOrder = SortOrder.NEWEST_FIRST,
                query = null,
                priority = FeedPriority.FEED,
            )
        }.getOrDefault(emptyList())

        val listIDs = runCatching {
            account.unreadArticleIDs(
                filter = filter,
                range = MarkRead.All,
                sortOrder = SortOrder.NEWEST_FIRST,
                query = null,
                priority = FeedPriority.FEED,
            )
        }.getOrDefault(emptyList())

        val unread = "unread: articles_default(main,important)=" + defaultIDs.size +
            " all_priorities=" + allIDs.size +
            " list(" + filterName(filter) + ")=" + listIDs.size

        val firstID = listIDs.firstOrNull() ?: return unread + "\nfolder_sample: none"

        val article = account.findArticle(articleID = firstID)
            ?: return unread + "\nfolder_sample: article_id=" + firstID + " found=false"

        val title = article.title.trim()
        val summary = article.summary?.trim().orEmpty()
        val hash = fragmentHash(title)

        val own = records.findSegments(
            sourceHashes = listOf(hash),
            targetLanguage = target,
            engine = engineTag,
        )[hash]

        val list = records.findByHashesAnyEngine(
            sourceHashes = listOf(hash),
            targetLanguage = target,
            preferredEngine = option.id,
        )[hash]

        val feed = runCatching { account.feeds.first().firstOrNull { it.id == article.feedID } }.getOrNull()

        return unread + "\n" +
            "folder_sample: filter=" + filterName(filter) +
            " article_id=" + firstID +
            " feed=\"" + (feed?.title.orEmpty()) + "\"[" + (feed?.priority?.value ?: "null") + "]" +
            " title_raw=\"" + short(title) + "\"" +
            " len=" + title.length +
            " hash_write=" + hash.take(8) +
            " engine_at_write=" + engineTag +
            " engine_out=" + when {
                own == null -> "none"
                else -> "\"" + short(own.translatedHTML) + "\"(" + own.status.name + ")"
            } +
            " list_hit=" + (list != null) +
            " list_text=" + (list?.let { "\"" + short(it) + "\"" } ?: "none") +
            " summary_len=" + summary.length
    }

    private fun filterName(filter: ArticleFilter): String = when (filter) {
        is ArticleFilter.Articles -> "articles/" + filter.articleStatus.name
        is ArticleFilter.Feeds -> "feed/" + filter.feedID + "/" + filter.feedStatus.name
        is ArticleFilter.Folders -> "folder/\"" + filter.folderTitle + "\"/" + filter.folderStatus.name
        is ArticleFilter.SavedSearches -> "saved/" + filter.savedSearchID + "/" + filter.savedSearchStatus.name
        is ArticleFilter.Today -> "today/" + filter.todayStatus.name
    }

    private fun short(text: String): String =
        text.replace("\n", " ").take(TitleTranslator.SAMPLE_CHARS)
}
