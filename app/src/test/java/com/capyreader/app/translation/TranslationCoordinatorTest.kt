package com.capyreader.app.translation

import android.app.Application
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.capyreader.app.preferences.TranslationEngineOption
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.ChatCompletion
import com.jocmp.capy.translation.HtmlSegments
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import com.jocmp.capy.translation.fragmentHash
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.koin.core.context.stopKoin
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 3B: the article can no longer lose its translation. When the picked engine refuses, the chain moves
 * on — the other online engine, then the on-device one, then the original with no error — and every
 * block a stand-in translated is cached under that stand-in's own tag.
 *
 * The online engines here are the real ones (Google with a fake transport, the chat model with a fake
 * client) over a real database, so the cache rows the chain leaves are the rows the app would leave.
 * The on-device engine is a stand-in that writes its rows the way ML Kit does: its own caching is
 * covered by the ML Kit tests.
 */
@RunWith(RobolectricTestRunner::class)
class TranslationCoordinatorTest {
    private lateinit var driver: SqlDriver
    private lateinit var database: Database
    private lateinit var records: TranslationRecords

    private val twoBlocks = "<p>One</p><p>Two</p>"

    @Before
    fun setUp() {
        driver = AndroidSqliteDriver(
            schema = Database.Schema,
            context = RuntimeEnvironment.getApplication() as Application,
            name = "p3b-coordinator-${UUID.randomUUID()}.db",
        )
        database = Database(driver)
        records = TranslationRecords(database)
    }

    @After
    fun tearDown() {
        stopKoin()
        driver.close()
    }

    @Test
    fun `google refusing moves the pass to the chat model and the blocks are cached as the model's`() = runBlocking {
        val chain = TranslationCoordinator(
            TranslationEngines(listOf(googleEngine(answer = { GoogleAnswer(code = 429) }), llmEngine()))
        )

        val outcome = chain.translate(TranslationEngineOption.GOOGLE, request(), ready = { true })

        assertEquals(ArticleTranslator.TAG, outcome.engineTag)
        assertEquals(FallbackReason.UNAVAILABLE, outcome.reason)
        assertTrue(outcome.standsIn)
        assertEquals(2, outcome.result.translated)
        assertNull("a translation by a stand-in is not an error for the reader", outcome.result.error)
        assertEquals(2, cacheRows(ArticleTranslator.TAG))
        assertEquals(0, cacheRows(GoogleGtxEngine.TAG))
    }

    @Test
    fun `a refused google is not asked again in the same session`() = runBlocking {
        val calls = AtomicInteger()

        val chain = TranslationCoordinator(
            TranslationEngines(
                listOf(
                    googleEngine(answer = { _ ->
                        calls.incrementAndGet()
                        GoogleAnswer(code = 429)
                    }),
                    llmEngine(),
                )
            )
        )

        chain.translate(TranslationEngineOption.GOOGLE, request(id = "a"), ready = { true })

        val afterFirst = calls.get()

        val second = chain.translate(TranslationEngineOption.GOOGLE, request(id = "b"), ready = { true })

        assertEquals("the refusal is remembered: google is not asked a second time", afterFirst, calls.get())
        assertEquals(ArticleTranslator.TAG, second.engineTag)
    }

    @Test
    fun `a model with no key falls through to the on-device engine`() = runBlocking {
        val engines = TranslationEngines(listOf(llmEngine(), deviceEngine()))

        val outcome = TranslationCoordinator(engines).translate(
            requested = TranslationEngineOption.LLM,
            request = request(),
            ready = { option -> option != TranslationEngineOption.LLM },
        )

        assertEquals(DEVICE_TAG, outcome.engineTag)
        assertEquals(FallbackReason.CONFIGURATION, outcome.reason)
        assertEquals(2, cacheRows(DEVICE_TAG))
    }

    @Test
    fun `nothing left in the chain returns the original without an error`() = runBlocking {
        val engines = TranslationEngines(
            listOf(
                googleEngine(answer = { GoogleAnswer(code = 429) }),
                llmEngine(answer = EMPTY_ANSWER),
                deviceEngine(refuse = true),
            )
        )

        val outcome = TranslationCoordinator(engines)
            .translate(TranslationEngineOption.GOOGLE, request(), ready = { true })

        assertEquals(0, outcome.result.translated)
        assertNull(outcome.engineTag)
        assertNull("the reader is not shown an error: the article is simply its own text", outcome.result.error)
        assertTrue(outcome.result.html.contains("One") && outcome.result.html.contains("Two"))
    }

    @Test
    fun `a stored manual is translated by google`() = runBlocking {
        val engines = TranslationEngines(
            listOf(googleEngine(), llmEngine())
        )

        val outcome = TranslationCoordinator(engines)
            .translate(TranslationEngineOption.MANUAL, request(), ready = { true })

        assertEquals(TranslationEngineOption.GOOGLE, engines.resolve(TranslationEngineOption.MANUAL))
        assertEquals(GoogleGtxEngine.TAG, outcome.engineTag)
        assertNull("the picked engine did the work, nothing stands in", outcome.reason)
        assertEquals(2, cacheRows(GoogleGtxEngine.TAG))
    }

    @Test
    fun `the allowance is spent once for a batch, by the characters of its blocks`() = runBlocking {
        val budget = CountingBudget(limit = 0)

        val outcome = TranslationCoordinator(
            TranslationEngines(listOf(googleEngine(budget = budget)))
        ).translate(TranslationEngineOption.GOOGLE, request(), ready = { true })

        assertEquals(2, outcome.result.translated)
        assertEquals("One and Two went out in one batch: three characters each", 6, budget.spent())
    }

    @Test
    fun `a limit of zero never refuses`() = runBlocking {
        val budget = CountingBudget(limit = 0, used = 5_000_000)

        val outcome = TranslationCoordinator(
            TranslationEngines(listOf(googleEngine(budget = budget)))
        ).translate(TranslationEngineOption.GOOGLE, request(), ready = { true })

        assertEquals(2, outcome.result.translated)
        assertNull(outcome.result.error)
    }

    @Test
    fun `a spent allowance moves the pass to the next engine`() = runBlocking {
        val budget = CountingBudget(limit = 5, used = 5)

        val chain = TranslationCoordinator(
            TranslationEngines(
                listOf(googleEngine(budget = budget), llmEngine())
            )
        )

        val outcome = chain.translate(TranslationEngineOption.GOOGLE, request(), ready = { true })

        assertEquals(ArticleTranslator.TAG, outcome.engineTag)
        assertEquals(FallbackReason.BUDGET, outcome.reason)
    }

    // --- helpers -----------------------------------------------------------

    private fun googleEngine(
        answer: (String) -> GoogleAnswer = { query -> GoogleAnswer(code = 200, body = googleBody(query)) },
        budget: TranslationBudget = CountingBudget(limit = 0),
    ) = GoogleGtxEngine(
        database = database,
        transport = GoogleTransport { query, _, _ -> answer(query) },
        budget = budget,
        throttle = GoogleThrottle(gapMillis = 0),
        retryDelay = { _ -> },
    )

    /** What Google answers for one batch: every part translated, joined by the same separator. */
    private fun googleBody(query: String): String {
        val piece = query.split("\n\n").joinToString("\n\n") { part -> "П:$part" }

        val escaped = piece
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")

        return "[[[\"$escaped\",\"\"]],null,\"en\"]"
    }

    /** The real chat-model engine. [answer] is what its client returns; an empty array is no answer. */
    private fun llmEngine(answer: String = answerFor("llm")): TranslationEngine {
        val client = mockk<LlmClient>(relaxed = true)

        every { client.withReadTimeout(any()) } returns client
        coEvery { client.chat(any(), any(), any()) } returns ChatCompletion(
            content = answer,
            finishReason = "stop",
        )

        return ArticleTranslator(
            database = database,
            llmClient = client,
            budget = CountingBudget(limit = 0),
            configProvider = { LlmConfig(endpoint = "https://api.example.com/v1", model = "test-model") },
            now = { 1000L },
        )
    }

    /** The blocks of the article, each answered with its own text plus [suffix]. */
    private fun answerFor(suffix: String): String =
        HtmlSegments.parse(html = twoBlocks, title = "").segments.joinToString(
            separator = ",",
            prefix = "[",
            postfix = "]",
        ) { segment -> """{"i":${segment.index},"h":"${segment.html}-$suffix"}""" }

    private fun deviceEngine(refuse: Boolean = false): TranslationEngine = object : TranslationEngine {
        override val engineTag: String = DEVICE_TAG

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            if (refuse) {
                return TranslationResult(
                    html = request.html,
                    title = request.title,
                    translated = 0,
                    total = 0,
                    error = TranslationError.LOCAL_MODEL,
                )
            }

            val segments = HtmlSegments.parse(html = request.html, title = request.title)
            val translations = segments.segments.associate { it.index to "${it.html}-$DEVICE_TAG" }

            segments.segments.forEach { segment ->
                records.upsert(
                    sourceHash = fragmentHash(segment.html),
                    targetLanguage = request.targetLanguage,
                    articleID = request.articleID,
                    translatedHTML = translations.getValue(segment.index),
                    engine = DEVICE_TAG,
                )
            }

            val merged = segments.merge(translations)

            return TranslationResult(
                html = merged.html,
                title = merged.title,
                translated = translations.size,
                total = segments.segments.size,
            )
        }
    }

    private fun request(id: String = ARTICLE_ID) = TranslationRequest(
        articleID = id,
        title = "",
        html = twoBlocks,
        targetLanguage = TARGET,
    )

    /** Rows the cache holds for this article's two blocks under [engine]. */
    private suspend fun cacheRows(engine: String): Int = records.findSegments(
        sourceHashes = listOf(fragmentHash("One"), fragmentHash("Two")),
        targetLanguage = TARGET,
        engine = engine,
    ).size

    private class CountingBudget(private val limit: Int, private var used: Int = 0) : TranslationBudget {
        fun spent(): Int = used

        override fun limit(): Int = limit

        override fun consumed(): Int = used

        override fun tryConsume(chars: Int): Boolean {
            if (limit > 0 && used >= limit) return false

            used += chars

            return true
        }
    }

    private companion object {
        const val ARTICLE_ID = "article-1"
        const val TARGET = "ru"
        const val DEVICE_TAG = "mlkit"

        /** An answer with no translation in it: the model replied, but said nothing. */
        const val EMPTY_ANSWER = "[]"

        /** Two blocks, one answer: the batch goes out joined by a blank line and comes back so. */
        const val BODY_ANSWER = """[[["One-ru\u000a\u000aTwo-ru","x"]]]"""
    }
}
