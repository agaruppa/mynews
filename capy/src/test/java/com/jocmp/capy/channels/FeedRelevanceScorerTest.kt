package com.jocmp.capy.channels

import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Before
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedRelevanceScorerTest {
    private val server = FakeServer()
    private var hasKey = true

    private val config = LlmConfig(endpoint = "https://api.example.com/v1", model = "test-model")

    private val candidates = listOf(
        FeedCandidate(title = "Android news", feedURL = "https://android.example.com/feed"),
        FeedCandidate(title = "Roofing weekly", feedURL = "https://roofs.example.com/rss"),
        FeedCandidate(title = "Local weather", feedURL = "https://weather.example.com/atom"),
    )

    @Before
    fun setup() {
        server.reset()
        hasKey = true
    }

    private fun scorer(): FeedRelevanceScorer = FeedRelevanceScorer(
        llmClient = LlmClient(OkHttpClient.Builder().addInterceptor(server).build(), { "sk-test" }),
        configProvider = { config },
        hasKey = { hasKey },
    )

    @Test
    fun withoutKeyNoRequestIsMade() = runTest {
        hasKey = false

        val ranked = scorer().rank(query = "roofing", candidates = candidates)

        assertEquals(expected = 0, actual = server.requests.size)
        assertEquals(
            expected = candidates,
            actual = ranked.map { it.candidate },
        )
        assertTrue(ranked.none { it.relevant })
        assertTrue(ranked.all { it.topic == null })
    }

    @Test
    fun withoutKeyTheScorerIsDisabled() {
        hasKey = false

        assertEquals(expected = false, actual = scorer().isEnabled())
    }

    @Test
    fun validReplyPutsRelevantFirstAndKeepsTopics() = runTest {
        server.respond {
            """[{"i":2,"topic":"roofing","relevant":true},{"i":0,"topic":"phones","relevant":false}]"""
        }

        val ranked = scorer().rank(query = "roofing", candidates = candidates)

        assertEquals(expected = 1, actual = server.requests.size)
        assertEquals(
            expected = listOf("Local weather", "Android news", "Roofing weekly"),
            actual = ranked.map { it.candidate.title },
        )
        assertEquals(expected = "roofing", actual = ranked.first().topic)
        assertTrue(ranked.first().relevant)
        assertEquals(expected = "phones", actual = ranked[1].topic)
        assertEquals(expected = false, actual = ranked[1].relevant)
        assertNull(ranked[2].topic)
    }

    @Test
    fun brokenReplyKeepsTheOriginalOrder() = runTest {
        server.respond { "sorry, I cannot help with that" }

        val ranked = scorer().rank(query = "roofing", candidates = candidates)

        assertEquals(
            expected = candidates,
            actual = ranked.map { it.candidate },
        )
        assertTrue(ranked.all { it.topic == null && !it.relevant })
    }

    @Test
    fun networkFailureKeepsTheOriginalOrder() = runTest {
        server.respond { throw IOException("offline") }

        val ranked = scorer().rank(query = "roofing", candidates = candidates)

        assertEquals(
            expected = candidates,
            actual = ranked.map { it.candidate },
        )
    }

    @Test
    fun emptyCandidateListMakesNoRequest() = runTest {
        val ranked = scorer().rank(query = "roofing", candidates = emptyList())

        assertTrue(ranked.isEmpty())
        assertEquals(expected = 0, actual = server.requests.size)
    }

    private class FakeServer : Interceptor {
        val requests = mutableListOf<Request>()

        private var handler: () -> String = { "" }

        fun reset() {
            requests.clear()
            handler = { "" }
        }

        fun respond(block: () -> String) {
            handler = block
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            requests.add(request)

            val content = handler()

            val body = """{"choices":[{"message":{"role":"assistant","content":${escape(content)}}}]}"""

            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        private fun escape(value: String): String {
            val quoted = buildString {
                append('"')

                value.forEach { char ->
                    when (char) {
                        '"' -> append("\\\"")
                        '\\' -> append("\\\\")
                        '\n' -> append("\\n")
                        else -> append(char)
                    }
                }

                append('"')
            }

            return quoted
        }
    }
}
