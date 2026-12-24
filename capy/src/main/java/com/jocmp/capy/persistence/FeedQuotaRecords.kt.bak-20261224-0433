package com.jocmp.capy.persistence

import com.jocmp.capy.common.TimeHelpers.nowUTC
import com.jocmp.capy.common.withIOContext
import com.jocmp.capy.db.Database
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Computes and stores the per-feed daily quota rank.
 *
 * A rank is the position of an article inside its feed's local calendar day, newest first. The
 * quota is "no more than N articles a day" over the whole history, so no window is applied: every
 * article of a feed with a quota is ranked, and only the starred ones are left out. Starred
 * articles get no rank: they never use up the quota and are never hidden by it.
 */
internal class FeedQuotaRecords(private val database: Database) {
    /**
     * Re-ranks every channel that has a quota. Cheap now (the ranks are materialised once, see
     * `updateQuotaRanks` in articles.sq), so the app still calls it when the local calendar day has
     * changed.
     *
     * 0.5.49: nothing is written when no channel has a quota. The reset alone is a full-table UPDATE
     * over every article, and with no quota anywhere every rank is NULL already — there is nothing
     * for that pass to change, and the owner paid for it on every manual refresh of 68 channels.
     * The guard reads one row (`feedsQueries.hasQuotaFeeds`).
     */
    suspend fun recompute(now: ZonedDateTime = nowUTC()) = withIOContext {
        val tzOffsetSeconds = ZoneId.systemDefault()
            .rules
            .getOffset(now.toInstant())
            .totalSeconds
            .toLong()

        database.transaction {
            if (!database.feedsQueries.hasQuotaFeeds().executeAsOne()) return@transaction

            database.articlesQueries.resetQuotaRanks()
            database.articlesQueries.updateQuotaRanks(tzOffsetSeconds = tzOffsetSeconds)
        }
    }

    /**
     * Re-ranks only [feedIDs]. Ranks are partitioned by feed, so the rows these feeds get are the
     * same ones the full pass would write, at the cost of those feeds alone. A single mark-read
     * re-ranks one feed instead of the whole table, and a bulk call re-ranks the feeds it touched.
     *
     * 0.5.49: this is what a refresh pass calls, with the channels the pass really brought articles
     * to (`Account.refresh`). A channel that brought nothing keeps the ranks it has, and a channel
     * with no quota is reset to no rank and then skipped by the update's own `daily_quota > 0`.
     */
    suspend fun recomputeFeeds(feedIDs: Collection<String>, now: ZonedDateTime = nowUTC()) =
        withIOContext {
            if (feedIDs.isEmpty()) return@withIOContext

            val ids = feedIDs.distinct()
            val tzOffsetSeconds = ZoneId.systemDefault()
                .rules
                .getOffset(now.toInstant())
                .totalSeconds
                .toLong()

            database.transaction {
                database.articlesQueries.resetQuotaRanksForFeeds(feedIDs = ids)
                database.articlesQueries.updateQuotaRanksForFeeds(
                    tzOffsetSeconds = tzOffsetSeconds,
                    feedIDs = ids,
                )
            }
        }

    /**
     * 0.5.49: one channel changed its quota, so one channel is re-ranked. This used to call
     * [recompute], which walked every article of every channel; and with the "no quota anywhere"
     * guard of that method a channel lowered to 0 would have kept the ranks it had, so the
     * per-channel pass is the right one here: the reset of [recomputeFeeds] clears that channel's
     * ranks and the update, which only ranks channels with `daily_quota > 0`, writes none.
     */
    suspend fun setQuota(feedID: String, quota: Int) = withIOContext {
        database.feedsQueries.updateDailyQuota(feedID = feedID, quota = quota.toLong())
        recomputeFeeds(feedIDs = listOf(feedID))
    }
}
