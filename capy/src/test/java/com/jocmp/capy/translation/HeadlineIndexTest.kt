package com.jocmp.capy.translation

import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.TranslationRecords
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
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** 0.5.39: the headline is the one segment sent with a negative index (HtmlSegments.TITLE_INDEX).
 *  A real provider renumbers the answer (0,1,2 for -1,0,1) or drops "i" altogether; the answer was
 *  matched on the index alone, so the title was never found and never cached, while the body was. */
class HeadlineIndexTest {
    private lateinit var database: Database
    private val server = AnsweringServer()
    private val config = LlmConfig(endpoint = "https://api.deepseek.com/v1", model = "deepseek-chat")

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("h9")
        server.reset()
    }

    private fun translator() = ArticleTranslator(
        database = database,
        llmClient = LlmClient(
            client = OkHttpClient.Builder().addInterceptor(server).build(),
            apiKey = { "sk-test" },
        ),
        budget = UnlimitedTranslationBudget,
        configProvider = { config },
        now = { 1000L },
    )

    @Test
    fun singleHeadlineAnsweredWithIndexZeroIsTranslatedAndCached() = runTest {
        server.respondWith { _, segments -> renumbered(segments) }

        val title = "Fed holds rates steady as inflation cools"

        val result = translator().translate(
            TranslationRequest(
                articleID = "article-1",
                title = title,
                html = "",
                targetLanguage = "ru",
                detectedLanguage = "en",
            )
        )

        assertEquals(null, result.error)
        assertEquals(1, result.translated, "a single headline answered with i=0 is an answer")
        assertEquals("FRs holds the rate", result.title)

        val cached = TranslationRecords(database).findByHashesAnyEngine(
            sourceHashes = listOf(fragmentHash(title)),
            targetLanguage = "ru",
            preferredEngine = "llm",
        )

        assertNotNull(cached[fragmentHash(title)], "the list looks the headline up by its hash")
    }

    @Test
    fun aHeadlineBatchAnsweredWithRenumberedIndicesIsReadInOrder() = runTest {
        server.respondWith { _, segments -> renumbered(segments) }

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

        assertEquals(null, result.error)
        assertEquals(3, result.translated)
        assertEquals("t-1", result.title)
        assertEquals(listOf("t0", "t1"), TitleBatch.parts(result.html, expected = 2))

        val cached = TranslationRecords(database).findByHashesAnyEngine(
            sourceHashes = lines.map(::fragmentHash),
            targetLanguage = "ru",
            preferredEngine = "llm",
        )

        lines.forEach { line -> assertNotNull(cached[fragmentHash(line)], "cached: $line") }
    }

    private fun completion(content: String): String =
        "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":" +
            "\"" + content.replace("\"", "\\\"") + "\"}}]}"

    private fun renumbered(segments: List<TranslationSegment>): Pair<Int, String> {
        val content = segments.mapIndexed { position, segment ->
            val answer = if (segment.index == HtmlSegments.TITLE_INDEX) {
                if (segments.size == 1) "FRs holds the rate" else "t-1"
            } else {
                "t${segment.index}"
            }
            "{\"i\":$position,\"h\":\"$answer\"}"
        }.joinToString(",", "[", "]")

        return 200 to completion(content)
    }

    private class AnsweringServer : Interceptor {
        private var handler: (Int, List<TranslationSegment>) -> Pair<Int, String> =
            { _, _ -> 500 to "" }

        fun reset() {
            handler = { _, _ -> 500 to "" }
        }

        fun respondWith(block: (Int, List<TranslationSegment>) -> Pair<Int, String>) {
            handler = block
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val (status, body) = handler(1, segmentsFrom(request))

            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        private fun segmentsFrom(request: Request): List<TranslationSegment> {
            val body = okio.Buffer().also { request.body?.writeTo(it) }.readUtf8()

            return try {
                val content = kotlinx.serialization.json.Json
                    .parseToJsonElement(body)
                    .let { it as kotlinx.serialization.json.JsonObject }
                    .get("messages")
                    .let { it as kotlinx.serialization.json.JsonArray }
                    .last()
                    .let { it as kotlinx.serialization.json.JsonObject }
                    .get("content")
                    .let { it as kotlinx.serialization.json.JsonPrimitive }
                    .content

                kotlinx.serialization.json.Json
                    .parseToJsonElement(content)
                    .let { it as kotlinx.serialization.json.JsonObject }
                    .get("segments")
                    .let { it as kotlinx.serialization.json.JsonArray }
                    .map { element ->
                        val item = element as kotlinx.serialization.json.JsonObject
                        TranslationSegment(
                            index = (item["i"] as? kotlinx.serialization.json.JsonPrimitive)
                                ?.content?.toInt() ?: 0,
                            html = (item["h"] as? kotlinx.serialization.json.JsonPrimitive)
                                ?.content.orEmpty(),
                        )
                    }
            } catch (e: Throwable) {
                emptyList()
            }
        }
    }
}
