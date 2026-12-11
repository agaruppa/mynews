package com.capyreader.app.maintenance

import com.jocmp.capy.logging.CapyLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * One maintenance pass. Everything is bounded and ordered from the cheapest, most disposable bytes
 * to the most expensive:
 *
 * 1. Coil's image cache — no way to list entries in this Coil version, so it is cleared whole and
 *    rebuilt on demand;
 * 2. the translation cache older than 30 days, never for starred articles;
 * 3. read, unstarred articles older than the retention window — the text of starred or unread
 *    articles is never touched, and `content_html` is never blanked (owner decision, 20.11);
 * 4. `PRAGMA optimize` after every cleanup;
 * 5. `VACUUM` only when the user asked for it from the panel.
 *
 * Nothing happens while the database and the caches fit under the limit, and nothing at all happens
 * when the limit is 0 (0 = no limit, per the spec).
 */
class MaintenanceRun(
    private val preferences: MaintenancePreferences,
    private val storageUsage: suspend () -> StorageUsage,
    private val clearImages: () -> Unit,
    private val deleteOldTranslations: suspend (before: Long) -> Long,
    private val deleteOldArticles: suspend (beforeSeconds: Long) -> Long,
    private val deleteOldestReadArticles: suspend (beforeSeconds: Long, batchSize: Long) -> Long =
        { _, _ -> 0L },
    private val pragmaOptimize: suspend () -> Unit,
    private val vacuum: suspend () -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    /** Current footprint, for the maintenance panel. */
    suspend fun usage(): StorageUsage = storageUsage()

    suspend fun run(force: Boolean = false): MaintenanceResult = withContext(Dispatchers.IO) {
        if (!force && !isDue()) {
            CapyLog.debug("maintenance:skip", mapOf("reason" to "ran_within_the_hour"))
            return@withContext MaintenanceResult.Skipped
        }

        val before = storageUsage()
        val limit = preferences.storageLimitBytes()
        val retentionDays = preferences.articleRetentionDays().toLong()

        // 0 MB means "no limit": the run only measures, it never deletes on size.
        val overLimit = limit > 0 && before.totalBytes > limit

        if (!overLimit && !force) {
            CapyLog.info(
                "maintenance:enough_space",
                mapOf(
                    "total_bytes" to before.totalBytes,
                    "limit_bytes" to limit,
                )
            )

            return@withContext MaintenanceResult.Skipped
        }

        CapyLog.info(
            "maintenance:start",
            mapOf(
                "total_bytes" to before.totalBytes,
                "limit_bytes" to limit,
                "force" to force,
            )
        )

        // 1. Old images.
        clearImages()

        // 2. Translation cache of everything that is not starred.
        val translationCutoff = now() / 1000 - TRANSLATION_RETENTION_DAYS * SECONDS_PER_DAY
        val translationsDeleted = deleteOldTranslations(translationCutoff).coerceAtLeast(0)

        // 3. Old read, unstarred articles. Their text is deleted with the row, never blanked.
        var articlesDeleted = 0L
        var trimmedArticles = 0L

        if (retentionDays > 0) {
            val cutoff = now() / 1000 - retentionDays * SECONDS_PER_DAY

            CapyLog.debug("maintenance:articles", mapOf("cutoff" to cutoff.toString()))
            articlesDeleted = deleteOldArticles(cutoff)

            // 3b. The date window was not enough: the owner's second half of the decision keeps
            // deleting the oldest read, unstarred articles beyond it, batch by batch, until the
            // footprint fits or there is nothing left to drop. Starred and unread stay untouched.
            trimmedArticles = trimToLimit(cutoff = cutoff, limit = limit)
        }

        articlesDeleted += trimmedArticles

        // 4. Planner statistics for the date-window queries.
        pragmaOptimize()

        var after = storageUsage()

        // 5. VACUUM only on an explicit request.
        var vacuumed = false

        if (force) {
            vacuum()
            vacuumed = true
            after = storageUsage()
        }

        val freed = (before.totalBytes - after.totalBytes).coerceAtLeast(0)

        preferences.setLastRunAt(now())
        preferences.setLastFreedBytes(freed)

        CapyLog.info(
            "maintenance:done",
            mapOf(
                "translations_deleted" to translationsDeleted,
                "articles_deleted" to articlesDeleted,
                "freed_bytes" to freed,
                "vacuumed" to vacuumed,
            )
        )

        MaintenanceResult(
            ran = true,
            imagesCleared = true,
            translationsDeleted = translationsDeleted,
            articlesDeleted = articlesDeleted,
            trimmedArticles = trimmedArticles,
            freedBytes = freed,
            vacuumed = vacuumed,
        )
    }

    /**
     * The panel's "compact database": no deletion, only `PRAGMA optimize` and `VACUUM`, then the
     * freed bytes for the panel.
     */
    suspend fun compact(): MaintenanceResult = withContext(Dispatchers.IO) {
        val before = storageUsage()

        pragmaOptimize()
        vacuum()

        val after = storageUsage()
        val freed = (before.totalBytes - after.totalBytes).coerceAtLeast(0)

        preferences.setLastRunAt(now())
        preferences.setLastFreedBytes(freed)

        CapyLog.info(
            "maintenance:vacuum",
            mapOf(
                "before_bytes" to before.databaseBytes,
                "after_bytes" to after.databaseBytes,
                "freed_bytes" to freed,
            )
        )

        MaintenanceResult(ran = true, freedBytes = freed, vacuumed = true)
    }

    /**
     * Deletes the oldest read, unstarred articles older than [cutoff] in batches until the total
     * footprint drops below [limit] or a batch comes back empty (nothing suitable left). Each
     * batch is followed by a measurement, so a small overshoot costs one batch rather than the
     * whole backlog. Bounded by [MAX_TRIM_BATCHES] so a slow provider cannot hold the run for long.
     */
    private suspend fun trimToLimit(cutoff: Long, limit: Long): Long {
        if (limit <= 0) {
            return 0
        }

        var measured = storageUsage()
        var deletedTotal = 0L
        var batches = 0

        while (measured.totalBytes > limit && batches < MAX_TRIM_BATCHES) {
            val deleted = deleteOldestReadArticles(cutoff, TRIM_BATCH_SIZE)

            if (deleted <= 0) {
                break
            }

            deletedTotal += deleted
            batches += 1
            measured = storageUsage()
        }

        if (deletedTotal > 0) {
            CapyLog.info(
                "maintenance:trim",
                mapOf(
                    "articles_deleted" to deletedTotal.toString(),
                    "batches" to batches.toString(),
                    "total_bytes" to measured.totalBytes.toString(),
                    "limit_bytes" to limit.toString(),
                )
            )
        }

        return deletedTotal
    }

    /** At most once an hour, so a worker that fires more often does not thrash the database. */    fun isDue(): Boolean {
        val last = preferences.lastRunAt()

        if (last <= 0) {
            return true
        }

        return now() - last >= INTERVAL_MILLIS
    }

    companion object {
        const val INTERVAL_MILLIS = 60L * 60L * 1000L
        const val TRANSLATION_RETENTION_DAYS = 30L
        const val TRIM_BATCH_SIZE = 200L
        const val MAX_TRIM_BATCHES = 100
        private const val SECONDS_PER_DAY = 24L * 60L * 60L
    }
}
