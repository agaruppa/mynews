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
import kotlinx.serialization.json.putJsonObject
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
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArticleTranslatorTest {
    private lateinit var database: Database
    private val server = FakeServer()
    private val budget = FakeBudget()

    private val client: OkHttpClient
        get() = OkHttpClient.Builder().addInterceptor(server).build()

    private val config = LlmConfig(endpoint = "https://api.example.com/v1", model = "test-model")

    private val twoBlocks = "<p>One</p><p>Two</p>"

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("777")
        server.reset()
        budget.reset()
    }

    @Test
    fun translatesEveryBlock() = runTest {
        server.respondWith { _, segments -> translated(segments) }

        val result = translator().translate(request(twoBlocks))

        assertEquals(expected = 2, actual = result.translated)
        assertEquals(expected = 2, actual = result.total)
        assertEquals(expected = 1, actual = requests())
        assertEquals(expected = null, actual = result.error)
        assertTrue(result.html.contains("t0"))
        assertTrue(result.html.contains("t1"))
    }

    @Test
    fun secondCallIsServedFromCache() = runTest {
        server.respondWith { _, segments -> translated(segments) }

        val first = translator().translate(request(twoBlocks))
        val second = translator().translate(request(twoBlocks))

        assertEquals(expected = 1, actual = first.requests)
        assertEquals(expected = 0, actual = second.requests)
        assertEquals(expected = 2, actual = second.translated)
        assertEquals(expected = 1, actual = requests())
    }

    @Test
    fun sameLanguageMakesNoRequest() = runTest {
        server.respondWith { _, segments -> translated(segments) }

        val result = translator().translate(
            request(twoBlocks, target = "en").copy(detectedLanguage = "en-GB")
        )

        assertEquals(expected = 0, actual = requests())
        assertEquals(expected = 0, actual = result.translated)
    }

    @Test
    fun unauthorizedStopsWithoutChangingTheArticle() = runTest {
        server.respondWith { _, _ -> 401 to """{"error":"invalid key"}""" }

        val result = translator().translate(request(twoBlocks))

        assertEquals(expected = TranslationError.UNAUTHORIZED, actual = result.error)
        assertEquals(expected = 0, actual = result.translated)
        assertEquals(expected = "<p>One</p><p>Two</p>", actual = result.html)
    }

    @Test
    fun networkErrorStops() = runTest {
        server.respondWith { _, _ -> throw IOException("timeout") }

        val result = translator().translate(request(twoBlocks))

        assertEquals(expected = TranslationError.NETWORK, actual = result.error)
        assertEquals(expected = 0, actual = result.translated)
    }

    @Test
    fun truncatedAnswerSplitsTheBatch() = runTest {
        val html = "<p>A</p><p>B</p><p>C</p><p>D</p>"

        server.respondWith { attempt, segments ->
            if (attempt == 1) {
                translated(segments.take(2), finishReason = "length")
            } else {
                translated(segments)
            }
        }

        val result = translator().translate(request(html))

        // 0.5.37: the answer cut at the token ceiling is not a partly usable list of blocks — the
        // client reports `finish_reason=length` and the batch of four is asked again as two batches
        // of two: the truncated request and the two halves (0.5.36 sent the cut answer to the same
        // retry as a server error, spent it on the same size, and lost the batch).
        assertEquals(expected = 4, actual = result.translated)
        assertEquals(expected = 3, actual = requests())
        assertEquals(expected = null, actual = result.error)
    }

    @Test
    fun garbageAnswerIsRetriedOnce() = runTest {
        server.respondWith { attempt, segments ->
            if (attempt == 1) {
                200 to completion("no json at all", "stop")
            } else {
                translated(segments)
            }
        }

        val result = translator().translate(request(twoBlocks))

        assertEquals(expected = 2, actual = requests())
        assertEquals(expected = 2, actual = result.translated)
        assertEquals(expected = null, actual = result.error)
    }

    @Test
    fun budgetStopsBeforeTheSecondBatch() = runTest {
        // 0.5.36: batches are smaller (MAX_SEGMENTS_PER_BATCH) and go out in parallel, so two full
        // batches of one block each are what a budget of one request allows. Both are the same size,
        // so the count of translated blocks is the same whichever of them the allowance let through.
        // 0.5.37: the first batch of an article is the small one (FIRST_BATCH_MAX_SEGMENTS blocks)
        // and it goes out alone, so a budget of one request translates exactly those blocks and
        // the rest of the article is refused.
        val size = ArticleTranslator.MAX_SEGMENTS_PER_BATCH
        val first = ArticleTranslator.FIRST_BATCH_MAX_SEGMENTS
        val html = (0 until size * 2).joinToString(separator = "") { "<p>word$it</p>" }

        budget.max = 1

        server.respondWith { _, segments -> translated(segments) }

        val result = translator().translate(request(html))

        assertEquals(expected = 1, actual = requests())
        assertEquals(expected = TranslationError.BUDGET, actual = result.error)
        assertEquals(expected = first, actual = result.translated)
        assertEquals(expected = size * 2, actual = result.total)
    }

    @Test
    fun interruptedTranslationResumesFromCache() = runTest {
        val html = (0..40).joinToString(separator = "") { "<p>word$it</p>" }

        // 0.5.36: the batches of a pass go out in parallel, so the failure is pinned to one batch
        // (the block that starts it) rather than to the number of the request: which request is the
        // second one is not a fact the test can know any more.
        server.respondWith { _, segments ->
            if (segments.any { it.html == "word8" }) throw IOException("connection lost")

            translated(segments)
        }

        val first = translator().translate(request(html))

        assertEquals(expected = TranslationError.NETWORK, actual = first.error)
        assertTrue(first.translated > 0, "the batches that came back must be kept")

        server.reset()
        server.respondWith { _, segments -> translated(segments) }

        val second = translator().translate(request(html))

        assertEquals(expected = 41, actual = second.translated)
        assertEquals(expected = null, actual = second.error)
        assertTrue(
            second.requests <= 4,
            "the blocks of the first pass must come from the cache, not from the model",
        )
    }

    @Test
    fun foreignTagInAnswerFallsBackToPlainText() = runTest {
        server.respondWith { _, segments ->
            val content = segments.joinToString(separator = ",", prefix = "[", postfix = "]") {
                """{"i":${it.index},"h":"<script>x</script>t${it.index}"}"""
            }

            200 to completion(content, "stop")
        }

        val result = translator().translate(request(twoBlocks))

        assertFalse(result.html.contains("<script"))
        assertEquals(expected = 2, actual = result.translated)
    }

    @Test
    fun titleIsTranslatedToo() = runTest {
        server.respondWith { _, segments -> translated(segments) }

        val result = translator().translate(request(twoBlocks).copy(title = "Title"))

        assertEquals(expected = 3, actual = result.total)
        assertEquals(expected = 3, actual = result.translated)
        assertEquals(expected = "t-1", actual = result.title)
    }

    @Test
    fun batchesRespectCountAndLengthLimits() {
        val many = (0..80).map { TranslationSegment(it, "word$it") }

        val batched = ArticleTranslator.batches(many)

        assertTrue(batched.all { it.size <= ArticleTranslator.MAX_SEGMENTS_PER_BATCH })
        assertEquals(expected = many.size, actual = batched.sumOf { it.size })
    }

    @Test
    fun firstBatchIsSmallAndGoesOutFirst() = runTest {
        // 0.5.37: twelve blocks. The small first batch takes the first four, goes out alone and
        // lands before the rest of the article is even asked for.
        val blocks = (0 until 12).joinToString(separator = "") { "<p>word$it</p>" }
        val progress = mutableListOf<TranslationProgress>()

        server.respondWith { _, segments -> translated(segments) }

        val result = translator().translate(request(blocks).copy(onProgress = { progress += it }))

        assertEquals(expected = 12, actual = result.translated)
        assertEquals(
            expected = ArticleTranslator.FIRST_BATCH_MAX_SEGMENTS,
            actual = progress.first().translated,
        )
        assertEquals(expected = 12, actual = progress.last().translated)
        assertEquals(
            expected = ArticleTranslator.FIRST_BATCH_MAX_SEGMENTS,
            actual = ArticleTranslator.batchesWithFirst((0 until 12).map { TranslationSegment(it, "word$it") })
                .first().size,
        )
    }

    @Test
    fun progressKeepsTheUntranslatedBlocksInTheirOwnWords() = runTest {
        val blocks = (0 until 12).joinToString(separator = "") { "<p>word$it</p>" }
        val progress = mutableListOf<TranslationProgress>()

        server.respondWith { _, segments -> translated(segments) }

        translator().translate(request(blocks).copy(onProgress = { progress += it }))

        val part = progress.first()

        assertTrue(part.translated < part.total)
        assertTrue(part.html.contains("t0"), "a translated block is in")
        assertTrue(part.html.contains("word11"), "a block not translated yet keeps its own words")
    }

    @Test
    fun firstBatchOfAnArticleIsCappedByCharacters() {
        // Four long blocks do not fit the first batch: one that would cross the ceiling starts the
        // next one, and the first batch is never empty.
        val long = List(5) { TranslationSegment(it, "x".repeat(400)) }

        val first = ArticleTranslator.firstBatch(long)

        assertEquals(expected = 2, actual = first.size)
        assertEquals(expected = 0, actual = first.first().index)
    }

    private fun translator() = ArticleTranslator(
        database = database,
        llmClient = LlmClient(client = client, apiKey = { "sk-test" }),
        budget = budget,
        configProvider = { config },
        now = { 1000L },
    )

    private fun request(html: String, target: String = "ru") = TranslationRequest(
        articleID = "article-1",
        title = "",
        html = html,
        targetLanguage = target,
    )

    private fun requests() = server.requests.size

    private fun translated(
        segments: List<TranslationSegment>,
        finishReason: String = "stop",
    ): Pair<Int, String> {
        val content = segments.joinToString(separator = ",", prefix = "[", postfix = "]") {
            """{"i":${it.index},"h":"t${it.index}"}"""
        }

        return 200 to completion(content, finishReason)
    }

    private fun completion(content: String, finishReason: String): String = buildJsonObject {
        putJsonArray("choices") {
            add(
                buildJsonObject {
                    put("finish_reason", finishReason)
                    putJsonObject("message") {
                        put("role", "assistant")
                        put("content", content)
                    }
                }
            )
        }
    }.toString()

    private class FakeBudget : TranslationBudget {
        var max: Int = 0
        private var used: Int = 0

        fun reset() {
            max = 0
            used = 0
        }

        override fun limit(): Int = max

        override fun consumed(): Int = used

        @Synchronized
        override fun tryConsume(chars: Int): Boolean {
            if (max > 0 && used >= max) return false

            used++

            return true
        }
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
