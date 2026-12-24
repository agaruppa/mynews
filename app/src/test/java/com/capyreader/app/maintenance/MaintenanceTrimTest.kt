package com.capyreader.app.maintenance

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The second half of the storage decision (owner, 20.11): when the retention window alone does not
 * bring the database under the limit, the oldest read, unstarred articles beyond it are deleted in
 * batches until the footprint fits — and the loop stops as soon as there is nothing left to drop.
 *
 * The starred/unread protection lives in the SQL (`deleteOldestReadArticles` in `articles.sq`) and
 * is covered by `DeleteOldestReadArticlesTest` in `:capy`; here the collaborator is a stub.
 */
class MaintenanceTrimTest {
    private var usageBytes = 0L
    private var deletedArticles = 0L
    private var retainedArticlesLeft = 0L
    private val trims = mutableListOf<Long>()

    private val preferences = object : MaintenancePreferences {
        override fun storageLimitBytes() = LIMIT

        override fun articleRetentionDays() = RETENTION_DAYS

        override fun lastRunAt() = 0L

        override fun setLastRunAt(at: Long) = Unit

        override fun lastFreedBytes() = 0L

        override fun setLastFreedBytes(bytes: Long) = Unit
    }

    private fun run(now: Long = NOW) = MaintenanceRun(
        preferences = preferences,
        storageUsage = { StorageUsage(databaseBytes = usageBytes) },
        clearImages = {},
        deleteOldTranslations = { 0 },
        deleteOldArticles = { deletedArticles },
        deleteOldestReadArticles = { before, batchSize ->
            trims.add(batchSize)
            assertTrue("trim cutoff is in the past", before < NOW / 1000)
            assertEquals(MaintenanceRun.TRIM_BATCH_SIZE, batchSize)

            val deleted = minOf(batchSize, retainedArticlesLeft)

            if (deleted > 0) {
                retainedArticlesLeft -= deleted
                // Every batch frees a tenth of the overshoot, so the loop needs several rounds.
                usageBytes -= OVERSHOOT / 4
            }

            deleted
        },
        pragmaOptimize = {},
        vacuum = {},
        now = { now },
    )

    @Test
    fun overTheLimitArticlesAreTrimmedUntilTheDatabaseFits() = runTest {
        usageBytes = LIMIT + OVERSHOOT
        retainedArticlesLeft = 1_000

        val result = run().run()

        assertTrue("the loop ran", trims.isNotEmpty())
        assertTrue("stopped under the limit", usageBytes <= LIMIT)
        assertEquals(1_000L - retainedArticlesLeft, result.trimmedArticles)
        assertTrue("trimmed articles are reported", result.trimmedArticles > 0)
    }

    @Test
    fun theTrimStopsWhenThereIsNothingLeftToDelete() = runTest {
        usageBytes = LIMIT + OVERSHOOT
        retainedArticlesLeft = 0

        val result = run().run()

        assertEquals("one probing batch only", 1, trims.size)
        assertEquals(0L, result.trimmedArticles)
    }

    @Test
    fun noTrimIsAttemptedWhileTheDatabaseFits() = runTest {
        usageBytes = LIMIT / 2
        retainedArticlesLeft = 1_000

        run().run()

        assertEquals(emptyList<Long>(), trims)
    }

    @Test
    fun noTrimWithoutARetentionWindow() = runTest {
        usageBytes = LIMIT + OVERSHOOT
        retainedArticlesLeft = 1_000

        val base = preferences
        val noRetention = object : MaintenancePreferences by base {
            override fun articleRetentionDays() = 0
        }

        MaintenanceRun(
            preferences = noRetention,
            storageUsage = { StorageUsage(databaseBytes = usageBytes) },
            clearImages = {},
            deleteOldTranslations = { 0 },
            deleteOldArticles = { 0 },
            deleteOldestReadArticles = { _, _ ->
                trims.add(1)
                0
            },
            pragmaOptimize = {},
            vacuum = {},
            now = { NOW },
        ).run()

        assertEquals(emptyList<Long>(), trims)
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val LIMIT = 500L * 1024L * 1024L
        const val OVERSHOOT = 200L * 1024L * 1024L
        const val RETENTION_DAYS = 60
    }
}
