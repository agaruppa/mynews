package com.capyreader.app.translation

import android.app.Application
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationSegmentStatus
import com.jocmp.capy.translation.fragmentHash
import java.util.UUID
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * P9 on the body path: a block the cache has already settled is not translated again, and a block
 * skipped for its language is written down as such.
 *
 * Every case here runs with an endpoint nothing answers (`api.example.com`) and no mock server, so
 * a request that should not happen cannot quietly succeed: it would come back as a network error.
 * The budget is read as well — a segment closed by the cache spends nothing.
 */
@RunWith(RobolectricTestRunner::class)
class ArticleTranslatorCacheStatusTest {
    private lateinit var driver: SqlDriver
    private lateinit var database: Database
    private lateinit var records: TranslationRecords

    private val budget = CountingBudget()

    private val twoBlocks = "<p>One</p><p>Two</p>"

    @Before
    fun setUp() {
        driver = AndroidSqliteDriver(
            schema = Database.Schema,
            context = RuntimeEnvironment.getApplication() as Application,
            name = "p9-translator-${UUID.randomUUID()}.db",
        )
        database = Database(driver)
        records = TranslationRecords(database)
    }

    @After
    fun tearDown() {
        driver.close()

        // The Koin context is global: a class that leaves it started breaks every later test.
        stopKoin()
    }

    @Test
    fun `a body already in the target language is written down as SAME_LANGUAGE`() = runTest {
        val result = translator().translate(request(detectedLanguage = "en-GB", target = "en"))

        val cached = records.findSegments(
            sourceHashes = listOf(fragmentHash("One"), fragmentHash("Two")),
            targetLanguage = "en",
            engine = ArticleTranslator.TAG,
        )

        assertEquals(2, cached.size)
        assertTrue(cached.values.all { it.status == TranslationSegmentStatus.SAME_LANGUAGE })
        assertEquals("One", cached[fragmentHash("One")]?.translatedHTML)
        assertEquals("Two", cached[fragmentHash("Two")]?.translatedHTML)

        assertEquals(0, result.translated)
        assertEquals(0, budget.spent())
        assertNull(result.error)
    }

    @Test
    fun `a block the cache marked SAME_LANGUAGE is not sent to the engine`() = runTest {
        listOf("One", "Two").forEach { text ->
            records.upsert(
                sourceHash = fragmentHash(text),
                targetLanguage = "ru",
                articleID = ARTICLE_ID,
                translatedHTML = text,
                engine = ArticleTranslator.TAG,
                status = TranslationSegmentStatus.SAME_LANGUAGE,
            )
        }

        val result = translator().translate(request())

        assertEquals(2, result.cachedSame)
        assertEquals(0, result.cachedUnsupported)
        assertEquals(0, result.translated)
        assertEquals(0, budget.spent())
        assertNull("nothing was asked of the model", result.error)
    }

    @Test
    fun `a block the cache marked UNSUPPORTED is not sent to the engine`() = runTest {
        listOf("One", "Two").forEach { text ->
            records.upsert(
                sourceHash = fragmentHash(text),
                targetLanguage = "ru",
                articleID = ARTICLE_ID,
                translatedHTML = text,
                engine = ArticleTranslator.TAG,
                status = TranslationSegmentStatus.UNSUPPORTED,
            )
        }

        val result = translator().translate(request())

        assertEquals(2, result.cachedUnsupported)
        assertEquals(0, result.cachedSame)
        assertEquals(0, result.translated)
        assertEquals(0, budget.spent())
        assertNull("this engine cannot translate the blocks and is not asked", result.error)
        assertTrue("the blocks keep their own words", result.html.contains("One") && result.html.contains("Two"))
    }

    private fun translator() = ArticleTranslator(
        database = database,
        llmClient = LlmClient(client = OkHttpClient(), apiKey = { "sk-test" }),
        budget = budget,
        configProvider = { LlmConfig(endpoint = "https://api.example.com/v1", model = "test-model") },
        now = { 1000L },
    )

    private fun request(target: String = "ru", detectedLanguage: String? = null) =
        TranslationRequest(
            articleID = ARTICLE_ID,
            title = "",
            html = twoBlocks,
            targetLanguage = target,
            detectedLanguage = detectedLanguage,
        )

    private class CountingBudget : TranslationBudget {
        private var used = 0

        fun spent(): Int = used

        override fun limit(): Int = 0

        override fun consumed(): Int = used

        override fun tryConsume(chars: Int): Boolean {
            used += chars

            return true
        }
    }

    private companion object {
        const val ARTICLE_ID = "article-1"
    }
}
