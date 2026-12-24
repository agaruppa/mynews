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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BreakingNewsTest {
    private val now = ZonedDateTime.parse("2026-11-20T12:00:00Z")

    private val google = BreakingNews.FEEDS[0]
    private val bbc = BreakingNews.FEEDS[1]
    private val alJazeera = BreakingNews.FEEDS[2]
    private val npr = BreakingNews.FEEDS[3]

    private val server = FeedServer()

    private val breakingNews = BreakingNews(
        client = OkHttpClient.Builder().addInterceptor(server).build(),
        now = { now },
    )

    /**
     * The block bounds a refresh with a twenty-second timeout; on the test scheduler that timeout is
     * virtual time and fires at once, so the fetch runs on a real dispatcher.
     */
    private suspend fun fetch() = withContext(Dispatchers.IO) { breakingNews.fetch() }

    @Test
    fun `freshest first, stale and future headlines dropped`() = runTest {
        feed(google, item("Google's third story of the day", "https://example.com/one", "Fri, 20 Nov 2026 09:00:00 GMT"))
        feed(bbc, item("Volcano erupts on the island of Java", "https://www.bbc.co.uk/news/world-1", "Fri, 20 Nov 2026 11:45:00 GMT"))
        feed(alJazeera, item("Old news nobody cares about", "https://www.aljazeera.com/news/1", "Fri, 20 Nov 2026 05:00:00 GMT"))
        feed(npr, item("A story ahead of its time", "https://www.npr.org/2026/11/20/1", "Fri, 20 Nov 2026 12:45:00 GMT"))

        val headlines = fetch().getOrThrow()

        assertEquals(listOf("Volcano erupts on the island of Java", "Google's third story of the day"), headlines.map { it.title })
    }

    @Test
    fun `caps the block at three headlines`() = runTest {
        feed(
            google,
            item("One", "https://example.com/1", "Fri, 20 Nov 2026 11:50:00 GMT"),
            item("Two", "https://example.com/2", "Fri, 20 Nov 2026 11:40:00 GMT"),
            item("Three", "https://example.com/3", "Fri, 20 Nov 2026 11:30:00 GMT"),
            item("Four", "https://example.com/4", "Fri, 20 Nov 2026 11:20:00 GMT"),
        )

        val headlines = fetch().getOrThrow()

        assertEquals(BreakingNews.LIMIT, headlines.size)
        assertEquals(listOf("One", "Two", "Three"), headlines.map { it.title })
    }

    @Test
    fun `the same story from two publishers is shown once`() = runTest {
        feed(
            bbc,
            item(
                title = "Tornado hits Toronto, two dead",
                link = "https://www.bbc.co.uk/news/world-2",
                pubDate = "Fri, 20 Nov 2026 11:00:00 GMT",
            )
        )
        feed(
            alJazeera,
            item(
                title = "Tornado hits Toronto; two feared dead",
                link = "https://www.aljazeera.com/news/2",
                pubDate = "Fri, 20 Nov 2026 11:30:00 GMT",
            )
        )

        val headlines = fetch().getOrThrow()

        assertEquals(1, headlines.size)
        assertEquals("Tornado hits Toronto; two feared dead", headlines.single().title)
        assertEquals("www.aljazeera.com · www.bbc.co.uk", headlines.single().publisherName)
        assertEquals("www.aljazeera.com", headlines.single().publisherDomain)
    }

    @Test
    fun `publisher name and domain come from the google source tag`() = runTest {
        feed(
            google,
            item(
                title = "Roof collapses at an airport terminal",
                link = "https://news.google.com/rss/articles/CBMiabc",
                pubDate = "Fri, 20 Nov 2026 11:00:00 GMT",
                source = "Example News",
                sourceUrl = "https://example.com/story?id=7",
            )
        )

        val headline = fetch().getOrThrow().single()

        assertEquals("Example News", headline.publisherName)
        assertEquals("example.com", headline.publisherDomain)
    }

    @Test
    fun `a failing feed does not break the others`() = runTest {
        server.fail(bbc)

        feed(alJazeera, item("Flooding closes the port", "https://www.aljazeera.com/news/3", "Fri, 20 Nov 2026 11:00:00 GMT"))

        val headlines = fetch().getOrThrow()

        assertEquals(listOf("Flooding closes the port"), headlines.map { it.title })
    }

    @Test
    fun `an unreadable DW feed is skipped while the rest stay`() = runTest {
        val dw = BreakingNews.FEEDS[4]

        server.respond(dw, "<rdf:RDF>broken")

        feed(npr, item("Quiet night in the capital", "https://www.npr.org/2026/11/20/2", "Fri, 20 Nov 2026 11:00:00 GMT"))

        val headlines = fetch().getOrThrow()

        assertEquals(listOf("Quiet night in the capital"), headlines.map { it.title })
    }

    @Test
    fun `an empty answer is an empty block, not an error`() = runTest {
        val headlines = fetch().getOrThrow()

        assertTrue(headlines.isEmpty())
    }

    @Test
    fun `similarity ignores word order and stop words`() {
        assertEquals(
            1.0,
            BreakingNews.similarity("Tornado hits Toronto, two dead", "Two dead as tornado hits Toronto"),
        )
        assertTrue(
            BreakingNews.similarity(
                "Tornado hits Toronto, two dead",
                "Storm batters Vancouver island",
            ) < BreakingNews.SIMILARITY_THRESHOLD
        )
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

    private fun item(
        title: String,
        link: String,
        pubDate: String,
        source: String? = null,
        sourceUrl: String? = null,
    ) = """
        <item>
          <title>$title</title>
          <link>$link</link>
          <pubDate>$pubDate</pubDate>
          <guid>$link</guid>
          ${sourceTag(source, sourceUrl)}
        </item>
    """.trimIndent()

    private fun sourceTag(source: String?, sourceUrl: String?): String {
        if (source == null || sourceUrl == null) {
            return ""
        }

        return """<source url="$sourceUrl">$source</source>"""
    }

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
