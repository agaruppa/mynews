package com.jocmp.capy.news

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mock.MockInterceptor
import okhttp3.mock.eq
import okhttp3.mock.get
import okhttp3.mock.rule
import okhttp3.mock.url
import org.junit.Test
import java.net.URLEncoder
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExternalNewsSearchTest {
    private val query = "roof leak"

    private val endpoint =
        "https://www.bing.com/news/search?q=${URLEncoder.encode(query, "UTF-8")}&format=RSS"

    private val feed = """
        <?xml version="1.0" encoding="utf-8"?>
        <rss version="2.0">
          <channel>
            <title>Bing: roof leak</title>
            <item>
              <title>Roof leak closes a Toronto arena</title>
              <link>https://www.bing.com/news/apiclick.aspx?ref=FexRss&amp;aid=1&amp;url=https%3A%2F%2Fexample.com%2Fstory%3Fid%3D7&amp;tid=abc</link>
              <description>Water came through the membrane.</description>
              <pubDate>Thu, 20 Nov 2026 10:00:00 GMT</pubDate>
              <source>Example News</source>
              <guid>one</guid>
            </item>
            <item>
              <title>A flat roof, repaired</title>
              <link>https://example.org/direct-story</link>
              <description>Direct link, no wrapper.</description>
              <pubDate>Thu, 20 Nov 2026 09:00:00 GMT</pubDate>
              <source>Other News</source>
              <guid>two</guid>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private val interceptor = MockInterceptor().apply {
        rule(get, url eq endpoint) {
            respond(feed, "application/rss+xml".toMediaType())
        }
    }

    private val client = OkHttpClient.Builder().addInterceptor(interceptor).build()

    @Test
    fun unwrapsBingWrapper() {
        val wrapped =
            "https://www.bing.com/news/apiclick.aspx?ref=FexRss&aid=1&url=https%3A%2F%2Fexample.com%2Fstory%3Fid%3D7&tid=abc"

        assertEquals("https://example.com/story?id=7", ExternalNewsSearch.directURL(wrapped))
    }

    @Test
    fun keepsDirectLinks() {
        assertEquals("https://example.org/story", ExternalNewsSearch.directURL("https://example.org/story"))
    }

    @Test
    fun fallsBackToTheWrapperWhenItHasNoUrl() {
        val broken = "https://www.bing.com/news/apiclick.aspx?ref=FexRss&tid=abc"

        assertEquals(broken, ExternalNewsSearch.directURL(broken))
    }

    @Test
    fun blankLinkIsNull() {
        assertNull(ExternalNewsSearch.directURL(null))
        assertNull(ExternalNewsSearch.directURL("  "))
    }

    @Test
    fun parsesHeadlinesWithDirectLinks() = runTest {
        val search = ExternalNewsSearch(client = client)

        val headlines = search.search(query).getOrThrow()

        assertEquals(2, headlines.size)
        assertEquals("Roof leak closes a Toronto arena", headlines[0].title)
        assertEquals("https://example.com/story?id=7", headlines[0].url)
        assertEquals("Example News", headlines[0].publisher)
        assertEquals("https://example.org/direct-story", headlines[1].url)
        assertEquals("Other News", headlines[1].publisher)
    }

    @Test
    fun blankQueryReturnsNothingWithoutACall() = runTest {
        val search = ExternalNewsSearch(client = client)

        assertEquals(emptyList(), search.search("   ").getOrThrow())
    }
}
