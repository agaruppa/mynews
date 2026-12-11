package com.capyreader.app.preferences

import com.capyreader.app.ai.AiKeyStore
import com.capyreader.app.refresher.BreakingNewsRefresher
import com.jocmp.capy.news.BreakingNews
import com.jocmp.capy.news.HeadlineTranslator
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.TranslationBudget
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

@RunWith(RobolectricTestRunner::class)
class BreakingNewsPreferencesTest {
    private val fetchedAt = Instant.parse("2026-11-20T12:00:00Z")

    private var now = fetchedAt

    private lateinit var appPreferences: AppPreferences

    @Before
    fun setUp() {
        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
        }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `breaking news is on by default`() {
        assertTrue(appPreferences.breakingNewsEnabled.get())
        assertEquals("", appPreferences.breakingNewsCache.get())
        assertEquals(0L, appPreferences.breakingNewsFetchedAt.get())
    }

    @Test
    fun `the block reads all five built-in feeds by default`() {
        assertEquals(BreakingNews.FEEDS.toSet(), appPreferences.breakingNewsSources.get())
        assertEquals(BreakingNews.LIMIT, appPreferences.breakingNewsLimit.get())
    }

    @Test
    fun `switching the block off survives a restart`() {
        appPreferences.breakingNewsEnabled.set(false)

        val restarted = AppPreferences(RuntimeEnvironment.getApplication())

        assertFalse(restarted.breakingNewsEnabled.get())
    }

    @Test
    fun `the cache feeds the next start without a request`() = runTest {
        val first = refresher(appPreferences)

        withContext(Dispatchers.IO) { first.refresh() }

        assertEquals(1, first.headlines.value.size)
        assertTrue(appPreferences.breakingNewsFetchedAt.get() > 0)

        val restarted = AppPreferences(RuntimeEnvironment.getApplication())
        val second = refresher(restarted)

        assertEquals("Volcano erupts on the island of Java", second.headlines.value.single().title)
        assertFalse(second.isStale())
    }

    @Test
    fun `the cache goes stale after fifteen minutes`() = runTest {
        withContext(Dispatchers.IO) { refresher(appPreferences).refresh() }

        now = fetchedAt.plusSeconds(14 * 60)
        assertFalse(refresher(appPreferences, client = OkHttpClient()).isStale())

        now = fetchedAt.plusSeconds(15 * 60)
        assertTrue(refresher(appPreferences, client = OkHttpClient()).isStale())
    }

    private fun refresher(
        preferences: AppPreferences,
        client: OkHttpClient = client(),
    ): BreakingNewsRefresher = BreakingNewsRefresher(
        appPreferences = preferences,
        breakingNews = BreakingNews(client = client, now = { fetchedAt.atZone(ZoneOffset.UTC) }),
        translator = HeadlineTranslator(
            client = LlmClient(OkHttpClient()) { null },
            budget = NoBudget,
        ),
        aiKeyStore = AiKeyStore(RuntimeEnvironment.getApplication()),
        now = { now },
    )

    private fun client(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(FeedServer(body = feed))
        .build()

    /** Answers the first feed with [body] and everything else with 404. */
    private class FeedServer(private val body: String) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request: Request = chain.request()
            val matched = request.url.toString() == BreakingNews.FEEDS[0]

            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(if (matched) 200 else 404)
                .message("")
                .body((if (matched) body else "").toResponseBody("application/rss+xml".toMediaType()))
                .build()
        }
    }

    private val feed = """
        <?xml version="1.0" encoding="utf-8"?>
        <rss version="2.0">
          <channel>
            <title>A feed</title>
            <item>
              <title>Volcano erupts on the island of Java</title>
              <link>https://example.com/volcano</link>
              <pubDate>Fri, 20 Nov 2026 11:30:00 GMT</pubDate>
              <guid>volcano</guid>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private object NoBudget : TranslationBudget {
        override fun limit(): Int = 200

        override fun consumed(): Int = 0

        override fun tryConsume(chars: Int): Boolean = true
    }
}
