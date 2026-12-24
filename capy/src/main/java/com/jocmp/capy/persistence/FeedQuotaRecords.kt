package com.jocmp.capy.persistence

import com.jocmp.capy.db.Database
import com.jocmp.capy.quotaDayFor

/**
 * The per-feed daily quota: "no more than N articles a day per channel" over the whole history.
 *
 * 0.5.51: the quota is no longer a rank recomputed over every article of every channel on every
 * pass. Two columns on the article carry it — `quota_day`, the local calendar day of the article's
 * own publication date, and `quota_hidden`, whether that day's quota hides it — and the unit of
 * work is a **bucket**: one channel on one local day. An insert, a star or a quota change
 * recomputes the buckets it touched and nothing else: 0.17 ms a bucket on the owner's 200k-article
 * database, against 7.1 s for the old whole-table pass (which also wrote a 1.5 GB WAL).
 *
 * The rule itself is unchanged. Inside a bucket the articles are ranked newest first
 * (`published_at DESC, id DESC`), a rank past N is hidden, starred articles use no slot and are
 * never hidden, and a channel without a quota hides nothing.
 */
internal class FeedQuotaRecords(private val database: Database) {
    /**
     * The whole database, in one pass: the tail of the day backfill, a change of the device's time
     * zone, and the manual "recompute". The incremental path — the one every ordinary insert, star
     * and quota change takes — is [recomputeBuckets].
     *
     * 0.5.49: nothing is written when no channel has a quota. The guard reads one row
     * (`feedsQueries.hasQuotaFeeds`).
     */
    fun recompute() {
        backfillDays()

        database.transaction {
            if (!database.feedsQueries.hasQuotaFeeds().executeAsOne()) return@transaction

            database.articlesQueries.recomputeAllQuotaBuckets()
        }
    }

    /**
     * The same full pass restricted to [feedIDs]: the buckets of those channels and no others. Ranks
     * are partitioned by channel, so the rows these channels get are exactly the ones the full pass
     * would write, at the cost of those channels alone.
     */
    fun recomputeFeeds(feedIDs: Collection<String>) {
        val ids = feedIDs.distinct()
        if (ids.isEmpty()) return

        backfillDays()

        database.transaction {
            ids.chunked(FEED_CHUNK).forEach { chunk ->
                database.articlesQueries.recomputeQuotaBucketsForFeeds(feedIDs = chunk)
            }
        }
    }

    /**
     * One channel changed its quota, so that channel's buckets are recomputed — every day of it, so
     * a quota raised, lowered or removed leaves the channel consistent at once. A quota of 0 hides
     * nothing: the channel's flags are cleared instead of ranked.
     */
    fun setQuota(feedID: String, quota: Int) {
        database.feedsQueries.updateDailyQuota(feedID = feedID, quota = quota.toLong())

        if (quota <= 0) {
            database.articlesQueries.clearQuotaHiddenForFeed(feedID = feedID)
            return
        }

        backfillDays()

        val days = database.articlesQueries.quotaDaysForFeed(feedID = feedID).executeAsList().filterNotNull()

        recomputeBuckets(feedID = feedID, days = days)
    }

    /**
     * Recomputes the buckets a batch of inserted articles landed in, inside the transaction that
     * inserted them: an article is visible the moment it is stored, not at the end of the pass
     * (0.5.50's promise, now kept by the row itself instead of by a later whole-table pass).
     *
     * A channel without a quota hides nothing, so it has nothing to recompute.
     */
    fun recomputeInsertedBuckets(buckets: Map<String, Collection<Long>>) {
        buckets.forEach { (feedID, days) ->
            recomputeBuckets(feedID = feedID, days = days)
        }
    }

    /**
     * Recomputes the buckets [articleIDs] belong to. This is what a star change runs: starring an
     * article gives its slot back, unstarring it takes the slot away again — the bucket is the same
     * one either way, and nothing else in the database moves.
     */
    fun recomputeBucketsForArticles(articleIDs: Collection<String>) {
        val ids = articleIDs.distinct()
        if (ids.isEmpty()) return

        database.transaction {
            ids.chunked(ID_CHUNK).forEach { chunk ->
                database.articlesQueries
                    .quotaBucketsForArticles(chunk)
                    .executeAsList()
                    .forEach { bucket ->
                        val feedID = bucket.feed_id ?: return@forEach
                        val day = bucket.quota_day ?: return@forEach

                        recomputeBuckets(feedID = feedID, days = listOf(day))
                    }
            }
        }
    }

    /**
     * Recomputes [days] of one channel. One bucket is a handful of rows and the index
     * `articles_feed_quota_day_published_at_index` covers it whole, so this is an index range and a
     * correlated count per row — the reason the incremental pass is worth its name.
     */
    fun recomputeBuckets(feedID: String, days: Collection<Long>) {
        if (days.isEmpty()) return

        val quota = database.feedsQueries
            .dailyQuotaForFeed(feedID = feedID)
            .executeAsOneOrNull()
            ?: return

        if (quota <= 0) return

        database.transaction {
            days.distinct().forEach { day ->
                database.articlesQueries.recomputeQuotaBucket(
                    dailyQuota = quota,
                    feedID = feedID,
                    quotaDay = day,
                )
            }
        }
    }

    /**
     * Fills `quota_day` for the rows that have none — every row written before 0.5.51, and any row
     * an interrupted backfill has not reached yet. Idempotent: a row that has its day is never read
     * again, and the pass resumes from the last id it wrote, so a backfill killed halfway leaves
     * the rows it did not reach with the default `quota_hidden = 0` — visible, never hidden by an
     * unfinished pass.
     *
     * The day comes from the article's own date in the device's zone, so it is the day the owner's
     * own calendar put the article on. An article with no date falls back to its arrival stamp, and
     * failing that to the day it is stored on.
     *
     * @return the number of rows filled.
     */
    fun backfillDays(): Int {
        var afterID = ""
        var filled = 0

        while (true) {
            val batch = database.articlesQueries
                .quotaDayBackfillCandidates(afterID = afterID, limit = BATCH_SIZE)
                .executeAsList()

            if (batch.isEmpty()) break

            writeDays(
                batch.map { row ->
                    row.id to quotaDayFor(publishedAt = row.published_at ?: row.fetched_at?.div(1000))
                }
            )

            afterID = batch.last().id
            filled += batch.size
        }

        return filled
    }

    /**
     * Re-derives `quota_day` for every dated article. Only a change of the device's time zone calls
     * this: the days are otherwise fixed for good, and re-deriving them is the one thing that makes
     * them move. Undated articles keep the day they were stored on — there is no date to re-derive
     * from.
     */
    fun rederiveDays(): Int {
        var afterID = ""
        var written = 0

        while (true) {
            val batch = database.articlesQueries
                .quotaDaySources(afterID = afterID, limit = BATCH_SIZE)
                .executeAsList()

            if (batch.isEmpty()) break

            writeDays(batch.map { row -> row.id to quotaDayFor(publishedAt = row.published_at) })

            afterID = batch.last().id
            written += batch.size
        }

        return written
    }

    private fun writeDays(days: List<Pair<String, Long>>) {
        database.transaction {
            days.groupBy({ it.second }, { it.first }).forEach { (day, ids) ->
                ids.chunked(ID_CHUNK).forEach { chunk ->
                    database.articlesQueries.setQuotaDays(quotaDay = day, articleIDs = chunk)
                }
            }
        }
    }

    private companion object {
        const val BATCH_SIZE = 2_000L
        const val ID_CHUNK = 500
        const val FEED_CHUNK = 500
    }
}
