package com.capyreader.app.refresher

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationLanguages
import com.capyreader.app.preferences.TranslationWhen
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.Account
import com.jocmp.capy.Article
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.db.Database
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.ChatCompletion
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationError
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.net.URL
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.koin.core.context.stopKoin
import org.robolectric.RuntimeEnvironment

/**
 * M12: the background pass. It runs only for "in the background", it never re-sends a cached block,
 * it stops at the article and character caps, and an exhausted budget ends the pass instead of
 * letting it hammer the provider.
 */
@RunWith(RobolectricTestRunner::class)
class BackgroundTranslationWorkerTest {
    private lateinit var application: Application
    private lateinit var appPreferences: AppPreferences
    private lateinit var database: Database
    private lateinit var account: Account
    private lateinit var llmClient: LlmClient
    private lateinit var keyStorage: FakeKeyStorage

    private val articles = mutableMapOf<String, Article>()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)

        application = RuntimeEnvironment.getApplication()
        appPreferences = AppPreferences(application).also { it.clearAll() }
        database = Database(
            AndroidSqliteDriver(
                schema = Database.Schema,
                context = application,
                name = "m12-${UUID.randomUUID()}.db",
            )
        )

        appPreferences.translationTargetLanguage.set("ru")
        appPreferences.translationWhen.set(TranslationWhen.BACKGROUND)
        appPreferences.articleEngine.set(TranslationEngineOption.LLM)

        keyStorage = FakeKeyStorage()

        llmClient = mockk(relaxed = true)
        every { llmClient.withReadTimeout(any()) } returns llmClient
        coEvery { llmClient.chat(any(), any(), any()) } returns ChatCompletion(
            content = TRANSLATION_JSON,
            finishReason = "stop",
        )

        account = mockk(relaxed = true) {
            every { database } returns this@BackgroundTranslationWorkerTest.database
            every { source } returns Source.LOCAL
            every { savedSearches } returns flowOf(emptyList())
            every { unreadArticleIDs(any(), any(), any(), any(), any(), any(), any()) } answers {
                articles.keys.toList()
            }
            coEvery { findArticle(any()) } answers {
                articles[firstArg<String>()]
            }
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        stopKoin()
    }

    @Test
    fun `a refresh and a key are not enough - only the background setting runs a pass`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 3)

        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        val report = translator().run()

        assertEquals(0, report.articles)
        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `the manual engine and a missing key translate nothing`() = runTest {
        addArticles(count = 3)

        assertEquals(0, translator().run().articles)

        keyStorage.save("sk-test-abcd")
        appPreferences.articleEngine.set(TranslationEngineOption.MANUAL)

        assertEquals(0, translator().run().articles)
        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `the pass translates the pending articles`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 3)

        val report = translator().run()

        assertEquals(3, report.articles)
        assertNull(report.error)
        coVerify(exactly = 3) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `an already translated block costs no request`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 2)

        // The first article is in the cache; the second one still has to be translated.
        database.translation_segmentsQueries.upsert(
            sourceHash = com.jocmp.capy.translation.fragmentHash("body 0"),
            targetLanguage = "ru",
            articleID = "article-0",
            translatedHTML = "<p>тело 0</p>",
            engine = "llm",
            createdAt = 0L,
            status = "OK",
        )

        val report = translator().run()

        assertEquals(2, report.articles)
        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `a second pass over the same articles makes no request at all`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 3)

        translator().run()

        coVerify(exactly = 3) { llmClient.chat(any(), any(), any()) }

        val second = translator().run()

        assertEquals(3, second.articles)
        coVerify(exactly = 3) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `the pass stops at the article cap`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 25)

        val report = translator().run()

        assertEquals(BackgroundTranslator.MAX_ARTICLES, report.articles)
        coVerify(exactly = BackgroundTranslator.MAX_ARTICLES) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `the pass stops at the character cap`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 5, bodyLength = 19_000)

        val report = translator().run()

        assertEquals(3, report.articles)
        assertTrue(report.characters <= BackgroundTranslator.MAX_CHARACTERS)
        coVerify(exactly = 3) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `an exhausted budget ends the pass and it is not retried`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 3)

        val budget = FakeBudget(max = 1)

        val report = translator(budget).run()

        assertEquals(TranslationError.BUDGET, report.error)
        assertEquals(1, report.articles)
        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `a spent daily limit starts nothing`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 3)

        val report = translator(FakeBudget(max = 5, used = 5)).run()

        assertEquals(0, report.articles)
        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `all articles translates an article already in the target language`() = runTest {
        keyStorage.save("sk-test-abcd")
        addArticles(count = 2)

        // The detector says the article is Russian, the target is Russian too.
        appPreferences.translationLanguages.set(TranslationLanguages.ALL)

        val report = translator(detect = { "ru" }).run()

        assertEquals(2, report.articles)
        coVerify(exactly = 2) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `only other languages skips the article already in the target language`() = runTest {
        keyStorage.save("sk-test-abcd")
        // A body actually written in Cyrillic: the alphabet rule sends a Latin-only body to be
        // translated whatever the detector says about it, so the fixture has to be Russian.
        addArticles(count = 2, body = { index -> "новость номер $index" })

        val report = translator(detect = { "ru" }).run()

        assertEquals(0, report.articles)
        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
    }

    private fun addArticles(count: Int, bodyLength: Int = 0, body: ((Int) -> String)? = null) {
        (0 until count).forEach { index ->
            val id = "article-$index"
            val text = body?.invoke(index) ?: if (bodyLength > 0) {
                // Unique per article, otherwise the first translation is a cache hit for the rest.
                "x".repeat(bodyLength) + " $index"
            } else {
                "body $index"
            }

            articles[id] = Article(
                id = id,
                feedID = "feed-1",
                title = "",
                author = null,
                contentHTML = "<p>$text</p>",
                url = URL("https://example.com/$id"),
                summary = "",
                imageURL = null,
                updatedAt = ZonedDateTime.parse("2024-03-10T10:00:00Z"),
                publishedAt = ZonedDateTime.parse("2024-03-10T10:00:00Z"),
                read = false,
                starred = false,
            )
        }

        every { account.unreadArticleIDs(any(), any(), any(), any(), any(), any(), any()) } returns
            articles.keys.toList()
        coEvery { account.findArticle(any()) } answers { articles[firstArg<String>()] }
    }

    private fun translator(
        budget: TranslationBudget = FakeBudget(),
        detect: (String) -> String = { "en" },
    ) = BackgroundTranslator(
        account = account,
        appPreferences = appPreferences,
        engines = TranslationEngines(
            listOf(
                ArticleTranslator(
                    database = database,
                    llmClient = llmClient,
                    budget = budget,
                    configProvider = { LlmConfig(endpoint = ENDPOINT, model = MODEL) },
                )
            )
        ),
        budget = budget,
        aiKeyStore = keyStorage,
        detectLanguage = detect,
    )

    private class FakeBudget(private val max: Int = 0, private var used: Int = 0) : TranslationBudget {
        override fun limit(): Int = max

        override fun consumed(): Int = used

        override fun tryConsume(chars: Int): Boolean {
            if (max > 0 && used >= max) return false

            used++

            return true
        }
    }

    private class FakeKeyStorage : AiKeyStorage {
        private var key: String? = null

        override val hasKey: Boolean
            get() = key != null

        override fun save(key: String) {
            this.key = key.trim().ifEmpty { null }
        }

        override fun read(): String? = key

        override fun delete() {
            key = null
        }

        override fun masked(): String? = key?.let { "••••" + it.takeLast(4) }
    }

    companion object {
        private const val ENDPOINT = "https://api.example.com/v1"
        private const val MODEL = "deepseek-chat"
        private const val TRANSLATION_JSON = """[{"i":0,"h":"перевод"}]"""
    }
}
