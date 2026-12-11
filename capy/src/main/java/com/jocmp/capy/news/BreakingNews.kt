package com.jocmp.capy.news

import com.jocmp.capy.common.toDateTime
import com.jocmp.capy.logging.CapyLog
import com.jocmp.rssparser.RssParserBuilder
import com.jocmp.rssparser.model.RssItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.net.URI
import java.time.Duration
import java.time.ZonedDateTime
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit

data class BreakingHeadline(
    val id: String,
    val title: String,
    val url: String,
    val publisherName: String? = null,
    val publisherDomain: String? = null,
    val publishedAt: ZonedDateTime? = null,
)

/**
 * What one pass over the feeds produced: the headlines the strip shows, which cut of the news they
 * came from, how many feeds were asked and which of them failed.
 *
 * The window is part of the answer because the strip can no longer come back empty just because the
 * news is a little older than six hours: the reader is told which cut is on screen.
 */
data class BreakingNewsReport(
    val headlines: List<BreakingHeadline>,
    val window: Window,
    val feeds: Int,
    val failedFeeds: List<String> = emptyList(),
) {
    /** Which cut of the news the strip is showing, in the words of the journal. */
    enum class Window(val label: String) {
        /** The six-hour preference — what "breaking" means when the feeds have such news. */
        FRESH("6h"),

        /** The day that follows it, when six hours held nothing. */
        DAY("24h"),

        /** Everything the feeds sent, when even a day held nothing. */
        ALL("all"),
    }
}

/**
 * The pinned block above the article list: a few fresh headlines, no model involved.
 *
 * P15: which feeds the block reads and how many headlines it keeps are values the owner edits, so
 * both are arguments here. [FEEDS] is the five built-in feeds and [LIMIT] their default count — the
 * behaviour of the block before it became editable.
 *
 * The feeds are read in parallel, every feed in its own coroutine and its own `try`, so one broken
 * source (DW answers RDF, which the parser may not support) just drops out of the block instead of
 * costing the whole twenty-second budget: a slow feed no longer keeps the others from being read.
 *
 * The six-hour window is a preference, not a condition: when six hours hold nothing the pass falls
 * back to a day, and to the freshest three of everything when even a day holds nothing. A strip
 * that was meant to be pinned used to vanish without a trace because every feed was older than the
 * window.
 *
 * Google News links are redirects that only a browser can resolve — the headline still carries
 * `<source name url>`, which is where the publisher shown next to the title comes from.
 */
class BreakingNews(
    private val client: OkHttpClient,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
) {
    private val parser = RssParserBuilder(
        callFactory = client.newBuilder()
            .callTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    ).build()

    suspend fun fetch(
        feeds: List<String> = FEEDS,
        limit: Int = LIMIT,
    ): Result<List<BreakingHeadline>> = report(feeds = feeds, limit = limit).map { it.headlines }

    /**
     * One pass over [feeds]: the headlines, the cut they came from and the addresses that failed.
     *
     * The feeds are read at the same time and share one [TOTAL_TIMEOUT_MILLIS] budget; the answers
     * that arrived before the timeout are kept, and a feed that threw is written down in
     * [BreakingNewsReport.failedFeeds] instead of being lost in the journal of the device.
     */
    suspend fun report(
        feeds: List<String> = FEEDS,
        limit: Int = LIMIT,
    ): Result<BreakingNewsReport> {
        val collected = Collections.synchronizedList(mutableListOf<BreakingHeadline>())
        val failed = Collections.synchronizedList(mutableListOf<String>())

        return try {
            withTimeoutOrNull(TOTAL_TIMEOUT_MILLIS) {
                coroutineScope {
                    feeds.map { feed ->
                        async {
                            val headlines = headlines(feed)

                            if (headlines == null) {
                                failed.add(feed)
                            } else {
                                collected.addAll(headlines)
                            }
                        }
                    }.awaitAll()
                }
            }

            val selection = select(collected.toList(), now(), limit)

            Result.success(
                BreakingNewsReport(
                    headlines = selection.headlines,
                    window = selection.window,
                    feeds = feeds.size,
                    failedFeeds = failed.toList(),
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CapyLog.error("breaking_news_fetch", e)
            Result.failure(e)
        }
    }

    /** One feed, or `null` when it could not be read — the caller keeps the address in the report. */
    private suspend fun headlines(feed: String): List<BreakingHeadline>? {
        return try {
            parser.getRssChannel(feed).items.mapNotNull { it.toHeadline() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CapyLog.warn(
                "breaking_news_feed",
                mapOf("feed" to feed, "error_type" to e::class.simpleName),
            )
            null
        }
    }

    private fun RssItem.toHeadline(): BreakingHeadline? {
        val title = title?.trim().orEmpty()
        val link = link?.trim().orEmpty()
        val publishedAt = pubDate?.toDateTime

        if (title.isEmpty() || link.isEmpty() || publishedAt == null) {
            return null
        }

        return BreakingHeadline(
            id = guid?.takeIf { it.isNotBlank() } ?: link,
            title = title,
            url = link,
            publisherName = sourceName?.trim()?.takeIf { it.isNotEmpty() },
            publisherDomain = host(sourceUrl) ?: host(link),
            publishedAt = publishedAt,
        )
    }

    companion object {
        val FEEDS = listOf(
            "https://news.google.com/rss?hl=en-US&gl=US&ceid=US:en",
            "https://feeds.bbci.co.uk/news/world/rss.xml",
            "https://www.aljazeera.com/xml/rss/all.xml",
            "https://feeds.npr.org/1004/rss.xml",
            "https://rss.dw.com/rdf/rss-en-world",
        )

        /** P15: the default number of headlines; the owner can pick another one in settings. */
        const val LIMIT = 3

        /**
         * P15: the feeds the block reads, in a stable order — the built-in five in their own order
         * first, then the owner's own subscriptions as they are stored. The block and its settings
         * screen both ask here, so the strip shows the feeds in the order the reader expects.
         */
        fun orderedFeeds(selected: Collection<String>): List<String> {
            val chosen = selected.toSet()

            return FEEDS.filter { it in chosen } +
                chosen.filterNot { it in FEEDS }.sorted()
        }

        /** A headline stops being "breaking" after six hours. */
        const val FRESH_WINDOW_MINUTES = 6 * 60L

        /**
         * The second cut: when six hours hold nothing, the strip asks for the day instead. The
         * window stays a preference — the strip is pinned, so it has to show something.
         */
        const val DAY_WINDOW_MINUTES = 24 * 60L

        /**
         * The last cut: the freshest of everything the feeds sent, no age limit at all. Three, as
         * the block has always shown three; a wider [LIMIT] does not turn the last cut into a
         * history of the week.
         */
        const val FALLBACK_LIMIT = 3

        /** Future-dated entries are junk, but a small slack keeps clock skew from hiding news. */
        const val FUTURE_TOLERANCE_MINUTES = 10L

        /** Share of shared significant words above which two titles are the same story. */
        const val SIMILARITY_THRESHOLD = 0.6

        private const val MIN_WORD_LENGTH = 4

        private const val PUBLISHER_SEPARATOR = " · "

        private const val REQUEST_TIMEOUT_SECONDS = 15L

        private const val TOTAL_TIMEOUT_MILLIS = 20_000L

        private val STOP_WORDS = setOf(
            "that", "this", "with", "from", "have", "will", "were", "been", "they", "them",
            "their", "after", "over", "into", "about", "amid", "says", "said", "more", "than",
            "what", "when", "where", "which", "while", "your", "there", "here", "just", "also",
        )

        /** The headlines of one pass together with the cut they came from. */
        internal data class Selection(
            val headlines: List<BreakingHeadline>,
            val window: BreakingNewsReport.Window,
        )

        /**
         * Freshest first, near-duplicates collapsed to the freshest copy where the second
         * publisher's domain is appended to [BreakingHeadline.publisherName].
         *
         * Three cuts in the order the strip tries them: six hours, then a day, then everything the
         * feeds sent ([FALLBACK_LIMIT] freshest, no age limit). The first cut that holds anything
         * wins, and the answer says which one it was.
         */
        internal fun select(
            candidates: List<BreakingHeadline>,
            at: ZonedDateTime,
            limit: Int = LIMIT,
        ): Selection {
            val fresh = rank(within(candidates, at, FRESH_WINDOW_MINUTES), limit)

            if (fresh.isNotEmpty()) {
                return Selection(fresh, BreakingNewsReport.Window.FRESH)
            }

            val day = rank(within(candidates, at, DAY_WINDOW_MINUTES), limit)

            if (day.isNotEmpty()) {
                return Selection(day, BreakingNewsReport.Window.DAY)
            }

            return Selection(
                rank(candidates, minOf(limit, FALLBACK_LIMIT)),
                BreakingNewsReport.Window.ALL,
            )
        }

        private fun within(
            candidates: List<BreakingHeadline>,
            at: ZonedDateTime,
            windowMinutes: Long,
        ): List<BreakingHeadline> = candidates.filter { candidate ->
            candidate.publishedAt?.let { published -> isFresh(published, at, windowMinutes) } == true
        }

        /** Freshest first, near-duplicates merged, at most [limit]. */
        internal fun rank(
            candidates: List<BreakingHeadline>,
            limit: Int,
        ): List<BreakingHeadline> {
            val kept = mutableListOf<BreakingHeadline>()

            candidates
                .sortedByDescending { it.publishedAt }
                .forEach { candidate ->
                    val duplicate = kept.indexOfFirst {
                        similarity(it.title, candidate.title) >= SIMILARITY_THRESHOLD
                    }

                    if (duplicate < 0) {
                        kept.add(candidate)
                    } else {
                        kept[duplicate] = merge(kept[duplicate], candidate)
                    }
                }

            return kept.take(limit)
        }

        internal fun isFresh(
            published: ZonedDateTime,
            at: ZonedDateTime,
            windowMinutes: Long = FRESH_WINDOW_MINUTES,
        ): Boolean {
            val age = Duration.between(published, at).toMinutes()

            return age >= -FUTURE_TOLERANCE_MINUTES && age <= windowMinutes
        }

        internal fun similarity(first: String, second: String): Double {
            val a = significantWords(first)
            val b = significantWords(second)

            if (a.isEmpty() || b.isEmpty()) {
                return 0.0
            }

            return a.intersect(b).size.toDouble() / minOf(a.size, b.size)
        }

        private fun merge(kept: BreakingHeadline, duplicate: BreakingHeadline): BreakingHeadline {
            val publishers = listOfNotNull(
                kept.publisherName ?: kept.publisherDomain,
                duplicate.publisherDomain ?: duplicate.publisherName,
            ).distinct()

            return kept.copy(
                publisherName = publishers.joinToString(PUBLISHER_SEPARATOR)
                    .takeIf { it.isNotEmpty() },
            )
        }

        private fun significantWords(title: String): Set<String> = title
            .lowercase(Locale.ROOT)
            .map { character -> if (character.isLetterOrDigit()) character else ' ' }
            .joinToString("")
            .split(' ')
            .filter { it.length >= MIN_WORD_LENGTH && it !in STOP_WORDS }
            .toSet()

        private fun host(url: String?): String? {
            val raw = url?.trim().orEmpty()

            if (raw.isEmpty()) {
                return null
            }

            return runCatching { URI(raw).host }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }
}
