package com.capyreader.app.refresher

import com.capyreader.app.ai.AiKeyStore
import com.capyreader.app.preferences.AppPreferences
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.news.BreakingHeadline
import com.jocmp.capy.news.BreakingNews
import com.jocmp.capy.news.HeadlineTranslator
import com.jocmp.capy.translation.LlmConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneOffset

/**
 * Keeps the pinned breaking-news block fed: the last answer is cached in preferences, so the rows
 * are on screen from the first frame, and a refresh only goes out when the cache is 15 minutes old.
 *
 * The journal says why the block is empty, because the screen cannot: `breaking_news_skip` for a
 * pass that did not run, `breaking_news_fetch` with the addresses that failed, and
 * `breaking_news_result` with the count and the cut the strip ended up showing. Those three lines
 * are what a diagnosis reads when logcat is out of reach on Android 15+.
 */
class BreakingNewsRefresher(
    private val appPreferences: AppPreferences,
    private val breakingNews: BreakingNews,
    private val translator: HeadlineTranslator,
    private val aiKeyStore: AiKeyStore,
    /**
     * P7: "important news" is a refresh path too, so the pass over the headlines of the list is
     * queued here as well — this is where both callers end up: the scheduled worker and the screen.
     */
    private val titlePass: TitleTranslationQueue? = null,
    private val now: () -> Instant = { Instant.now() },
) {
    private val mutex = Mutex()

    private val _headlines = MutableStateFlow(cached())

    val headlines: StateFlow<List<BreakingHeadline>> = _headlines

    fun isStale(): Boolean =
        now().toEpochMilli() - appPreferences.breakingNewsFetchedAt.get() >= REFRESH_INTERVAL_MILLIS

    suspend fun refreshIfStale() {
        if (!appPreferences.breakingNewsEnabled.get()) {
            logSkip(reason = REASON_DISABLED)
            return
        }

        if (!isStale()) {
            logSkip(reason = REASON_FRESH)
            return
        }

        refresh()
    }

    suspend fun refresh() {
        if (!appPreferences.breakingNewsEnabled.get()) {
            logSkip(reason = REASON_DISABLED)
            return
        }

        mutex.withLock {
            // P15: the feeds and the number of headlines come from settings; their defaults are the
            // five built-in feeds and three headlines, so the block looks the way it always did.
            val feeds = BreakingNews.orderedFeeds(appPreferences.breakingNewsSources.get())
            val limit = appPreferences.breakingNewsLimit.get()

            val report = breakingNews.report(feeds = feeds, limit = limit).getOrElse { error ->
                // The pass itself blew up (no answer at all): there is no list of failed addresses
                // to print, so the line says how many feeds were asked and the error says the rest.
                CapyLog.info(
                    "breaking_news_fetch",
                    mapOf("feeds" to feeds.size, "failed" to NO_FAILED_FEEDS),
                )
                CapyLog.error(
                    "breaking_news_refresh",
                    error,
                    mapOf("feeds" to feeds.size),
                )
                return
            }

            CapyLog.info(
                "breaking_news_fetch",
                mapOf(
                    "feeds" to report.feeds,
                    "failed" to report.failedFeeds.joinToString(FAILED_SEPARATOR),
                ),
            )
            CapyLog.info(
                "breaking_news_result",
                mapOf("headlines" to report.headlines.size, "window" to report.window.label),
            )

            val headlines = translate(report.headlines)

            appPreferences.breakingNewsCache.set(encode(headlines))
            appPreferences.breakingNewsFetchedAt.set(now().toEpochMilli())
            _headlines.value = headlines

            titlePass?.afterRefresh()
        }
    }

    /** Why the pass did not go out: the owner switched the block off, or the cache is young. */
    private fun logSkip(reason: String) {
        CapyLog.info("breaking_news_skip", mapOf("reason" to reason))
    }

    /**
     * Translation needs a key, a configured provider and a target language; without them the titles
     * stay as the feeds wrote them.
     */
    private suspend fun translate(headlines: List<BreakingHeadline>): List<BreakingHeadline> {
        if (headlines.isEmpty() || !aiKeyStore.hasKey) {
            return headlines
        }

        val config = LlmConfig(
            endpoint = appPreferences.aiEndpoint.get(),
            model = appPreferences.aiModel.get(),
        )

        if (!config.isConfigured) {
            return headlines
        }

        // No target language picked: the headlines stay as the feeds wrote them.
        val target = appPreferences.translationTargetLanguage.get()

        if (target.isBlank()) {
            return headlines
        }

        val translated = translator.translate(headlines.map { it.title }, config, target)

        if (translated.size != headlines.size) {
            return headlines
        }

        return headlines.mapIndexed { index, headline -> headline.copy(title = translated[index]) }
    }

    private fun cached(): List<BreakingHeadline> {
        val raw = appPreferences.breakingNewsCache.get()

        if (raw.isBlank()) {
            return emptyList()
        }

        return runCatching { JSON.decodeFromString<List<CachedHeadline>>(raw) }
            .getOrElse { emptyList() }
            .map { it.toHeadline() }
    }

    private fun encode(headlines: List<BreakingHeadline>): String = JSON.encodeToString(
        headlines.map { headline ->
            CachedHeadline(
                id = headline.id,
                title = headline.title,
                url = headline.url,
                publisherName = headline.publisherName,
                publisherDomain = headline.publisherDomain,
                publishedAt = headline.publishedAt?.toInstant()?.toString(),
            )
        }
    )

    @Serializable
    private data class CachedHeadline(
        val id: String,
        val title: String,
        val url: String,
        val publisherName: String? = null,
        val publisherDomain: String? = null,
        val publishedAt: String? = null,
    ) {
        fun toHeadline(): BreakingHeadline = BreakingHeadline(
            id = id,
            title = title,
            url = url,
            publisherName = publisherName,
            publisherDomain = publisherDomain,
            publishedAt = publishedAt
                ?.let { runCatching { Instant.parse(it) }.getOrNull() }
                ?.atZone(ZoneOffset.UTC),
        )
    }

    companion object {
        const val REFRESH_INTERVAL_MILLIS = 15 * 60 * 1000L

        /** The two reasons a pass can be skipped, in the words of the journal line. */
        const val REASON_DISABLED = "disabled"
        const val REASON_FRESH = "fresh"

        /** Nothing failed: an empty `failed=` field, so the key is always there to read. */
        const val NO_FAILED_FEEDS = ""

        private const val FAILED_SEPARATOR = ","

        private val JSON = Json {
            ignoreUnknownKeys = true
        }
    }
}
