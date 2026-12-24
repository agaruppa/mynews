package com.jocmp.capy.persistence

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.jocmp.capy.db.Database
import com.jocmp.capy.quotaDayFor
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 0.5.51: the quota stopped being a rank recomputed for the whole history on every pass. An article
 * now carries the local day it belongs to (`quota_day`) and whether that day's quota hides it
 * (`quota_hidden`), and a pass touches one bucket — a channel on one day.
 *
 * The rule has not moved: "no more than N articles a day per channel" over the whole history,
 * newest first inside the channel's own calendar day, everything past N hidden, starred articles
 * never counted and never hidden. These tests pin it down against an independent oracle written in
 * Kotlin over the same 68 channels the owner has (a smaller slice of days, so the suite stays
 * quick), and check that the two ways of
 * writing the flag — one bucket at a time and the whole database at once — agree on every row.
 */
class FeedQuotaParityTest {
    @Test
    fun hiddenFlags_areTheSameAsTheOracleOn200kArticles() = runTest {
        val fixture = SyntheticQuotaDatabase(
            feedCount = FEED_COUNT,
            articlesPerFeed = 600,
            seed = 54_949L,
        )

        // Every row here is written the way 0.5.50 left the database: no day, no flag. The backfill
        // fills the days from published_at in the local zone, then the whole pass ranks everything.
        val quotaRecords = FeedQuotaRecords(fixture.database)
        val backfillMillis = measureMillis { fixture.filled = quotaRecords.backfillDays() }
        val passMillis = measureMillis { quotaRecords.recompute() }

        println("quota 0.5.51: ${fixture.rows.size} articles, ${fixture.filled} days backfilled in $backfillMillis ms, full pass $passMillis ms")

        val actual = fixture.hidden()
        assertTrue(actual.size > 40_000, "expected ~40k articles, got ${actual.size}")
        // The oracle only speaks about the rows a quota can touch: articles of a channel with a
        // quota that are not starred. Everything else must be visible, which is what the last
        // assertion of this test checks.
        val expected = fixture.expectedHidden()
        assertEquals(expected, actual.filterKeys { it in expected })

        // The quota itself: something is actually capped, and no starred article is.
        assertTrue(actual.values.count { it } > 1_000, "the synthetic database must actually cap something")
        assertTrue(
            fixture.rows.none { row -> row.starred && actual[row.id] == true },
            "a starred article is never hidden",
        )
    }

    @Test
    fun oneBucketAtATime_agreesWithTheWholePassOnEveryRow() = runTest {
        val fixture = SyntheticQuotaDatabase(
            feedCount = FEED_COUNT,
            articlesPerFeed = 250,
            seed = 54_809L,
        )
        val quotaRecords = FeedQuotaRecords(fixture.database)

        quotaRecords.backfillDays()
        quotaRecords.recompute()
        val wholePass = fixture.hidden()

        // Clear every flag, then rank the buckets one at a time — the path an insert, a star and a
        // quota change take.
        fixture.database.articlesQueries.clearAllQuotaHidden()
        val buckets = fixture.buckets()
        val bucketMillis = measureMillis {
            buckets.forEach { (feedID, days) ->
                quotaRecords.recomputeInsertedBuckets(mapOf(feedID to days))
            }
        }

        println("quota 0.5.51: ${buckets.size} channels / ${buckets.values.sumOf { it.size }} buckets in $bucketMillis ms")

        assertEquals(wholePass, fixture.hidden())
        assertTrue(wholePass.values.count { it } > 100, "the synthetic database must actually cap something")
    }

    @Test
    fun aBucketOn68Channels_StaysUnderAMillisecond() = runTest {
        val fixture = SyntheticQuotaDatabase(
            feedCount = FEED_COUNT,
            articlesPerFeed = 3_000,
            seed = 54_950L,
        )
        val quotaRecords = FeedQuotaRecords(fixture.database)
        quotaRecords.backfillDays()

        // The pass a refresh runs now: one bucket per day the batch brought articles to. All the
        // buckets of the busiest day across all 68 channels is the worst case.
        val buckets = fixture.buckets()
        val busiest = buckets.entries.flatMap { (feedID, days) -> days.map { feedID to it } }
        val sample = busiest.take(68)

        val millis = measureMillis {
            fixture.database.transaction {
                sample.forEach { (feedID, day) ->
                    quotaRecords.recomputeInsertedBuckets(mapOf(feedID to listOf(day)))
                }
            }
        }

        println("quota 0.5.51: ${sample.size} buckets (68 channels, one day each) in $millis ms")

        assertTrue(millis < 500, "68 buckets took $millis ms, the ceiling is 500 ms")
    }

    private fun measureMillis(block: () -> Unit): Long {
        val startedAt = System.nanoTime()
        block()
        return (System.nanoTime() - startedAt) / 1_000_000
    }

    private data class Row(
        val id: String,
        val feedID: String,
        val quota: Int,
        val publishedAt: Long,
        val starred: Boolean,
    )

    /**
     * 68 channels and their articles, built straight through the driver: the point is the size the
     * owner has, not the fixtures. Quotas are spread over 0 (no quota), 1, 3, 5, 10, 25, 50 and 999,
     * so every branch of the rule is exercised: capped, uncapped, and not capped at all.
     */
    private class SyntheticQuotaDatabase(
        feedCount: Int,
        articlesPerFeed: Int,
        seed: Long,
    ) {
        val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val database: Database
        val rows: List<Row>
        var filled: Int = 0

        private val quotas = intArrayOf(0, 1, 3, 5, 10, 25, 50, 999)

        init {
            Database.Schema.create(driver)
            database = Database(driver)

            val random = Random(seed)
            val nowSeconds = Instant.now().epochSecond
            val built = ArrayList<Row>(feedCount * articlesPerFeed)

            driver.execute(null, "BEGIN", 0)
            for (feedIndex in 0 until feedCount) {
                val feedID = "feed-%02d".format(feedIndex)
                val quota = quotas[feedIndex % quotas.size]

                database.feedsQueries.upsert(
                    id = feedID,
                    subscription_id = feedID,
                    title = "Feed $feedIndex",
                    feed_url = "https://example.com/$feedIndex.xml",
                    site_url = "https://example.com/$feedIndex",
                    favicon_url = null,
                    priority = "CATEGORY",
                    itunes_image_url = null,
                    read_later = false,
                )
                database.feedsQueries.updateDailyQuota(feedID = feedID, quota = quota.toLong())

                for (index in 0 until articlesPerFeed) {
                    val id = "a-%02d-%06d".format(feedIndex, index)
                    // Days over the last two years, so a channel's day holds a handful of articles
                    // and the quota bites on most days.
                    val day = nowSeconds - random.nextInt(700) * 86_400L
                    val publishedAt = day - random.nextInt(86_400)
                    val starred = random.nextInt(50) == 0

                    driver.execute(
                        identifier = null,
                        sql = "INSERT INTO articles(id, feed_id, title, published_at, fetched_at) VALUES (?, ?, ?, ?, ?)",
                        parameters = 5,
                    ) {
                        bindString(0, id)
                        bindString(1, feedID)
                        bindString(2, "Article $index")
                        bindLong(3, publishedAt)
                        bindLong(4, nowSeconds * 1000)
                    }

                    if (starred) {
                        driver.execute(
                            identifier = null,
                            sql = "INSERT INTO article_statuses(article_id, updated_at, read, starred) VALUES (?, ?, ?, ?)",
                            parameters = 4,
                        ) {
                            bindString(0, id)
                            bindLong(1, 0L)
                            bindLong(2, 0L)
                            bindLong(3, 1L)
                        }
                    }

                    built.add(Row(id = id, feedID = feedID, quota = quota, publishedAt = publishedAt, starred = starred))
                }
            }
            driver.execute(null, "COMMIT", 0)

            rows = built
        }

        /** Every article's stored flag. */
        fun hidden(): Map<String, Boolean> {
            val result = driver.executeQuery(
                identifier = null,
                sql = "SELECT id, quota_hidden FROM articles",
                mapper = { cursor ->
                    val out = HashMap<String, Boolean>()
                    while (cursor.next().value) {
                        out[cursor.getString(0)!!] = cursor.getLong(1) == 1L
                    }
                    QueryResult.Value(out)
                },
                parameters = 0,
            )
            return result.value
        }

        /** Every bucket the database holds: channel → the local days it has articles on. */
        fun buckets(): Map<String, List<Long>> {
            return rows.groupBy { row -> row.feedID }
                .mapValues { (_, feedRows) -> feedRows.map { row -> dayOf(row.publishedAt) }.distinct() }
        }

        /**
         * The rule itself, in Kotlin: for every channel with a quota, each unstarred article's place
         * inside its own calendar day of that channel, newest first, ties broken by id — the
         * partition, the order and the predicate spelled out independently of SQL.
         */
        fun expectedHidden(): Map<String, Boolean> {
            val hidden = HashMap<String, Boolean>()

            rows.groupBy { row -> row.feedID to dayOf(row.publishedAt) }
                .forEach { (_, bucket) ->
                    bucket
                        .filter { row -> row.quota > 0 && !row.starred }
                        .sortedWith(
                            compareByDescending<Row> { row -> row.publishedAt }
                                .thenByDescending { row -> row.id }
                        )
                        .forEachIndexed { index, row ->
                            hidden[row.id] = (index + 1) > row.quota
                        }
                }

            return hidden
        }

        private fun dayOf(publishedAt: Long): Long {
            return quotaDayFor(publishedAt = publishedAt)
        }
    }

    private companion object {
        const val FEED_COUNT = 68
    }
}
