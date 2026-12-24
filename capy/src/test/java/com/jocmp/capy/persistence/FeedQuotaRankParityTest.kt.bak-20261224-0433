package com.jocmp.capy.persistence

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.jocmp.capy.db.Database
import kotlinx.coroutines.test.runTest
import java.time.Instant

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 0.5.49: the quota ranking was rewritten. `updateQuotaRanks` used to read the new rank back into
 * the row through a correlated subquery (`SET quota_rank = (SELECT rank FROM ranked WHERE
 * ranked.id = articles.id)`), and SQLite re-ran the whole `ranked` CTE for every row it updated:
 * O(n²). On the owner's database — 68 channels, ~200k articles — one pass took 375 s. The ranks are
 * now materialised once into a TEMP table keyed by article id and written from there (0.46 s).
 *
 * The rewrite must not move a single rank: the quota is the owner's rule — "no more than N articles
 * a day per channel" over the whole history, newest first inside the channel's own calendar day,
 * everything past N hidden, starred articles never ranked and never hidden. These tests pin that
 * down twice: against the previous SQL, statement for statement, and against an independent
 * oracle written in Kotlin over the same 200k articles the owner has.
 */
class FeedQuotaRankParityTest {
    private val tzOffsetSeconds = 0L

    /**
     * The query exactly as 0.5.48 ran it, kept here as the reference the rewrite is compared with.
     * Never called by the app: this is the old implementation, verbatim.
     */
    private val oldUpdateQuotaRanks = """
        WITH ranked AS (
          SELECT articles.id AS id,
                 ROW_NUMBER() OVER (
                   PARTITION BY articles.feed_id,
                                CAST((COALESCE(articles.published_at, CAST(strftime('%s', 'now') AS INTEGER)) + $tzOffsetSeconds) / 86400 AS INTEGER)
                   ORDER BY COALESCE(articles.published_at, CAST(strftime('%s', 'now') AS INTEGER)) DESC, articles.id DESC) AS rank
          FROM articles
          JOIN feeds ON feeds.id = articles.feed_id
          LEFT JOIN article_statuses ON article_statuses.article_id = articles.id
          WHERE feeds.daily_quota > 0
            AND COALESCE(article_statuses.starred, 0) = 0)
        UPDATE articles
        SET quota_rank = (SELECT ranked.rank FROM ranked WHERE ranked.id = articles.id)
        WHERE articles.id IN (SELECT id FROM ranked);
    """.trimIndent()

    @Test
    fun ranks_areTheSameAsThePreviousQueryBitForBit() = runTest {
        val fixture = SyntheticQuotaDatabase(
            feedCount = FEED_COUNT,
            articlesPerFeed = 250,
            includeUndated = true,
            seed = 54_809L,
        )

        fixture.resetRanks()
        fixture.driver.execute(null, oldUpdateQuotaRanks, 0)
        val before = fixture.ranks()

        fixture.resetRanks()
        fixture.database.transaction {
            fixture.database.articlesQueries.updateQuotaRanks(tzOffsetSeconds = tzOffsetSeconds)
        }
        val after = fixture.ranks()

        // 17k articles over 68 channels, quotas 0..999, some starred, some undated: the two
        // implementations must agree on every single row, including the NULLs.
        assertTrue(before.size > 16_000, "expected a synthetic database, got ${before.size} rows")
        assertEquals(before, after)
    }

    @Test
    fun ranks_areTheSameAsTheOracleOn200kArticles() = runTest {
        val fixture = SyntheticQuotaDatabase(
            feedCount = FEED_COUNT,
            articlesPerFeed = 3_000,
            includeUndated = false,
            seed = 54_949L,
        )

        fixture.resetRanks()
        fixture.database.transaction {
            fixture.database.articlesQueries.updateQuotaRanks(tzOffsetSeconds = tzOffsetSeconds)
        }

        val actual = fixture.ranks()
        assertTrue(actual.size > 200_000, "expected ~200k articles, got ${actual.size}")

        val expected = fixture.expectedRanks(tzOffsetSeconds = tzOffsetSeconds)
        assertEquals(expected.size, actual.values.count { it != null })
        assertEquals(expected, actual.filterValues { it != null })

        // The quota itself: nothing past N of a channel's own calendar day stays visible, nothing
        // inside it is hidden, and a channel with no quota ranks nothing at all.
        val hiddenPerFeedDay = fixture.hiddenPerFeedDay(actual, tzOffsetSeconds = tzOffsetSeconds)
        assertTrue(hiddenPerFeedDay.isNotEmpty(), "the synthetic database must actually cap something")
        assertTrue(
            fixture.rows.none { row -> row.starred && actual[row.id] != null },
            "a starred article is never ranked",
        )
    }

    @Test
    fun theWholePassOn68Channels_StaysUnderTwoSeconds() = runTest {
        val fixture = SyntheticQuotaDatabase(
            feedCount = FEED_COUNT,
            articlesPerFeed = 3_000,
            includeUndated = true,
            seed = 54_950L,
        )

        fixture.resetRanks()
        val fullPassMillis = measureMillis {
            fixture.database.transaction {
                fixture.database.articlesQueries.resetQuotaRanks()
                fixture.database.articlesQueries.updateQuotaRanks(tzOffsetSeconds = tzOffsetSeconds)
            }
        }

        // The pass a refresh now runs: only the channels the pass brought articles to. All 68 is
        // the worst case — every channel brought something.
        val allFeedIDs = fixture.rows.map { it.feedID }.distinct()
        val perFeedPassMillis = measureMillis {
            fixture.database.transaction {
                fixture.database.articlesQueries.resetQuotaRanksForFeeds(feedIDs = allFeedIDs)
                fixture.database.articlesQueries.updateQuotaRanksForFeeds(
                    tzOffsetSeconds = tzOffsetSeconds,
                    feedIDs = allFeedIDs,
                )
            }
        }

        println("quota ranks: 68 feeds / ${fixture.rows.size} articles — full pass $fullPassMillis ms, per-feed pass $perFeedPassMillis ms")

        assertTrue(
            fullPassMillis < 2_000,
            "the full quota pass on 68 channels took $fullPassMillis ms, the ceiling is 2000 ms",
        )
        assertTrue(
            perFeedPassMillis < 2_000,
            "the per-channel quota pass on 68 channels took $perFeedPassMillis ms, the ceiling is 2000 ms",
        )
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
        val publishedAt: Long?,
        val starred: Boolean,
    )

    /**
     * 68 channels and their articles, built straight through the driver: the point is the size the
     * owner has, not the fixtures. Quotas are spread over 0 (no quota), 1, 3, 5, 10, 25, 50 and 999,
     * so every branch of the rule is exercised: capped, uncapped, and not ranked at all.
     */
    private class SyntheticQuotaDatabase(
        feedCount: Int,
        articlesPerFeed: Int,
        includeUndated: Boolean,
        seed: Long,
    ) {
        val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val database: Database
        val rows: List<Row>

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
                    val undated = includeUndated && random.nextInt(200) == 0
                    // Days over the last two years, so a channel's day holds a handful of articles
                    // and the quota bites on most days.
                    val day = nowSeconds - random.nextInt(700) * 86_400L
                    val publishedAt = if (undated) null else day - random.nextInt(86_400)
                    val starred = random.nextInt(50) == 0

                    driver.execute(
                        identifier = null,
                        sql = "INSERT INTO articles(id, feed_id, title, published_at, fetched_at) VALUES (?, ?, ?, ?, ?)",
                        parameters = 5,
                    ) {
                        bindString(0, id)
                        bindString(1, feedID)
                        bindString(2, "Article $index")
                        if (publishedAt == null) bindLong(3, null) else bindLong(3, publishedAt)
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

        fun resetRanks() {
            database.articlesQueries.resetQuotaRanks()
        }

        /** Every article's stored rank, the NULLs included. */
        fun ranks(): Map<String, Long?> {
            val result = driver.executeQuery(
                identifier = null,
                sql = "SELECT id, quota_rank FROM articles",
                mapper = { cursor ->
                    val out = HashMap<String, Long?>()
                    while (cursor.next().value) {
                        val id = cursor.getString(0)!!
                        out[id] = cursor.getLong(1)
                    }
                    QueryResult.Value(out)
                },
                parameters = 0,
            )
            return result.value
        }

        /**
         * The rule itself, in Kotlin: for every channel with a quota, each unstarred article's rank
         * inside its own calendar day of that channel, newest first, ties broken by id — the
         * PARTITION BY, the ORDER BY and the predicate of the query, spelled out independently of
         * SQL. Undated articles are left to `FeedQuotaRecordsTest`: they fall into "today" by the
         * wall clock, which an oracle cannot pin down without freezing the clock.
         */
        fun expectedRanks(tzOffsetSeconds: Long): Map<String, Long> {
            return rows
                .filter { row -> row.quota > 0 && !row.starred && row.publishedAt != null }
                .groupBy { row -> row.feedID to dayOf(row.publishedAt!!, tzOffsetSeconds) }
                .values
                .flatMap { day ->
                    day
                        .sortedWith(
                            compareByDescending<Row> { row -> row.publishedAt }
                                .thenByDescending { row -> row.id }
                        )
                        .mapIndexed { index, row -> row.id to (index + 1).toLong() }
                }
                .toMap()
        }

        /** How many articles of each (channel, day) fall past its quota: the ones the quota hides. */
        fun hiddenPerFeedDay(ranks: Map<String, Long?>, tzOffsetSeconds: Long): Map<Pair<String, Long>, Long> {
            return rows
                .filter { row -> row.quota > 0 && !row.starred && row.publishedAt != null }
                .mapNotNull { row ->
                    val rank = ranks[row.id] ?: return@mapNotNull null
                    if (rank > row.quota) {
                        (row.feedID to dayOf(row.publishedAt!!, tzOffsetSeconds)) to 1L
                    } else {
                        null
                    }
                }
                .groupingBy { it.first }
                .fold(0L) { acc, entry -> acc + entry.second }
        }

        private fun dayOf(publishedAt: Long, tzOffsetSeconds: Long): Long =
            (publishedAt + tzOffsetSeconds) / 86_400
    }

    private companion object {
        const val FEED_COUNT = 68
    }
}
