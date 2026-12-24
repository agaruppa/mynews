package com.jocmp.capy.persistence

import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.common.TimeHelpers.nowUTC
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.ArticleFixture
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Second half of the storage decision: once the retention pass left the database over the limit,
 * the oldest read, unstarred articles beyond the retention window are deleted in batches. Starred
 * and unread articles are never selected, and the text goes with the row — it is never blanked.
 */
class DeleteOldestReadArticlesTest {
    private lateinit var database: Database
    private lateinit var articleRecords: ArticleRecords
    private lateinit var articleFixture: ArticleFixture

    private val now = nowUTC()
    private val cutoff: ZonedDateTime = now.minusDays(60)

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("777")
        articleRecords = ArticleRecords(database)
        articleFixture = ArticleFixture(database)
    }

    @Test
    fun onlyOldReadUnstarredArticlesGoOldestFirst() = runTest {
        val oldest = old(read = true, daysAgo = 120)
        val newer = old(read = true, daysAgo = 90)
        val starred = old(read = true, starred = true)
        val unread = old(read = false)
        val fresh = articleFixture.create(
            publishedAt = now.minusDays(1).toEpochSecond(),
            read = true,
        )

        val deleted = articleRecords.deleteOldestReadArticles(before = cutoff, batchSize = 1)

        assertEquals(1, deleted)
        assertEquals(0, countByID(oldest.id))
        assertTrue(countByID(newer.id) == 1, "the second candidate waits for the next batch")
        assertEquals(1, countByID(starred.id))
        assertEquals(1, countByID(unread.id))
        assertEquals(1, countByID(fresh.id))
    }

    @Test
    fun loopingDeletesOnlyWhatIsAllowedAndStopsAtZero() = runTest {
        val removable = (1..3).map { old(read = true) }
        val starred = old(read = true, starred = true)
        val unread = old(read = false)

        var total = 0L
        var guard = 0

        while (guard < 10) {
            val deleted = articleRecords.deleteOldestReadArticles(before = cutoff, batchSize = 1)
            total += deleted
            guard += 1

            if (deleted == 0L) {
                break
            }
        }

        assertEquals(3, total)
        assertTrue(guard <= 5, "the loop stopped on an empty batch")
        removable.forEach { assertEquals(0, countByID(it.id)) }
        assertEquals(1, countByID(starred.id))
        assertEquals(1, countByID(unread.id))
    }

    @Test
    fun aBatchIsCappedAtItsSize() = runTest {
        repeat(5) { old(read = true) }

        val deleted = articleRecords.deleteOldestReadArticles(before = cutoff, batchSize = 2)

        assertEquals(2, deleted)
    }

    private fun old(read: Boolean, starred: Boolean = false, daysAgo: Long = 90) =
        articleFixture.create(
        publishedAt = now.minusDays(daysAgo).toEpochSecond(),
        read = read,
        starred = starred,
    )

    private fun countByID(id: String): Int = if (
        database.articlesQueries.findBy(id).executeAsOneOrNull() == null
    ) 0 else 1
}
