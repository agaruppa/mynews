package com.jocmp.capy.news

import com.jocmp.capy.common.toDateTime
import com.jocmp.rssparser.RssParserBuilder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

data class ExternalHeadline(
    val title: String,
    val url: String,
    val publisher: String?,
    val publishedAt: ZonedDateTime?,
)

/**
 * M6's external tab: Bing News RSS. Nothing is stored — a headline is opened in the browser.
 *
 * Bing does not link to the publisher directly: `link` is a wrapper
 * `https://www.bing.com/news/apiclick.aspx?…&url=<percent-encoded publisher URL>&…`, so the real
 * address lives in the `url` query parameter and is the one shown and opened. When the wrapper
 * changes shape the wrapper itself is the fallback, so a row still opens something.
 */
class ExternalNewsSearch(
    private val client: OkHttpClient,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
) {
    private val parser = RssParserBuilder(
        callFactory = client.newBuilder()
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    ).build()

    private val mutex = Mutex()

    private var cache: CacheEntry? = null

    suspend fun search(query: String): Result<List<ExternalHeadline>> {
        val trimmed = query.trim()

        if (trimmed.isEmpty()) {
            return Result.success(emptyList())
        }

        mutex.withLock {
            val cached = cache

            if (cached != null && cached.matches(trimmed, now())) {
                return Result.success(cached.headlines)
            }

            return runCatching {
                val channel = parser.getRssChannel(url(trimmed))

                val headlines = channel.items.mapNotNull { item ->
                    val title = item.title?.trim().orEmpty()
                    val link = directURL(item.link)

                    if (title.isEmpty() || link == null) {
                        return@mapNotNull null
                    }

                    ExternalHeadline(
                        title = title,
                        url = link,
                        publisher = item.sourceName?.trim()?.takeIf { it.isNotEmpty() },
                        publishedAt = item.pubDate?.toDateTime,
                    )
                }.take(LIMIT)

                cache = CacheEntry(query = trimmed, headlines = headlines, fetchedAt = now())

                headlines
            }
        }
    }

    private fun url(query: String): String =
        "$ENDPOINT?q=${URLEncoder.encode(query, "UTF-8")}&format=RSS"

    private data class CacheEntry(
        val query: String,
        val headlines: List<ExternalHeadline>,
        val fetchedAt: ZonedDateTime,
    ) {
        fun matches(candidate: String, at: ZonedDateTime): Boolean =
            candidate == query && at.toInstant().toEpochMilli() - fetchedAt.toInstant().toEpochMilli() < CACHE_MILLIS
    }

    companion object {
        const val ENDPOINT = "https://www.bing.com/news/search"

        private const val LIMIT = 30

        private const val TIMEOUT_SECONDS = 15L

        private const val CACHE_MILLIS = 10 * 60 * 1000L

        /**
         * The publisher address behind Bing's `apiclick.aspx` wrapper, or the link itself when it
         * is already direct. Never null for a non-blank link: the wrapper is the fallback.
         */
        fun directURL(link: String?): String? {
            if (link.isNullOrBlank()) {
                return null
            }

            val uri = runCatching { URI(link) }.getOrNull() ?: return link

            if (!uri.host.orEmpty().endsWith("bing.com") || !uri.path.orEmpty().contains("apiclick")) {
                return link
            }

            val wrapped = uri.rawQuery
                ?.split("&")
                ?.firstOrNull { it.substringBefore("=") == "url" }
                ?.substringAfter("=", missingDelimiterValue = "")
                .orEmpty()

            if (wrapped.isEmpty()) {
                return link
            }

            return runCatching { URLDecoder.decode(wrapped, "UTF-8") }.getOrDefault(link)
        }
    }
}
