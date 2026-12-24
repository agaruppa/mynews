package com.capyreader.app.diag

import android.content.Context
import android.os.Environment
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.capyreader.app.BuildConfig
import com.capyreader.app.common.FileLogging
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.translation.TranslationEngines
import com.google.common.util.concurrent.ListenableFuture
import com.jocmp.capy.Account
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.TranslationBudget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * M13: one file a day that says what the app had, without anyone opening anything.
 *
 * `filesDir/diag/snapshot-<yyyyMMdd>.json` and the same content in `filesDir/diag/latest.json`. The
 * numbers are the ones the lists and the badges show, read through the `Account` queries they use:
 * [SnapshotFeed.visible] counts a feed's list (the per-feed daily quota applied), [SnapshotFeed.total]
 * the same list with the quota ignored, [SnapshotFeed.hiddenByQuota] what the quota keeps out, and
 * [SnapshotFeed.unread] the unread badge's rule.
 *
 * Beyond the counts, the snapshot carries what answers "is it alive?" without a cable: the
 * [DailySnapshot.work] states of the app's WorkManager jobs, the [DailySnapshot.recentEvents] tail of
 * the journal file, and, for the feeds that have a quota, the first titles the list shows
 * ([SnapshotFeed.visibleTitles]) next to the first one the quota hides
 * ([SnapshotFeed.firstHiddenTitle]), with [DailySnapshot.quotaTotals] summing the visible per channel.
 *
 * The worker never fails: a snapshot that cannot be taken (no account yet, a closed database) is
 * logged and reported as success, so WorkManager keeps its daily slot. Every added block has its own
 * `try`/`catch` for the same reason: a block that cannot be read leaves its field empty, it never
 * costs the snapshot.
 */
class DailySnapshotWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    private val account by inject<Account>()
    private val appPreferences by inject<AppPreferences>()
    private val engines by inject<TranslationEngines>()
    private val budget by inject<TranslationBudget>()

    override suspend fun doWork(): Result {
        CapyLog.info("daily_snapshot:start")

        return try {
            val snapshot = takeSnapshot()

            withContext(Dispatchers.IO) { writeSnapshot(snapshot) }

            CapyLog.info(
                "daily_snapshot",
                mapOf(
                    "feeds" to snapshot.feeds.size,
                    "segments" to snapshot.translation.cachedSegments,
                    "articles" to snapshot.translation.cachedArticles,
                )
            )

            Result.success()
        } catch (e: Throwable) {
            CapyLog.error("daily_snapshot", e)
            Result.success()
        }
    }

    private suspend fun takeSnapshot(): DailySnapshot {
        val now = Instant.now()
        val feeds = account.feeds.first()
        val listed = account.countAll(ArticleStatus.ALL).first()
        val all = account.countAll(ArticleStatus.ALL, ignoreQuota = true).first()
        val unread = account.countAll(ArticleStatus.UNREAD).first()
        val records = TranslationRecords(account.database)
        val refreshedAt = account.preferences.lastRefreshedAt.get()

        return DailySnapshot(
            takenAt = TIMESTAMP.format(now),
            version = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            feeds = feeds.map { feed ->
                val quota = feed.dailyQuota
                val listedCount = listed[feed.id] ?: 0L
                val visibility = if (quota > 0) {
                    visibilityOf(feedID = feed.id, visible = listedCount)
                } else {
                    FeedVisibility()
                }

                SnapshotFeed(
                    id = feed.id,
                    title = feed.title,
                    quota = quota,
                    visible = listedCount,
                    total = all[feed.id] ?: 0L,
                    hiddenByQuota = account.countQuotaHidden(
                        ArticleFilter.Feeds(
                            feedID = feed.id,
                            folderTitle = feed.folderName,
                            feedStatus = ArticleStatus.ALL,
                        )
                    ).first(),
                    unread = unread[feed.id] ?: 0L,
                    visibleTitles = visibility.visibleTitles,
                    firstHiddenTitle = visibility.firstHiddenTitle,
                    articleCount = if (quota > 0) all[feed.id] ?: 0L else 0L,
                )
            },
            translation = SnapshotTranslation(
                engine = engines.selectedOption(appPreferences.storedFeedEngine).id,
                whenTranslation = appPreferences.translationWhen.get().id,
                // The stored code as it is: an empty string means "not picked", and the snapshot
                // must not pretend the system language was chosen.
                target = appPreferences.translationTargetLanguage.get(),
                cachedSegments = records.countAll(),
                cachedArticles = records.countArticles(),
                requestsToday = budget.consumed(),
            ),
            // The app keeps no server-side quota day: this is the UTC day the feeds were last
            // refreshed, next to the local day the ranks were recomputed for.
            quotaDayServer = if (refreshedAt > 0L) {
                DAY.format(Instant.ofEpochSecond(refreshedAt).atZone(ZoneOffset.UTC))
            } else {
                ""
            },
            quotaDayLocal = appPreferences.quotaComputedDay.get(),
            lastRefreshAt = if (refreshedAt > 0L) TIMESTAMP.format(Instant.ofEpochSecond(refreshedAt)) else "",
            quotaTotals = feeds
                .filter { it.dailyQuota > 0 }
                .associate { it.id to (listed[it.id] ?: 0L) },
            work = workStates(),
            recentEvents = recentEvents(),
        )
    }

    /**
     * What the feed's list shows in the "All" state with the quota applied, in list order
     * (newest first, the order `articlesByFeed` returns), and the first title the quota hides.
     *
     * Both come from the `articlesByFeed` queries the list itself uses: the visible titles are the
     * first [VISIBLE_TITLES_LIMIT] rows with the quota on, and the first hidden title is the row just
     * past `visible` with the quota off — the quota only removes rows from that order, so the hidden
     * article is the first one after the prefix the quota keeps.
     */
    private suspend fun visibilityOf(feedID: String, visible: Long): FeedVisibility =
        withContext(Dispatchers.IO) {
            try {
                val articles = ArticleRecords(account.database).byFeed

                val visibleTitles = articles.all(
                    feedIDs = listOf(feedID),
                    status = ArticleStatus.ALL,
                    query = null,
                    since = OffsetDateTime.now(),
                    limit = VISIBLE_TITLES_LIMIT,
                    sortOrder = SortOrder.NEWEST_FIRST,
                    offset = 0L,
                    priority = FeedPriority.FEED,
                    ignoreQuota = false,
                ).executeAsList().map { it.title }

                val firstHiddenTitle = articles.all(
                    feedIDs = listOf(feedID),
                    status = ArticleStatus.ALL,
                    query = null,
                    since = OffsetDateTime.now(),
                    limit = 1L,
                    sortOrder = SortOrder.NEWEST_FIRST,
                    offset = visible,
                    priority = FeedPriority.FEED,
                    ignoreQuota = true,
                ).executeAsList().firstOrNull()?.title

                FeedVisibility(
                    visibleTitles = visibleTitles,
                    firstHiddenTitle = firstHiddenTitle,
                )
            } catch (e: Throwable) {
                CapyLog.warn(
                    "daily_snapshot_visibility",
                    mapOf("feed" to feedID, "error" to describe(e)),
                )

                FeedVisibility()
            }
        }

    /**
     * `name → state` for every work the app has registered, e.g. `daily_snapshot → ENQUEUED`.
     *
     * WorkManager keeps a record per enqueue, so a name that was enqueued more than once lists its
     * states comma-separated, in the order the records come back.
     */
    private suspend fun workStates(): Map<String, String> = withContext(Dispatchers.IO) {
        try {
            val workManager = WorkManager.getInstance(applicationContext)

            val byTag = queryWork { workManager.getWorkInfosByTag(TAGLESS_TAG) }.orEmpty()

            // The tag search is the cheap one but empty on some setups; the app registers its works
            // by unique name, so asking for those names is the fallback that always answers.
            val infos = if (byTag.isEmpty()) {
                KNOWN_WORK_NAMES.flatMap { name ->
                    queryWork { workManager.getWorkInfosForUniqueWork(name) }.orEmpty()
                }
            } else {
                byTag
            }

            infos
                .groupBy { workName(it) }
                .mapValues { (_, records) -> records.joinToString(",") { it.state.name } }
        } catch (e: Throwable) {
            CapyLog.warn("daily_snapshot_work", mapOf("error" to describe(e)))

            emptyMap()
        }
    }

    private fun queryWork(call: () -> ListenableFuture<List<WorkInfo>>): List<WorkInfo>? = try {
        call().get(WORK_QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    } catch (e: Throwable) {
        CapyLog.warn("daily_snapshot_work_query", mapOf("error" to describe(e)))

        null
    }

    /**
     * The name a record is reported under: the unique-work name it was enqueued with. WorkManager
     * also tags a request with its worker class, so a dotted tag is skipped; a record with no plain
     * tag falls back to its first tag, and then to its id.
     */
    private fun workName(info: WorkInfo): String =
        info.tags.firstOrNull { !it.contains('.') } ?: info.tags.firstOrNull() ?: info.id.toString()

    /**
     * The tail of the journal: the rotated `capy.log.1` first, then the live `capy.log`, cut to the
     * last [RECENT_EVENTS_LIMIT] lines of [EVENT_LINE_LIMIT] characters each.
     */
    private suspend fun recentEvents(): List<String> = withContext(Dispatchers.IO) {
        try {
            val directory = File(applicationContext.filesDir, FileLogging.DIRECTORY)
            val files = listOf(
                File(directory, "${FileLogging.FILE_NAME}.1"),
                File(directory, FileLogging.FILE_NAME),
            ).filter { it.isFile }

            val lines = files.flatMap { file -> file.useLines { it.toList() } }

            lines.takeLast(RECENT_EVENTS_LIMIT).map { it.trim().take(EVENT_LINE_LIMIT) }
        } catch (e: Throwable) {
            CapyLog.warn("daily_snapshot_events", mapOf("error" to describe(e)))

            emptyList()
        }
    }

    private fun describe(e: Throwable): String = e.message ?: e.javaClass.simpleName

    private fun writeSnapshot(snapshot: DailySnapshot) {
        val text = DailySnapshot.encode(snapshot)

        writeTo(directory = File(applicationContext.filesDir, SNAPSHOT_DIRECTORY), text = text)

        // 0.5.7: the same two files under `Android/data/<package>/files/diag`, which a plain
        // `adb shell` can read on a release build (`run-as` refuses a non-debuggable app). No
        // external storage means no readable copy, and the private one has already been written.
        applicationContext.getExternalFilesDir(null)?.let { external ->
            writeTo(directory = File(external, SNAPSHOT_DIRECTORY), text = text, external = true)
        }

        exportForReading(snapshot = snapshot)
    }

    /**
     * 0.5.7: the same numbers as a short plain-text file a person can open from a file manager,
     * in `Download/MyNews` on the shared storage, plus the journal's tail next to it.
     *
     * Best effort by design: with `targetSdk 36` a direct `File` write into `Download` is refused
     * unless the app goes through MediaStore, and it may equally fail with no external storage or
     * a full one. A refusal costs the copy, never the snapshot — it is logged as
     * `export stage=download` and the pass carries on.
     */
    private fun exportForReading(snapshot: DailySnapshot) {
        try {
            val directory = File(Environment.getExternalStorageDirectory(), EXPORT_DIRECTORY)

            directory.mkdirs()

            File(directory, SUMMARY_FILE_NAME).writeText(summary(snapshot))
            File(directory, JOURNAL_TAIL_FILE_NAME).writeText(journalTail())
        } catch (e: Throwable) {
            CapyLog.warn("export", mapOf("stage" to "download", "error" to describe(e)))
        }
    }

    /**
     * The summary: a header (version, when the snapshot was taken, the two quota days), one row
     * per feed with a quota — `feed | quota | total | visible | shows N of M | unread` — then the
     * translation cache counters and the work states. Flat text, no json: a file to read, not to
     * parse. At most [SUMMARY_FEEDS_LIMIT] feeds, so the file stays around thirty lines.
     */
    private fun summary(snapshot: DailySnapshot): String = buildString {
        appendLine("My News ${snapshot.version} (${snapshot.versionCode})")
        appendLine("snapshot taken: ${snapshot.takenAt}")
        appendLine("quota day: local ${snapshot.quotaDayLocal.ifBlank { "-" }}, server ${snapshot.quotaDayServer.ifBlank { "-" }}")
        appendLine("last refresh: ${snapshot.lastRefreshAt.ifBlank { "-" }}")
        appendLine("feeds: ${snapshot.feeds.size}")
        appendLine("feed | quota | total | visible | shows N of M | unread")

        val quotaFeeds = snapshot.feeds.filter { it.quota > 0 }

        quotaFeeds.take(SUMMARY_FEEDS_LIMIT).forEach { feed ->
            val listed = feed.visible + feed.hiddenByQuota

            appendLine(
                "${feed.title} | ${feed.quota} | ${feed.total} | ${feed.visible} | " +
                    "shows ${feed.visible} of $listed | ${feed.unread}"
            )
        }

        if (quotaFeeds.size > SUMMARY_FEEDS_LIMIT) {
            appendLine("... and ${quotaFeeds.size - SUMMARY_FEEDS_LIMIT} more feeds with a quota")
        }

        appendLine()
        appendLine(
            "translation: engine ${snapshot.translation.engine}, target ${snapshot.translation.target}, " +
                "segments ${snapshot.translation.cachedSegments}, " +
                "articles ${snapshot.translation.cachedArticles}, " +
                "requests today ${snapshot.translation.requestsToday}"
        )
        appendLine("work:")

        snapshot.work.forEach { (name, state) -> appendLine("  $name: $state") }

        appendLine()
        appendLine("journal tail: $JOURNAL_TAIL_FILE_NAME ($JOURNAL_TAIL_LINES lines)")
    }

    /**
     * The last [JOURNAL_TAIL_LINES] lines of the private journal — the rotated `capy.log.1` first,
     * then the live `capy.log` — for the copy next to the summary. The private file is the truth:
     * the readable copies are only read if this one is gone.
     */
    private fun journalTail(): String {
        val directory = File(applicationContext.filesDir, FileLogging.DIRECTORY)
        val lines = listOf(
            File(directory, "${FileLogging.FILE_NAME}.1"),
            File(directory, FileLogging.FILE_NAME),
        )
            .filter { it.isFile }
            .flatMap { file -> file.useLines { it.toList() } }
            .takeLast(JOURNAL_TAIL_LINES)

        return if (lines.isEmpty()) "" else lines.joinToString(separator = "\n", postfix = "\n")
    }

    /** What one feed's list shows under its quota; empty for the feeds without one. */
    private data class FeedVisibility(
        val visibleTitles: List<String> = emptyList(),
        val firstHiddenTitle: String? = null,
    )

    companion object {
        const val WORK_NAME = "daily_snapshot"

        /** The launch-time snapshot: "one now" so a fresh install does not wait a day. */
        private const val ONCE_WORK_NAME = "daily_snapshot_once"

        const val SNAPSHOT_DIRECTORY = "diag"
        const val LATEST_FILE_NAME = "latest.json"

        /** Where the readable copies go: `<shared storage>/Download/MyNews`. */
        const val EXPORT_DIRECTORY = "Download/MyNews"
        const val SUMMARY_FILE_NAME = "mynews-latest.txt"
        const val JOURNAL_TAIL_FILE_NAME = "mynews-capy-tail.txt"

        /** How much of the journal the exported tail keeps, and how many feeds the summary lists. */
        private const val JOURNAL_TAIL_LINES = 300
        private const val SUMMARY_FEEDS_LIMIT = 12

        /** How many titles of a feed's list the snapshot keeps: enough to see the top, not a dump. */
        private const val VISIBLE_TITLES_LIMIT = 10L

        private const val RECENT_EVENTS_LIMIT = 100
        private const val EVENT_LINE_LIMIT = 300

        /** An empty tag: the untagged query WorkManager answers with everything it has, or nothing. */
        private const val TAGLESS_TAG = ""

        private const val WORK_QUERY_TIMEOUT_SECONDS = 5L

        /** The unique-work names the app registers, used when the tag search comes back empty. */
        private val KNOWN_WORK_NAMES = listOf(
            WORK_NAME,
            ONCE_WORK_NAME,
            "refresh_feeds",
            "refresher",
            "background_translation",
            "breaking_news",
            "maintenance",
            "maintenance-force",
        )

        /** `snapshot-20261122.json`; the day is the device's local date, as the quota day is. */
        fun snapshotFileName(date: LocalDate): String = "snapshot-${DAY_COMPACT.format(date)}.json"

        /**
         * A snapshot's two files — [snapshotFileName] and [LATEST_FILE_NAME] — into [directory],
         * created when missing. Called once per directory: `filesDir/diag` first, then
         * `getExternalFilesDir(null)/diag` when the device has one.
         *
         * Never throws: a directory that cannot be written (a plain file in its place, a full disk)
         * is logged and the pass goes on to the other directory, so one unwritable place costs one
         * copy and never the snapshot. `internal` rather than `private` only so a unit test can ask
         * for a second directory without a device; it is the single writer of these files.
         */
        internal fun writeTo(
            directory: File,
            text: String,
            date: LocalDate = LocalDate.now(),
            external: Boolean = false,
        ) {
            try {
                directory.mkdirs()

                File(directory, snapshotFileName(date)).writeText(text)
                File(directory, LATEST_FILE_NAME).writeText(text)
            } catch (e: Throwable) {
                CapyLog.warn(
                    "daily_snapshot",
                    mapOf(
                        (if (external) "external" else "files") to directory.absolutePath,
                        "error" to (e.message ?: e.javaClass.simpleName),
                    ),
                )
            }
        }

        /**
         * Schedules the daily pass and asks for one snapshot right away. No network and no battery
         * constraint: a snapshot is a set of local database counts and has to be taken offline too.
         */
        fun schedule(context: Context) {
            val workManager = WorkManager.getInstance(context)

            val daily = PeriodicWorkRequestBuilder<DailySnapshotWorker>(24, TimeUnit.HOURS)
                .build()

            workManager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                daily,
            )

            val once = OneTimeWorkRequestBuilder<DailySnapshotWorker>()
                .build()

            // REPLACE, not KEEP: a one-off that once hung in ENQUEUED would otherwise swallow every
            // later launch's snapshot for good. The name stays, so one snapshot per launch at most.
            workManager.enqueueUniqueWork(ONCE_WORK_NAME, ExistingWorkPolicy.REPLACE, once)
        }

        private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter
            .ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneOffset.UTC)

        private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private val DAY_COMPACT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
    }
}

@Serializable
data class SnapshotFeed(
    val id: String,
    val title: String,
    val quota: Int,
    val visible: Long,
    val total: Long,
    val hiddenByQuota: Long,
    val unread: Long,
    /** Up to ten titles of the feed's list in the "All" state with the quota applied, newest first. */
    val visibleTitles: List<String> = emptyList(),
    /** The first title the quota keeps out of that list, when there is one. */
    val firstHiddenTitle: String? = null,
    /** Every article the feed has, quota and status ignored; filled for the feeds with a quota. */
    val articleCount: Long = 0L,
)

@Serializable
data class SnapshotTranslation(
    val engine: String,
    @SerialName("when") val whenTranslation: String,
    val target: String,
    val cachedSegments: Long,
    val cachedArticles: Long,
    val requestsToday: Int,
)

@Serializable
data class DailySnapshot(
    val takenAt: String,
    val version: String,
    val versionCode: Int,
    val feeds: List<SnapshotFeed>,
    val translation: SnapshotTranslation,
    val quotaDayServer: String,
    val quotaDayLocal: String,
    val lastRefreshAt: String,
    /** `unique work name → WorkManager state`, comma-separated when a name has several records. */
    val work: Map<String, String> = emptyMap(),
    /** The last lines of `filesDir/diag/capy.log` (then `capy.log.1`), newest last. */
    val recentEvents: List<String> = emptyList(),
    /** Feed id → the number of articles its list shows, for the feeds that have a quota. */
    val quotaTotals: Map<String, Long> = emptyMap(),
) {
    companion object {
        // encodeDefaults so the newer keys are in the file even when they came back empty: a
        // snapshot that omits them reads as "not collected" instead of "nothing to report".
        private val json = Json {
            prettyPrint = true
            encodeDefaults = true
        }

        /** Reads a snapshot back; a file written before a field existed gets that field's default. */
        private val reader = Json { ignoreUnknownKeys = true }

        fun encode(snapshot: DailySnapshot): String = json.encodeToString(serializer(), snapshot)

        fun decode(text: String): DailySnapshot = reader.decodeFromString(serializer(), text)
    }
}
