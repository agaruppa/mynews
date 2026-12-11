package com.jocmp.capy.news

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The strip is pinned, so the six-hour window is a preference and not a condition: six hours, then a
 * day, then the freshest of everything the feeds sent. The feeds are read at the same time, and the
 * report says which cut won and which addresses failed.
 */
class BreakingNewsWindowTest {
    private val now = ZonedDateTime.parse("2026-11-20T12:00:00Z")

    private val server = FeedServer()

    private val breakingNews = BreakingNews(
        client = OkHttpClient.Builder().addInterceptor(server).build(),
        now = { now },
    )

    /** The fetch really waits on a twenty-second timeout, so it runs on a real dispatcher. */
    private suspend fun report() = withContext(Dispatchers.IO) { breakingNews.report() }

    private suspend fun fetch() = withContext(Dispatchers.IO) { breakingNews.fetch() }

    @Test
    fun `six hours of news wins over the wider cuts`() = runTest {
        BreakingNews.FEEDS.forEach { feed ->
            feed(feed, item("Volcano erupts on the island of Java", "https://example.com/one", "Fri, 20 Nov 2026 08:00:00 GMT"))
        }
        feed(BreakingNews.FEEDS[1], item("Flooding closes the port", "https://example.com/two", "Fri, 20 Nov 2026 11:00:00 GMT"))

        val answer = report().getOrThrow()

        assertEquals(BreakingNewsReport.Window.FRESH, answer.window)
        assertEquals(listOf("Flooding closes the port", "Volcano erupts on the island of Java"), answer.headlines.map { it.title })
    }

    @Test
    fun `a quiet six hours falls back to the day`() = runTest {
        BreakingNews.FEEDS.forEach { feed ->
            feed(feed, item("Flooding closes the port", "https://example.com/one", "Fri, 20 Nov 2026 02:00:00 GMT"))
        }

        val answer = report().getOrThrow()

        assertEquals(BreakingNewsReport.Window.DAY, answer.window)
        assertEquals(listOf("Flooding closes the port"), answer.headlines.map { it.title })
    }

    @Test
    fun `a quiet day falls back to the freshest of everything`() = runTest {
        feed(
            BreakingNews.FEEDS[0],
            item("Fourth day story", "https://example.com/1", "Mon, 16 Nov 2026 08:00:00 GMT"),
            item("Third day story", "https://example.com/2", "Tue, 17 Nov 2026 08:00:00 GMT"),
        )
        feed(
            BreakingNews.FEEDS[1],
            item("Yesterday story", "https://example.com/3", "Thu, 19 Nov 2026 08:00:00 GMT"),
            item("Two days ago story", "https://example.com/4", "Wed, 18 Nov 2026 08:00:00 GMT"),
        )

        val answer = report().getOrThrow()

        assertEquals(BreakingNewsReport.Window.ALL, answer.window)
        assertEquals(BreakingNews.FALLBACK_LIMIT, answer.headlines.size)
        assertEquals(
            listOf("Yesterday story", "Two days ago story", "Third day story"),
            answer.headlines.map { it.title },
        )
    }

    @Test
    fun `the old entry point answers with the same fallback`() = runTest {
        feed(BreakingNews.FEEDS[0], item("Old but freshest", "https://example.com/1", "Sat, 14 Nov 2026 08:00:00 GMT"))

        val headlines = fetch().getOrThrow()

        assertEquals(listOf("Old but freshest"), headlines.map { it.title })
    }

    @Test
    fun `no news at all is an empty answer, not an error`() = runTest {
        val answer = report().getOrThrow()

        assertTrue(answer.headlines.isEmpty())
        assertEquals(BreakingNewsReport.Window.ALL, answer.window)
    }

    @Test
    fun `a failing feed is named in the report`() = runTest {
        val bbc = BreakingNews.FEEDS[1]

        server.fail(bbc)
        BreakingNews.FEEDS.filterNot { it == bbc }.forEach { feed ->
            feed(feed, item("Quiet night in the capital", "https://example.com/1", "Fri, 20 Nov 2026 11:00:00 GMT"))
        }

        val answer = report().getOrThrow()

        assertEquals(BreakingNews.FEEDS.size, answer.feeds)
        assertEquals(listOf(bbc), answer.failedFeeds)
        assertEquals(listOf("Quiet night in the capital"), answer.headlines.map { it.title })
    }

    /**
     * One slow feed used to eat the shared twenty-second budget while the rest waited their turn.
     * Every request now blocks until all five have arrived: read one after another, nothing would
     * arrive and [allArrived] stays false.
     */
    @Test
    fun `every feed is read at the same time`() = runTest {
        val arrive = CountDownLatch(BreakingNews.FEEDS.size)
        val allArrived = AtomicBoolean(false)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                arrive.countDown()
                allArrived.set(arrive.await(10, TimeUnit.SECONDS))
                respond(chain.request(), code = 500, body = "")
            }
            .build()

        val parallel = BreakingNews(client = client, now = { now })

        val answer = withContext(Dispatchers.IO) { parallel.report() }.getOrThrow()

        assertTrue(allArrived.get(), "the feeds were read one after another")
        assertEquals(BreakingNews.FEEDS.size, answer.failedFeeds.size)
    }

    private fun feed(feedURL: String, vararg items: String) {
        server.respond(feedURL, rss(*items))
    }

    private fun rss(vararg items: String) = """
        <?xml version="1.0" encoding="utf-8"?>
        <rss version="2.0">
          <channel>
            <title>A feed</title>
            ${items.joinToString("\n")}
          </channel>
        </rss>
    """.trimIndent()

    private fun item(title: String, link: String, pubDate: String) = """
        <item>
          <title>$title</title>
          <link>$link</link>
          <pubDate>$pubDate</pubDate>
          <guid>$link</guid>
        </item>
    """.trimIndent()

    private fun respond(request: Request, code: Int, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("")
        .body(body.toResponseBody("application/rss+xml".toMediaType()))
        .build()

    /** A stub feed server: answers by URL, so the order the feeds are read in does not matter. */
    private class FeedServer : Interceptor {
        private val responses = mutableMapOf<String, Pair<Int, String>>()

        fun respond(url: String, body: String) {
            responses[url] = 200 to body
        }

        fun fail(url: String) {
            responses[url] = 500 to ""
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request: Request = chain.request()
            val (code, body) = responses[request.url.toString()] ?: (404 to "")

            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body(body.toResponseBody("application/rss+xml".toMediaType()))
                .build()
        }
    }
}
