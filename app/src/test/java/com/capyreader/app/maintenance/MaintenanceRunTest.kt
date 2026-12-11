package com.capyreader.app.maintenance

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pass is driven through its collaborators, so the order of the steps and the guards around
 * them can be checked without a database: the starred/unread protection lives in the SQL the
 * collaborators run, and is covered by the capy tests.
 */
class MaintenanceRunTest {
    private val steps = mutableListOf<String>()
    private var usageBytes = 0L
    private var deletedArticles = 0L
    private var deletedTranslations = 0L

    private var lastRunAt = 0L
    private var lastFreedBytes = 0L
    private var storageLimitMB = 500
    private var retentionDays = 60

    private val preferences = object : MaintenancePreferences {
        override fun storageLimitBytes() = storageLimitMB.toLong() * 1024L * 1024L

        override fun articleRetentionDays() = retentionDays

        override fun lastRunAt() = lastRunAt

        override fun setLastRunAt(at: Long) {
            lastRunAt = at
        }

        override fun lastFreedBytes() = lastFreedBytes

        override fun setLastFreedBytes(bytes: Long) {
            lastFreedBytes = bytes
        }
    }

    private fun run(now: Long = NOW) = MaintenanceRun(
        preferences = preferences,
        storageUsage = { StorageUsage(databaseBytes = usageBytes) },
        clearImages = { steps.add(IMAGES) },
        deleteOldTranslations = { before ->
            steps.add(TRANSLATIONS)
            assertTrue("translations cutoff is in the past", before < NOW / 1000)
            deletedTranslations
        },
        deleteOldArticles = { before ->
            steps.add(ARTICLES)
            assertTrue("articles cutoff is in the past", before < NOW / 1000)
            deletedArticles
        },
        pragmaOptimize = { steps.add(OPTIMIZE) },
        vacuum = { steps.add(VACUUM) },
        now = { now },
    )

    @Test
    fun deleteOrderIsImagesThenTranslationsThenArticles() = runTest {
        usageBytes = overLimit()

        val result = run().run()

        assertTrue(result.ran)
        assertEquals(
            listOf(IMAGES, TRANSLATIONS, ARTICLES, OPTIMIZE),
            steps,
        )
    }

    @Test
    fun nothingIsDeletedWhileTheDatabaseFits() = runTest {
        usageBytes = 10L * MEGABYTE

        val result = run().run()

        assertFalse(result.ran)
        assertEquals(emptyList<String>(), steps)
        assertEquals(0L, lastRunAt)
    }

    @Test
    fun aZeroLimitMeansNoLimitAndDeletesNothing() = runTest {
        storageLimitMB = 0
        usageBytes = 900L * MEGABYTE

        val result = run().run()

        assertFalse(result.ran)
        assertEquals(emptyList<String>(), steps)
    }

    @Test
    fun vacuumRunsOnlyOnAnExplicitRequest() = runTest {
        usageBytes = overLimit()

        run().run()
        assertFalse(steps.contains(VACUUM))

        steps.clear()
        val result = run().run(force = true)

        assertTrue(result.vacuumed)
        assertEquals(VACUUM, steps.last())
    }

    @Test
    fun theSecondPassWithinTheHourIsSkipped() = runTest {
        usageBytes = overLimit()

        assertTrue(run().run().ran)
        assertEquals(NOW, lastRunAt)

        steps.clear()
        val second = run(now = NOW + 59L * 60L * 1000L).run()

        assertFalse(second.ran)
        assertEquals(emptyList<String>(), steps)
    }

    @Test
    fun theNextPassAfterAnHourRuns() = runTest {
        usageBytes = overLimit()

        run().run()

        val later = run(now = NOW + 61L * 60L * 1000L).run()

        assertTrue(later.ran)
    }

    @Test
    fun freedBytesComeFromTheMeasurementAfterThePass() = runTest {
        usageBytes = overLimit()
        deletedArticles = 0

        val result = MaintenanceRun(
            preferences = preferences,
            storageUsage = {
                val bytes = usageBytes
                usageBytes = 0

                StorageUsage(databaseBytes = bytes)
            },
            clearImages = {},
            deleteOldTranslations = { 0 },
            deleteOldArticles = { 0 },
            pragmaOptimize = {},
            vacuum = { },
            now = { NOW },
        ).run()

        assertEquals(overLimit(), result.freedBytes)
        assertEquals(overLimit(), lastFreedBytes)
    }

    @Test
    fun compactVacuumesWithoutDeleting() = runTest {
        usageBytes = overLimit()

        val result = run().compact()

        assertTrue(result.vacuumed)
        assertEquals(listOf(OPTIMIZE, VACUUM), steps)
    }

    private fun overLimit() = 600L * MEGABYTE

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val MEGABYTE = 1024L * 1024L

        const val IMAGES = "images"
        const val TRANSLATIONS = "translations"
        const val ARTICLES = "articles"
        const val OPTIMIZE = "optimize"
        const val VACUUM = "vacuum"
    }
}
