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

    @Test
    fun anEmptyAnswerTakesTheBlockOutOfTheArticle() = runTest {
        // 0.5.42: five blocks; the model answers `h: ""` for the fourth — "not part of the article".
        // The body's cap is 40% of 5 = 2 blocks, and the block is not one of the opening two, so the
        // fuse allows it: the block is gone from the merged html, the other four are in it and
        // translated, and the pass reports the block it left out.
        val html = "<p>One</p><p>Two</p><p>Three</p><p>Four</p><p>Five</p>"

        server.respondWith { _, segments -> translated(segments, empty = { it.html == "Four" }) }

        val result = translator().translate(request(html))

        assertFalse(result.html.contains("Four"), "the block the model called junk must be gone")
        assertFalse(result.html.contains("t3"), "a dropped block carries no translation")
        listOf("t0", "t1", "t2", "t4").forEach { marker ->
            assertTrue(result.html.contains(marker), "$marker must be in the article")
        }
        assertEquals(expected = setOf(3), actual = result.dropped)
        assertEquals(expected = 4, actual = result.translated)
        assertEquals(expected = null, actual = result.error)
    }

    @Test
    fun aDroppedBlockIsNotAskedAgainAndStaysOutOfTheNextPass() = runTest {
        // 0.5.42: the row of a dropped block is an OK row with an empty text. The next pass reads it,
        // asks nothing, and leaves the block out again — the advert never comes back.
        val html = "<p>One</p><p>Two</p><p>Three</p><p>Four</p>"

        server.respondWith { _, segments -> translated(segments, empty = { it.html == "Four" }) }

        val first = translator().translate(request(html))
        val second = translator().translate(request(html))

        assertEquals(expected = 1, actual = first.requests)
        assertEquals(expected = 0, actual = second.requests)
        assertEquals(expected = setOf(3), actual = second.dropped)
        assertFalse(second.html.contains("Four"))
        assertEquals(expected = 3, actual = second.translated)
    }

    @Test
    fun theHeadlineIsNeverDroppedEvenWhenTheModelEmptiesIt() = runTest {
        // 0.5.42: `h: ""` for the headline (i = -1) is not a drop. The title of the source stands,
        // every block of the body is translated and nothing is reported as dropped.
        server.respondWith { _, segments ->
            translated(segments) { segment -> segment.index == HtmlSegments.TITLE_INDEX }
        }

        val result = translator().translate(request(twoBlocks).copy(title = "Title"))

        assertEquals(expected = "Title", actual = result.title)
        assertTrue(result.html.contains("t0"))
        assertTrue(result.html.contains("t1"))
        assertTrue(result.dropped.isEmpty())
        assertEquals(expected = 2, actual = result.translated)
    }

    @Test
    fun theOpeningBlocksAreNeverDropped() = runTest {
        // 0.5.42: the first two blocks of the body are the opening of the article. A model that
        // empties them is refused per block — they keep their own words — while the advert further
        // down (block 5) is still left out: 1 drop of 6 blocks is inside the cap of 2.
        val html = (0 until 6).joinToString(separator = "") { "<p>word$it</p>" }
        val opening = setOf("word0", "word1", "word5")

        server.respondWith { _, segments -> translated(segments, empty = { it.html in opening }) }

        val result = translator().translate(request(html))

        assertEquals(expected = setOf(5), actual = result.dropped)
        assertTrue(result.html.contains("word0"), "the opening block keeps its own words")
        assertTrue(result.html.contains("word1"), "the opening block keeps its own words")
        assertFalse(result.html.contains("word5"), "the junk block is gone")
        assertFalse(result.html.contains("t0"), "a refused empty answer is not a translation")
        assertTrue(result.html.contains("t2"))
    }

    @Test
    fun aModelThatEmptiesTooMuchLeavesTheArticleWhole() = runTest {
        // 0.5.42: ten blocks, the model answers `h: ""` for all of them. That is not picking out
        // adverts, that is emptying the article: 8 droppable candidates against a cap of 4 (40% of
        // 10) trip the fuse, every drop is refused and the article keeps all its own words.
        val html = (0 until 10).joinToString(separator = "") { "<p>word$it</p>" }

        server.respondWith { _, segments -> translated(segments, empty = { true }) }

        val result = translator().translate(request(html))

        assertTrue(result.dropped.isEmpty(), "the fuse must refuse the whole set")
        (0 until 10).forEach { position ->
            assertTrue(result.html.contains("word$position"), "block $position must keep its words")
        }
        assertEquals(expected = 0, actual = result.translated)
        assertEquals(expected = null, actual = result.error)
    }

    @Test
    fun dropsUpToTheCapAreAllowedAndTheCapIsFortyPercent() = runTest {
        // 0.5.42: the same ten blocks with four empties — 40% exactly, which is inside the cap of 4:
        // the model may leave out up to the cap, never more.
        val html = (0 until 10).joinToString(separator = "") { "<p>word$it</p>" }
        val junk = setOf("word2", "word3", "word4", "word5")

        server.respondWith { _, segments -> translated(segments, empty = { it.html in junk }) }

        val result = translator().translate(request(html))

        assertEquals(expected = setOf(2, 3, 4, 5), actual = result.dropped)
        junk.forEach { word -> assertFalse(result.html.contains(word), "$word must be gone") }
        assertTrue(result.html.contains("t6"), "the block after the junk is translated")
        assertEquals(expected = 6, actual = result.translated)

        // One more empty would be more than the cap: the whole set is refused.
        val more = junk + "word6"

        server.reset()
        server.respondWith { _, segments -> translated(segments, empty = { it.html in more }) }

        val refused = translator().translate(request(html, target = "de"))

        assertTrue(refused.dropped.isEmpty())
        assertTrue(refused.html.contains("word2"))
    }

    @Test
    fun theFuseJudgesTheWholeArticleNotOneBatch() {
        // 0.5.42: the fuse is a pure function of the candidates and the body of the article.
        val body = (0 until 10).toList()

        assertEquals(
            expected = setOf(2, 3),
            actual = ArticleJunkGuard.drops(candidates = setOf(2, 3), bodyIndices = body),
        )
        // The opening two are refused; the two below them are not, and 2 is inside the cap of 4.
        assertEquals(
            expected = setOf(2, 3),
            actual = ArticleJunkGuard.drops(candidates = setOf(0, 1, 2, 3), bodyIndices = body),
        )
        assertEquals(
            expected = emptySet(),
            actual = ArticleJunkGuard.drops(
                candidates = setOf(2, 3, 4, 5, 6),
                bodyIndices = body,
            ),
        )
        assertEquals(
            expected = emptySet(),
            actual = ArticleJunkGuard.drops(
                candidates = setOf(HtmlSegments.TITLE_INDEX, 0, 1),
                bodyIndices = body,
            ),
        )
        assertEquals(
            expected = emptySet(),
            actual = ArticleJunkGuard.drops(candidates = setOf(1), bodyIndices = listOf(0, 1)),
        )
    }

    @Test
    fun theSystemPromptAsksForAnEmptyBlockAndNamesWhatIsNeverEmpty() = runTest {
        // 0.5.42: the cleanup travels in the translation request itself — no second request.
        server.respondWith { _, segments -> translated(segments) }

        translator().translate(request(twoBlocks).copy(title = "Title"))

        val prompt = server.requests
            .first()
            .let { request -> okio.Buffer().also { request.body?.writeTo(it) }.readUtf8() }

        assertTrue(prompt.contains("\\\"h\\\":\\\"\\\""), "the prompt must ask for an empty h")
        assertTrue(prompt.contains("cookie"), "the prompt must name a cookie banner")
        assertTrue(prompt.contains("Never leave out more than a third"), "the prompt carries the cap")
        assertTrue(prompt.contains("NEVER return an empty"), "the headline and opening are protected")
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
        empty: (TranslationSegment) -> Boolean = { false },
    ): Pair<Int, String> {
        val content = segments.joinToString(separator = ",", prefix = "[", postfix = "]") {
            val answer = if (empty(it)) "" else "t${it.index}"

            """{"i":${it.index},"h":"$answer"}"""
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
