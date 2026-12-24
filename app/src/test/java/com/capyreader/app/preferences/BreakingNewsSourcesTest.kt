package com.capyreader.app.preferences

import com.capyreader.app.ai.AiKeyStore
import com.capyreader.app.refresher.BreakingNewsRefresher
import com.capyreader.app.refresher.TitlePassOutcome
import com.capyreader.app.refresher.TitleTranslationQueue
import com.jocmp.capy.news.BreakingNews
import com.jocmp.capy.news.HeadlineTranslator
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.TranslationBudget
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.Instant
import java.time.ZoneOffset

/**
 * P15: the sources and the count of the pinned strip are the owner's, not the code's.
 *
 * The default is the five built-in feeds and three headlines — what the strip showed before it
 * became editable. Unticking a feed takes its headlines away; a subscription of the owner's own
 * brings its headlines in; one headline and ten headlines are different numbers; the switch turns
 * the strip off without touching the article list; and a refresh still queues the pass over the
 * headlines (P7).
 */
@RunWith(RobolectricTestRunner::class)
class BreakingNewsSourcesTest {
    private val now = Instant.parse("2026-11-20T12:00:00Z")

    private lateinit var appPreferences: AppPreferences

    private val google = BreakingNews.FEEDS[0]
    private val bbc = BreakingNews.FEEDS[1]

    private val ownSubscription = "https://my.example.com/feed.xml"

    @Before
    fun setUp() {
        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
        }
    }

    @After
    fun tearDown() {
        // The Koin context is global: a class that leaves it started breaks every later test.
        stopKoin()
    }

    @Test
    fun `the five built-in feeds are the sources out of the box`() {
        assertEquals(BreakingNews.FEEDS.toSet(), appPreferences.breakingNewsSources.get())
        assertEquals(
            "the built-in feeds keep their own order",
            BreakingNews.FEEDS,
            BreakingNews.orderedFeeds(appPreferences.breakingNewsSources.get()),
        )
        assertEquals(BreakingNews.LIMIT, appPreferences.breakingNewsLimit.get())
        assertEquals(3, appPreferences.breakingNewsLimit.get())
    }

    @Test
    fun `a feed taken out of the sources takes its headlines with it`() = runTest {
        val server = FeedServer(
            body = mapOf(
                google to feed("Google reports on the morning"),
                bbc to feed("Volcano erupts on the island of Java"),
            )
        )
        appPreferences.breakingNewsLimit.set(10)
        appPreferences.breakingNewsSources.set(setOf(google, bbc))

        val before = refreshed(server)

        assertEquals(
            setOf("Google reports on the morning", "Volcano erupts on the island of Java"),
            before.headlines.value.map { it.title }.toSet(),
        )

        appPreferences.breakingNewsSources.set(setOf(google))
        server.requested.clear()

        val after = refreshed(server)

        assertEquals(listOf("Google reports on the morning"), after.headlines.value.map { it.title })
        assertFalse("the feed that was taken out is not even asked", bbc in server.requested)
    }

    @Test
    fun `a subscription of the owner's own brings its headlines in`() = runTest {
        val server = FeedServer(
            body = mapOf(
                google to feed("Google reports on the morning"),
                ownSubscription to feed("My own channel says hello"),
            )
        )
        appPreferences.breakingNewsLimit.set(10)

        val before = refreshed(server)

        assertEquals(listOf("Google reports on the morning"), before.headlines.value.map { it.title })

        appPreferences.breakingNewsSources.set(setOf(google, ownSubscription))

        val after = refreshed(server)

        assertEquals(
            setOf("Google reports on the morning", "My own channel says hello"),
            after.headlines.value.map { it.title }.toSet(),
        )
    }

    @Test
    fun `a limit of one and a limit of ten give different numbers of headlines`() = runTest {
        val server = FeedServer(body = mapOf(google to feed(*TenHeadlines.toTypedArray())))
        appPreferences.breakingNewsSources.set(setOf(google))

        appPreferences.breakingNewsLimit.set(1)
        assertEquals(1, refreshed(server).headlines.value.size)

        appPreferences.breakingNewsLimit.set(10)
        assertEquals(10, refreshed(server).headlines.value.size)
    }

    @Test
    fun `the switch turns the strip off and asks nothing of the network`() = runTest {
        val server = FeedServer(body = mapOf(google to feed("Google reports on the morning")))
        appPreferences.breakingNewsEnabled.set(false)

        val refresher = refresher(server)

        withContext(Dispatchers.IO) { refresher.refresh() }

        assertTrue(refresher.headlines.value.isEmpty())
        assertTrue("no feed is read while the strip is off", server.requested.isEmpty())
        assertEquals("the article list's own state is not touched", "", appPreferences.breakingNewsCache.get())
    }

    @Test
    fun `a refresh of the strip still queues the pass over the headlines`() = runTest {
        val server = FeedServer(body = mapOf(google to feed("Google reports on the morning")))
        appPreferences.breakingNewsSources.set(setOf(google))

        val titlePass = mockk<TitleTranslationQueue>(relaxed = true) {
            every { afterRefresh() } returns TitlePassOutcome.QUEUED
        }

        val refresher = refresher(server, titlePass = titlePass)

        withContext(Dispatchers.IO) { refresher.refresh() }

        assertEquals(1, refresher.headlines.value.size)
        verify(exactly = 1) { titlePass.afterRefresh() }
    }

    private suspend fun refreshed(server: FeedServer): BreakingNewsRefresher =
        refresher(server).also { refresher ->
            withContext(Dispatchers.IO) { refresher.refresh() }
        }

    private fun refresher(
        server: FeedServer,
        titlePass: TitleTranslationQueue? = null,
    ): BreakingNewsRefresher = BreakingNewsRefresher(
        appPreferences = appPreferences,
        breakingNews = BreakingNews(
            client = OkHttpClient.Builder().addInterceptor(server).build(),
            now = { now.atZone(ZoneOffset.UTC) },
        ),
        translator = HeadlineTranslator(
            client = LlmClient(OkHttpClient()) { null },
            budget = NoBudget,
        ),
        aiKeyStore = AiKeyStore(RuntimeEnvironment.getApplication()),
        titlePass = titlePass,
        now = { now },
    )

    /** Answers the feeds it knows with their own body, every other request with 404. */
    private class FeedServer(private val body: Map<String, String>) : Interceptor {
        val requested = mutableListOf<String>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request: Request = chain.request()
            val url = request.url.toString()
            val answer = body[url]

            requested.add(url)

            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(if (answer == null) 404 else 200)
                .message("")
                .body((answer ?: "").toResponseBody("application/rss+xml".toMediaType()))
                .build()
        }
    }

    /** A fresh feed: [titles] are published minutes apart, recent enough to count as breaking news. */
    private fun feed(vararg titles: String): String {
        val items = titles.mapIndexed { index, title ->
            val minute = 59 - index

            """
            <item>
              <title>$title</title>
              <link>https://example.com/$index</link>
              <pubDate>Fri, 20 Nov 2026 11:$minute:00 GMT</pubDate>
              <guid>story-$index</guid>
            </item>
            """.trimIndent()
        }

        return """
            <?xml version="1.0" encoding="utf-8"?>
            <rss version="2.0">
              <channel>
                <title>A feed</title>
                ${items.joinToString(separator = "\n")}
              </channel>
            </rss>
        """.trimIndent()
    }

    private object NoBudget : TranslationBudget {
        override fun limit(): Int = 200

        override fun consumed(): Int = 0

        override fun tryConsume(chars: Int): Boolean = true
    }

    private companion object {
        /** Ten headlines that no two of which are the same story, so nothing is merged away. */
        val TenHeadlines = listOf(
            "Volcano erupts in Java",
            "Parliament passes the budget",
            "Storm warning for the coast",
            "Bond yields climb again",
            "Cabinet reshuffle announced",
            "Wildfire threatens the valley",
            "Team wins the championship",
            "Market rally continues",
            "New vaccine approved",
            "Border talks resume",
        )
    }
}
