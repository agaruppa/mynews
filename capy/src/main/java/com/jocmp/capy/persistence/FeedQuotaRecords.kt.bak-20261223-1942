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
    suspend fun recompute(now: ZonedDateTime = nowUTC()) = withIOContext {
        val tzOffsetSeconds = ZoneId.systemDefault()
            .rules
            .getOffset(now.toInstant())
            .totalSeconds
            .toLong()

        database.transaction {
            database.articlesQueries.resetQuotaRanks()
            database.articlesQueries.updateQuotaRanks(tzOffsetSeconds = tzOffsetSeconds)
        }
    }

    /**
     * Re-ranks only [feedIDs]. Ranks are partitioned by feed, so the rows these feeds get are the
     * same ones the full pass would write, at the cost of those feeds alone. A single mark-read
     * re-ranks one feed instead of the whole table, and a bulk call re-ranks the feeds it touched.
     */
    suspend fun recomputeFeeds(feedIDs: Collection<String>, now: ZonedDateTime = nowUTC()) =
        withIOContext {
            if (feedIDs.isEmpty()) return@withIOContext

            val ids = feedIDs.toList()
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

    suspend fun setQuota(feedID: String, quota: Int) = withIOContext {
        database.feedsQueries.updateDailyQuota(feedID = feedID, quota = quota.toLong())
        recompute()
    }
}
