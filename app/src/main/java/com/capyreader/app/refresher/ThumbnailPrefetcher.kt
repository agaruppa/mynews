package com.capyreader.app.refresher

import com.jocmp.capy.Article
import com.jocmp.capy.common.TimeHelpers
import com.jocmp.capy.logging.CapyLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.ZonedDateTime

/** A place to hand the thumbnails of a finished refresh to. */
fun interface ThumbnailPrefetch {
    fun prefetchAsync()
}

/** Where the candidate articles come from. */
fun interface ThumbnailSource {
    suspend fun fetch(): List<Article>
}

/** Somewhere to put an image so that the list finds it already loaded. */
fun interface ThumbnailCache {
    suspend fun load(url: String)
}

/**
 * Warms the image cache for the thumbnails of freshly arrived articles, so opening the list paints
 * them from the cache instead of downloading them row by row.
 *
 * The work runs on its own [scope]: a refresh returns as soon as the articles are in the database
 * and never waits on a picture. Candidates are the newest articles of the last [maxAge], with an
 * image, at most [maxPerFeed] per feed and [maxTotal] per run. Coil 3.6 has no way to walk its disk
 * cache (`DiskCache` only offers `openSnapshot(key)` / `remove(key)`), so an image that is already
 * cached is simply requested again and served from the cache.
 */
class ThumbnailPrefetcher(
    private val source: ThumbnailSource,
    private val cache: ThumbnailCache,
    private val canPrefetch: () -> Boolean,
    private val now: () -> ZonedDateTime = { TimeHelpers.nowUTC() },
    private val maxPerFeed: Int = MAX_PER_FEED,
    private val maxTotal: Int = MAX_TOTAL,
    private val maxAge: Duration = MAX_AGE,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ThumbnailPrefetch {
    override fun prefetchAsync() {
        scope.launch { prefetch() }
    }

    suspend fun prefetch() {
        if (!canPrefetch()) {
            CapyLog.info("thumbnail_prefetch:skipped")
            return
        }

        val urls = try {
            selectCandidates(articles = source.fetch(), now = now())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CapyLog.warn("thumbnail_prefetch:read_failed", mapOf("error" to e.javaClass.simpleName))
            return
        }

        CapyLog.info("thumbnail_prefetch:start", mapOf("count" to urls.size))

        urls.forEach { url ->
            try {
                cache.load(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A single picture that will not load is not worth a failed refresh; the list
                // fetches it on demand anyway. Image addresses stay out of the log.
                CapyLog.info("thumbnail_prefetch:failed", mapOf("error" to e.javaClass.simpleName))
            }
        }
    }

    /** Newest first: keeps the newest image per feed up to the limits, skipping repeats. */
    internal fun selectCandidates(articles: List<Article>, now: ZonedDateTime): List<String> {
        val cutoff = now.minus(maxAge)
        val seen = mutableSetOf<String>()
        val perFeed = mutableMapOf<String, Int>()
        val urls = mutableListOf<String>()

        for (article in articles) {
            if (urls.size >= maxTotal) {
                break
            }

            val url = article.imageURL?.trim().orEmpty()

            if (url.isEmpty() || url in seen) {
                continue
            }

            if (article.latestArrival.isBefore(cutoff)) {
                continue
            }

            val feedCount = perFeed.getOrDefault(article.feedID, 0)

            if (feedCount >= maxPerFeed) {
                continue
            }

            seen += url
            perFeed[article.feedID] = feedCount + 1
            urls += url
        }

        return urls
    }

    companion object {
        const val MAX_PER_FEED = 20
        const val MAX_TOTAL = 150
        val MAX_AGE: Duration = Duration.ofDays(3)

        /**
         * How many of the newest articles are read before the per-feed limit is applied. Wider than
         * [MAX_TOTAL] so a burst in one or two feeds cannot push every other feed out of the pool.
         */
        const val RECENT_ARTICLE_LIMIT = 500L
    }
}

private val Article.latestArrival: ZonedDateTime
    get() = if (updatedAt.isAfter(publishedAt)) updatedAt else publishedAt
