package com.capyreader.app.refresher

import com.capyreader.app.ai.AiKeyStore
import com.capyreader.app.common.FileLogging
import com.capyreader.app.preferences.AppPreferences
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.logging.StdErrLogging
import com.jocmp.capy.news.BreakingNews
import com.jocmp.capy.news.HeadlineTranslator
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.TranslationBudget
import kotlinx.coroutines.CoroutineScope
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.Instant
import java.time.ZoneOffset

/**
 * The journal is the only way to see why the strip is empty: Android 15+ does not let the process
 * read its own logcat. Three lines are read back from the ring file itself, in the documented
 * `ISO-time level event key=value` shape.
 */
@RunWith(RobolectricTestRunner::class)
class BreakingNewsJournalTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val at = Instant.parse("2026-11-20T12:00:00Z")

    private lateinit var appPreferences: AppPreferences

    private lateinit var logging: FileLogging

    @Before
    fun setUp() {
        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
        }

        logging = FileLogging(
            filesDir = folder.root,
            now = { at },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        CapyLog.install(logging)
    }

    @After
    fun tearDown() {
        CapyLog.install(StdErrLogging())
        stopKoin()
    }

    @Test
    fun `a young cache skips the pass and writes why`() = runTest {
        appPreferences.breakingNewsFetchedAt.set(at.toEpochMilli())

        withContext(Dispatchers.IO) { refresher().refreshIfStale() }

        assertEquals(
            listOf("2026-11-20T12:00:00Z event=breaking_news_skip reason=fresh"),
            lines(),
        )
    }

    @Test
    fun `a switched-off block skips the pass and writes why`() = runTest {
        appPreferences.breakingNewsEnabled.set(false)

        withContext(Dispatchers.IO) {
            refresher().refreshIfStale()
            refresher().refresh()
        }

        assertEquals(
            listOf(
                "2026-11-20T12:00:00Z event=breaking_news_skip reason=disabled",
                "2026-11-20T12:00:00Z event=breaking_news_skip reason=disabled",
            ),
            lines(),
        )
    }

    @Test
    fun `the fetch line names the feed count and the address that failed`() = runTest {
        val failed = BreakingNews.FEEDS[1]

        server.fail(failed)
        BreakingNews.FEEDS.filterNot { it == failed }.forEach { feed ->
            server.respond(feed, rss("Volcano erupts on the island of Java", "Fri, 20 Nov 2026 11:30:00 GMT"))
        }

        withContext(Dispatchers.IO) { refresher().refresh() }

        assertTrue(
            "no fetch line in ${lines()}",
            lines().contains(
                "2026-11-20T12:00:00Z event=breaking_news_fetch feeds=5 failed=$failed"
            ),
        )
    }

    @Test
    fun `the result line names the count and the six-hour cut`() = runTest {
        BreakingNews.FEEDS.forEach { feed ->
            server.respond(feed, rss("Volcano erupts on the island of Java", "Fri, 20 Nov 2026 11:30:00 GMT"))
        }

        withContext(Dispatchers.IO) { refresher().refresh() }

        assertTrue(
            "no fetch line in ${lines()}",
            lines().contains(
                "2026-11-20T12:00:00Z event=breaking_news_fetch feeds=5 failed="
            ),
        )
        assertTrue(
            "no result line in ${lines()}",
            lines().contains(
                "2026-11-20T12:00:00Z event=breaking_news_result headlines=1 window=6h"
            ),
        )
    }

    @Test
    fun `the result line follows the strip into the day`() = runTest {
        BreakingNews.FEEDS.forEach { feed ->
            server.respond(feed, rss("Flooding closes the port", "Fri, 20 Nov 2026 02:00:00 GMT"))
        }

        withContext(Dispatchers.IO) { refresher().refresh() }

        assertTrue(
            "no result line in ${lines()}",
            lines().contains(
                "2026-11-20T12:00:00Z event=breaking_news_result headlines=1 window=24h"
            ),
        )
    }

    @Test
    fun `every line keeps the documented shape`() = runTest {
        BreakingNews.FEEDS.forEach { feed ->
            server.respond(feed, rss("Flooding closes the port", "Fri, 20 Nov 2026 02:00:00 GMT"))
        }

        withContext(Dispatchers.IO) { refresher().refresh() }

        val shape = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z (debug |warn |error )?event=[a-z_]+( [a-z]+=\S*)*$""")

        assertTrue(lines().isNotEmpty())
        lines().forEach { line ->
            assertTrue("line out of shape: $line", shape.matches(line))
        }
    }

    private fun lines(): List<String> = logging.file.readLines()

    private val server = Server()

    private fun refresher(): BreakingNewsRefresher = BreakingNewsRefresher(
        appPreferences = appPreferences,
        breakingNews = BreakingNews(
            client = OkHttpClient.Builder().addInterceptor(server).build(),
            now = { at.atZone(ZoneOffset.UTC) },
        ),
        translator = HeadlineTranslator(
            client = LlmClient(OkHttpClient()) { null },
            budget = NoBudget,
        ),
        aiKeyStore = AiKeyStore(RuntimeEnvironment.getApplication()),
        now = { at },
    )

    private fun rss(title: String, pubDate: String) = """
        <?xml version="1.0" encoding="utf-8"?>
        <rss version="2.0">
          <channel>
            <title>A feed</title>
            <item>
              <title>$title</title>
              <link>https://example.com/story</link>
              <pubDate>$pubDate</pubDate>
              <guid>$title</guid>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private inner class Server : Interceptor {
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

    private object NoBudget : TranslationBudget {
        override fun limit(): Int = 200

        override fun consumed(): Int = 0

        override fun tryConsume(chars: Int): Boolean = true
    }
}
