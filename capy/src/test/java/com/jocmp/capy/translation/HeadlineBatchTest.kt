package com.jocmp.capy.translation

import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.db.Database
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 0.5.37 regression: the list headlines stopped being translated in 0.5.36. The headline pass asks
 * the chat model through [ArticleTranslator] — the first line travels in `title`, the rest as one
 * paragraph each ([TitleBatch.html]) — and reads the answer back with [TitleBatch.parts]. This test
 * drives exactly that path with a DeepSeek-shaped answer: three headlines in one request, and one
 * headline on its own.
 */
class HeadlineBatchTest {
    private lateinit var database: Database
    private val server = FakeServer()

    private val client: OkHttpClient
        get() = OkHttpClient.Builder().addInterceptor(server).build()

    private val config = LlmConfig(endpoint = "https://api.deepseek.com/v1", model = "deepseek-chat")

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("h7")
        server.reset()
    }

    private fun translator() = ArticleTranslator(
        database = database,
        llmClient = LlmClient(client = client, apiKey = { "sk-test" }),
        budget = UnlimitedTranslationBudget,
        configProvider = { config },
        now = { 1000L },
    )

    @Test
    fun headlineBatchComesBackInParagraphs() = runTest {
        server.respondWith { _, segments -> translated(segments) }

        val lines = listOf("First headline", "Second headline", "Third headline")

        val result = translator().translate(
            TranslationRequest(
                articleID = "article-1",
                title = lines.first(),
                html = TitleBatch.html(lines.drop(1)),
                targetLanguage = "ru",
                detectedLanguage = "en",
            )
        )

        assertEquals(expected = null, actual = result.error)
        assertEquals(expected = 3, actual = result.translated)
        assertEquals(expected = "t-1", actual = result.title)
        assertEquals(
            expected = listOf("t0", "t1"),
            actual = TitleBatch.parts(result.html, expected = 2),
        )
    }

    @Test
    fun oneHeadlineAloneIsTranslated() = runTest {
        server.respondWith { _, segments -> translated(segments) }

        val result = translator().translate(
            TranslationRequest(
                articleID = "article-1",
                title = "First headline",
                html = "",
                targetLanguage = "ru",
                detectedLanguage = "en",
            )
        )

        assertEquals(expected = null, actual = result.error)
        assertEquals(expected = 1, actual = result.translated)
        assertEquals(expected = 1, actual = result.total)
        assertEquals(expected = "t-1", actual = result.title)
        assertTrue(result.html.isEmpty(), "a headline request carries no body")
    }

    @Test
    fun theAnswerToAHeadlineBatchIsWhatTheListShows() = runTest {
        // The chat model answers with markdown fences, which is what a real provider does.
        server.respondWith { _, segments ->
            200 to completion(
                "```json\n" + segments.joinToString(separator = ",", prefix = "[", postfix = "]") {
                    """{"i":${it.index},"h":"T:${it.html}"}"""
                } + "\n```",
                "stop",
            )
        }

        val result = translator().translate(
            TranslationRequest(
                articleID = "article-1",
                title = "First headline",
                html = TitleBatch.html(listOf("Second headline", "Third headline")),
                targetLanguage = "ru",
                detectedLanguage = "en",
            )
        )

        assertEquals(expected = 3, actual = result.translated)
        assertEquals(expected = "T:First headline", actual = result.title)
        val parts = TitleBatch.parts(result.html, expected = 2)
        assertNotNull(parts)
        assertEquals(expected = listOf("T:Second headline", "T:Third headline"), actual = parts)
    }

    @Test
    fun noMaxTokensFieldIsSentUnasked() = runTest {
        // 0.5.36 sent `max_tokens: 4096` on every request because the client defaulted it; a model
        // whose answer spends tokens on reasoning was cut at that ceiling, the batch failed and the
        // headlines of the list were never translated. 0.5.37 sends the field only when asked.
        server.respondWith { _, segments -> translated(segments) }

        translator().translate(
            TranslationRequest(
                articleID = "article-1",
                title = "First headline",
                html = TitleBatch.html(listOf("Second headline")),
                targetLanguage = "ru",
                detectedLanguage = "en",
            )
        )

        val body = Buffer().also { server.requests.first().body?.writeTo(it) }.readUtf8()

        assertTrue(body.contains("messages"), "the request is a chat completion")
        assertTrue(!body.contains("max_tokens"), "no ceiling is asked for unasked: $body")
    }

    @Test
    fun aHeadlineBatchCutAtTheCeilingIsAskedAgainInHalves() = runTest {
        // finish_reason=length on a batch of three: the batch is split in halves instead of the
        // whole request being lost as a server error.
        server.respondWith { attempt, segments ->
            if (attempt == 1) 200 to completion("""[{"i":-1,"h":"t-1"}]""", "length") else translated(segments)
        }

        val result = translator().translate(
            TranslationRequest(
                articleID = "article-1",
                title = "First headline",
                html = TitleBatch.html(listOf("Second headline", "Third headline")),
                targetLanguage = "ru",
                detectedLanguage = "en",
            )
        )

        assertEquals(expected = null, actual = result.error)
        assertEquals(expected = 3, actual = result.translated)
        assertEquals(expected = "t-1", actual = result.title)
    }

    private fun completion(content: String, finishReason: String): String = buildJsonObject {
        putJsonArray("choices") {
            add(
                buildJsonObject {
                    put("finish_reason", finishReason)
                    put(
                        "message",
                        buildJsonObject {
                            put("role", "assistant")
                            put("content", content)
                        },
                    )
                }
            )
        }
    }.toString()

    private fun translated(segments: List<TranslationSegment>): Pair<Int, String> {
        val content = segments.joinToString(separator = ",", prefix = "[", postfix = "]") {
            """{"i":${it.index},"h":"t${it.index}"}"""
        }

        return 200 to completion(content, "stop")
    }

    private class FakeServer : Interceptor {
        val requests = mutableListOf<Request>()

        private var handler: (attempt: Int, segments: List<TranslationSegment>) -> Pair<Int, String> =
            { _, _ -> 500 to "" }

        fun reset() {
            requests.clear()
            handler = { _, _ -> 500 to "" }
        }

        fun respondWith(
            block: (attempt: Int, segments: List<TranslationSegment>) -> Pair<Int, String>
        ) {
            handler = block
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()

            requests.add(request)

            val segments = segmentsFrom(request)
            val (status, body) = handler(requests.size, segments)

            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        private fun segmentsFrom(request: Request): List<TranslationSegment> {
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()

            return try {
                val content = Json
                    .parseToJsonElement(body)
                    .jsonObject["messages"]
                    ?.jsonArray
                    ?.last()
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonPrimitive
                    ?.content
                    ?: return emptyList()

                Json
                    .parseToJsonElement(content)
                    .jsonObject["segments"]
                    ?.let { it as JsonArray }
                    ?.map { element ->
                        val item = element.jsonObject

                        TranslationSegment(
                            index = item["i"]?.jsonPrimitive?.content?.toInt() ?: 0,
                            html = item["h"]?.jsonPrimitive?.content.orEmpty(),
                        )
                    }
                    ?: emptyList()
            } catch (e: Throwable) {
                emptyList()
            }
        }
    }
}
