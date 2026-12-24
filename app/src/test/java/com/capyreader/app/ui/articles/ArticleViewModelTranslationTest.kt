package com.capyreader.app.ui.articles

import android.app.Application
import android.os.Handler
import android.os.HandlerThread
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.notifications.NotificationHelper
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationLanguages
import com.capyreader.app.preferences.TranslationWhen
import com.capyreader.app.refresher.BackgroundTranslator
import com.capyreader.app.translation.TranslationEngines
import com.capyreader.app.translation.LanguageDetector
import com.jocmp.capy.Account
import com.jocmp.capy.Article
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.ChatCompletion
import com.jocmp.capy.translation.HtmlSegments
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.LlmMessage
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import com.jocmp.capy.translation.fragmentHash
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.net.URL
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.koin.core.context.stopKoin
import org.robolectric.RuntimeEnvironment

/**
 * M11: translation without a provider must not leave the app, nothing in the reader opens the
 * Google Translate window any more, and the automatic translation on open stays quiet unless
 * everything is set up.
 */
@RunWith(RobolectricTestRunner::class)
class ArticleViewModelTranslationTest {
    private lateinit var application: Application
    private lateinit var appPreferences: AppPreferences
    private lateinit var account: Account
    private lateinit var llmClient: LlmClient
    private lateinit var budget: TranslationBudget
    private lateinit var keyStorage: FakeKeyStorage
    private lateinit var database: Database
    private lateinit var languageDetector: LanguageDetector
    private lateinit var onDeviceEngine: FakeEngine

    private lateinit var mainLooperThread: HandlerThread

    private val article = Article(
        id = ARTICLE_ID,
        feedID = "feed-1",
        title = TITLE,
        author = null,
        contentHTML = "<p>$TITLE</p>",
        url = URL("https://example.com/a"),
        summary = "",
        imageURL = null,
        updatedAt = ZonedDateTime.parse("2024-03-10T10:00:00Z"),
        publishedAt = ZonedDateTime.parse("2024-03-10T10:00:00Z"),
        read = false,
        starred = false,
    )

    /** The same article written in the target language: the alphabet rule reads letters. */
    private val russianArticle: Article
        get() = article.copy(
            title = "Привет",
            contentHTML = "<p>Привет</p>",
            // copy() keeps the constructor defaults, so the body has to be copied too.
            content = "<p>Привет</p>",
        )

    @Before
    fun setUp() {
        // A real Looper thread, not [Dispatchers.Unconfined]: the product shows its UI effects
        // from [Dispatchers.Main] (the full-content error toast), and Unconfined ran that on the
        // IO worker, where Toast has no Looper to post to. That throw is uncaught by this test
        // and surfaced in whichever class ran next.
        mainLooperThread = HandlerThread("test-main").apply { start() }
        Dispatchers.setMain(Handler(mainLooperThread.looper).asCoroutineDispatcher())

        application = RuntimeEnvironment.getApplication()
        appPreferences = AppPreferences(application).also { it.clearAll() }
        database = Database(
            AndroidSqliteDriver(
                schema = Database.Schema,
                context = application,
                name = "m11-${UUID.randomUUID()}.db",
            )
        )

        keyStorage = FakeKeyStorage()
        languageDetector = mockk {
            every { detect(any()) } returns "en"
        }
        onDeviceEngine = FakeEngine(TranslationEngineOption.MLKIT.id)
        llmClient = mockk(relaxed = true)
        budget = mockk(relaxed = true) {
            every { limit() } returns 0
            every { consumed() } returns 0
            every { tryConsume(any()) } returns true
        }

        every { llmClient.withReadTimeout(any()) } returns llmClient
        coEvery { llmClient.chat(any(), any(), any()) } returns ChatCompletion(
            content = TRANSLATION_JSON,
            finishReason = "stop",
        )

        account = mockk(relaxed = true) {
            every { database } returns this@ArticleViewModelTranslationTest.database
            every { source } returns Source.LOCAL
            every { savedSearches } returns flowOf(emptyList())
            every { canSaveArticleExternally } returns mockk(relaxed = true) {
                every { stateIn(any()) } returns MutableStateFlow(false)
            }
            coEvery { findArticle(any()) } returns article
            coEvery { neighbors(any(), any(), any(), any(), any()) } returns (null to null)
            coEvery { markRead(any()) } returns Result.success(Unit)
        }

        // The page the extractor returns is the article's own text, so a test that does not care
        // about the difference reads the same as before the full-text fetch existed.
        coEvery { account.fetchFullContent(any()) } coAnswers {
            Result.success(firstArg<Article>().defaultContent)
        }

        appPreferences.translationTargetLanguage.set("ru")
        // Every case here exercises the chat model. This class binds a fake on-device engine, and
        // an on-device engine is now the default engine of the build it is bound in, so the chat
        // model has to be picked out loud.
        appPreferences.articleEngine.set(TranslationEngineOption.LLM)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        mainLooperThread.quitSafely()
        stopKoin()
    }

    @Test
    fun `translate without a key asks for the settings and opens nothing`() {
        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.article != null }

        viewModel.translateAsync()

        awaitUntil { viewModel.translationState == TranslationUiState.NOT_CONFIGURED }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `translate with an empty model is not configured`() {
        keyStorage.save("sk-test-abcd")
        appPreferences.aiEndpoint.set("https://api.deepseek.com/v1")
        appPreferences.aiModel.set("")

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.article != null }

        viewModel.translateAsync()

        awaitUntil { viewModel.translationState == TranslationUiState.NOT_CONFIGURED }

    }

    @Test
    fun `auto translate stays off while the when setting is off`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.OFF)

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.article != null }

        Thread.sleep(WAIT_STEP_MS)

        coVerify(exactly = 0) { account.fetchFullContent(any()) }
        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        assertEquals(Article.FullContentState.NONE, viewModel.article?.fullContent)
        assertEquals(TranslationUiState.NONE, viewModel.translationState)
    }

    @Test
    fun `auto translate does not translate before the full text arrives`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        val page = CompletableDeferred<Unit>()

        coEvery { account.fetchFullContent(any()) } coAnswers {
            page.await()
            Result.success("<p>$FULL_BODY</p>")
        }

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.article?.fullContent == Article.FullContentState.LOADING }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        assertEquals(TranslationUiState.NONE, viewModel.translationState)

        page.complete(Unit)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `auto translate fetches the full text before it translates`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        val prompts = slot<List<LlmMessage>>()

        coEvery { account.fetchFullContent(any()) } returns Result.success("<p>$FULL_BODY</p>")
        coEvery { llmClient.chat(any(), capture(prompts), any()) } returns translationOf(
            HtmlSegments.TITLE_INDEX to TRANSLATED_TITLE,
            0 to TRANSLATED_BODY,
        )

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        coVerifyOrder {
            account.fetchFullContent(any())
            llmClient.chat(any(), any(), any())
        }

        assertTrue(prompts.captured.last().content.contains(FULL_BODY))
        assertTrue(viewModel.article?.content.orEmpty().contains(TRANSLATED_BODY))
    }

    @Test
    fun `auto translate translates the whole body and not only the title`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        coEvery { account.fetchFullContent(any()) } returns
            Result.success("<p>$BODY_ONE</p><p>$BODY_TWO</p>")
        coEvery { llmClient.chat(any(), any(), any()) } returns translationOf(
            HtmlSegments.TITLE_INDEX to TRANSLATED_TITLE,
            0 to TRANSLATED_BODY_ONE,
            1 to TRANSLATED_BODY_TWO,
        )

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        val content = viewModel.article?.content.orEmpty()

        assertEquals(TRANSLATED_TITLE, viewModel.article?.title)
        assertTrue(content.contains(TRANSLATED_BODY_ONE))
        assertTrue(content.contains(TRANSLATED_BODY_TWO))
    }

    @Test
    fun `auto translate falls back to the feed text when the full text fails`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        coEvery { account.fetchFullContent(any()) } returns Result.failure(Exception("no page"))

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        // The fetch failed, so the article is translated from the feed's excerpt: the reader has
        // to say so instead of reporting a translated article.
        awaitUntil {
            viewModel.translationState == TranslationUiState.TRANSLATED_PARTIAL(fromExcerpt = true)
        }

        assertEquals(Article.FullContentState.ERROR, viewModel.article?.fullContent)
        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `the clean-up switches shape the text the translator is asked about`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)
        appPreferences.cleanupRelated.set(false)

        val prompts = slot<List<LlmMessage>>()

        coEvery { account.fetchFullContent(any()) } returns Result.success(
            "<p>$FULL_BODY</p><p>Second paragraph of the article body, long enough for the clean-up to have a budget.</p>" +
                "<div class=\"related-articles\"><a href=\"/more\">Read also: another story</a></div>"
        )
        coEvery { llmClient.chat(any(), capture(prompts), any()) } returns translationOf(
            HtmlSegments.TITLE_INDEX to TRANSLATED_TITLE,
            0 to TRANSLATED_BODY,
            1 to TRANSLATED_BODY_TWO,
            2 to "Другой материал",
        )

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        // The "read also" box stayed, because the owner turned that group off.
        assertTrue(prompts.captured.last().content.contains("Read also"))

        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `the clean-up takes the junk out of the opened article before the translation`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        val prompts = slot<List<LlmMessage>>()

        coEvery { account.fetchFullContent(any()) } returns Result.success(
            "<p>$FULL_BODY</p><p>Second paragraph of the article body, long enough for the clean-up to have a budget.</p>" +
                "<div class=\"related-articles\"><a href=\"/more\">Read also: another story</a></div>"
        )
        coEvery { llmClient.chat(any(), capture(prompts), any()) } returns translationOf(
            HtmlSegments.TITLE_INDEX to TRANSLATED_TITLE,
            0 to TRANSLATED_BODY,
            1 to TRANSLATED_BODY_TWO,
        )

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        // Defaults are on, so the box is gone before the model sees the article.
        assertFalse(prompts.captured.last().content.contains("Read also"))
        assertTrue(prompts.captured.last().content.contains(FULL_BODY))
    }

    @Test
    fun `the full text and the translation belong to the opened article alone`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        coEvery { account.findArticle(OTHER_ID) } returns otherArticle()

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        Thread.sleep(WAIT_STEP_MS)

        coVerify(exactly = 1) { account.fetchFullContent(match { it.id == ARTICLE_ID }) }
        coVerify(exactly = 0) { account.fetchFullContent(match { it.id == OTHER_ID }) }
        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `auto translate does not translate the same article twice after leaving it`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        coEvery { account.findArticle(OTHER_ID) } returns otherArticle()
        coEvery { account.findArticle(ARTICLE_ID) } returns article

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }

        viewModel.load(OTHER_ID)
        awaitUntil {
            viewModel.article?.id == OTHER_ID &&
                viewModel.translationState == TranslationUiState.TRANSLATED
        }

        coVerify(exactly = 2) { llmClient.chat(any(), any(), any()) }

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        Thread.sleep(WAIT_STEP_MS)

        coVerify(exactly = 2) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `auto translate runs once when it is on and configured`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
        assertNull(viewModel.translationEvent)
        assertEquals(TRANSLATED_TITLE, viewModel.article?.title)
    }

    @Test
    fun `auto translate spends nothing on a cached article`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        // Both segments carry the same text, so one cached block covers the article.
        database.translation_segmentsQueries.upsert(
            sourceHash = fragmentHash(TITLE),
            targetLanguage = "ru",
            articleID = ARTICLE_ID,
            translatedHTML = TRANSLATED_TITLE,
            engine = "llm",
            createdAt = 0L,
            status = "OK",
        )

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        verify(exactly = 0) { budget.tryConsume(any()) }
    }

    @Test
    fun `auto translate without a key keeps the original silently`() {
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.article != null }

        Thread.sleep(WAIT_STEP_MS)

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        assertEquals(TranslationUiState.NONE, viewModel.translationState)
        assertNull(viewModel.translationEvent)
    }

    @Test
    fun `auto translate with a spent allowance moves the pass to the on-device engine`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)
        every { budget.limit() } returns 5
        every { budget.consumed() } returns 5
        every { budget.tryConsume(any()) } returns false

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        // 3B: a spent allowance is one engine refusing, not the pass failing. The chain goes on to
        // the on-device engine, which costs no character, and the chat model is never asked.
        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `reopening the same article does not translate again`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        viewModel.load(ARTICLE_ID)
        Thread.sleep(WAIT_STEP_MS)

        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
    }

    private fun translationEngine() = ArticleTranslator(
        database = database,
        llmClient = llmClient,
        budget = budget,
        configProvider = {
            LlmConfig(
                endpoint = appPreferences.aiEndpoint.get(),
                model = appPreferences.aiModel.get(),
            )
        },
    )

    @Test
    fun `the when setting off makes no request even when everything is configured`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.OFF)

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.article != null }

        Thread.sleep(WAIT_STEP_MS)

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        assertEquals(TranslationUiState.NONE, viewModel.translationState)
    }

    @Test
    fun `a stored manual is read as the on-device engine and the article is translated`() {
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)
        // 0.5.18 and older offered "manual", and the value is still in the store: it must not mean
        // "translate with nothing" any more — it is read through the engine this build really has.
        appPreferences.articleEngine.set(TranslationEngineOption.MANUAL)

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { onDeviceEngine.calls == 1 }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        // Not migrated: the dead value stays in the store and is only read through `resolve`.
        assertEquals(TranslationEngineOption.MANUAL, appPreferences.storedArticleEngine)
    }

    @Test
    fun `the same language is left alone while only other languages is picked`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        // The article is already in the target language — written in its letters, not only called
        // so by the detector: a Latin-only body is not Russian and the alphabet rule says so.
        every { languageDetector.detect(any()) } returns "ru"
        coEvery { account.findArticle(any()) } returns russianArticle

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)
        awaitUntil { viewModel.article != null }

        viewModel.translateAsync()

        awaitUntil { viewModel.translationState == TranslationUiState.SAME_LANGUAGE }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `all articles translates an article already in the target language`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)
        appPreferences.translationLanguages.set(TranslationLanguages.ALL)

        every { languageDetector.detect(any()) } returns "ru"

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `the engine picked in the settings does the work`() {
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)
        appPreferences.articleEngine.set(TranslationEngineOption.MLKIT)

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { onDeviceEngine.calls == 1 }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
    }

    @Test
    fun `a translated title over an untouched body is an error and not a translated article`() {
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)
        appPreferences.articleEngine.set(TranslationEngineOption.MLKIT)

        // P8a: the on-device engine came back with the title and nothing of the body. The body it
        // hands back is the article own words, untouched: an engine puts its answer into the very
        // text nodes it was given, so a body it never reached comes back as it went.
        onDeviceEngine = FakeEngine(
            TranslationEngineOption.MLKIT.id,
            answer = TranslationResult(
                html = "<p>$TITLE</p>",
                title = TRANSLATED_TITLE,
                translated = 1,
                total = 2,
                bodyTranslated = 0,
                bodyTotal = 1,
            ),
        )

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState is TranslationUiState.ERROR }

        val state = viewModel.translationState as TranslationUiState.ERROR

        assertEquals(TranslationError.EMPTY_ANSWER, state.error)
    }

    @Test
    fun `a partly translated body is partial and not translated in full`() {
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)
        appPreferences.articleEngine.set(TranslationEngineOption.MLKIT)
        // 3B: every engine puts its answer back into the text nodes it was given, one block at a
        // time, so a partly translated body needs a body of more than one block to be partial.
        coEvery { account.findArticle(ARTICLE_ID) } returns article.copy(
            contentHTML = "<p>$BODY_ONE</p><p>$BODY_TWO</p>",
        )

        onDeviceEngine = FakeEngine(
            TranslationEngineOption.MLKIT.id,
            answer = TranslationResult(
                html = "<p>$TRANSLATED_BODY_ONE</p><p>$BODY_TWO</p>",
                title = TRANSLATED_TITLE,
                translated = 2,
                total = 3,
                error = TranslationError.LOCAL_MODEL,
                bodyTranslated = 1,
                bodyTotal = 2,
            ),
        )

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        awaitUntil {
            viewModel.translationState == TranslationUiState.TRANSLATED_PARTIAL(fromExcerpt = false)
        }
    }

    @Test
    fun `an engine this build does not have is read as the default one and does the work`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)
        // No on-device engine in this list, which is what the free build looks like: the stored
        // answer is read as the engine this build really has, instead of translating nothing.
        appPreferences.articleEngine.set(TranslationEngineOption.MLKIT)

        val viewModel = ArticleViewModel(
            account = account,
            appPreferences = appPreferences,
            application = application,
            notificationHelper = mockk<NotificationHelper>(relaxed = true),
            articleCutoff = ArticleSessionCutoff(),
            aiKeyStore = keyStorage,
            languageDetector = languageDetector,
            translationEngines = TranslationEngines(listOf(translationEngine())),
            translationBudget = budget,
            translationRecords = TranslationRecords(database = database),
        )

        viewModel.load(ARTICLE_ID)

        awaitUntil { viewModel.translationState == TranslationUiState.TRANSLATED }

        coVerify(exactly = 1) { llmClient.chat(any(), any(), any()) }
        assertEquals(TranslationEngineOption.MLKIT, appPreferences.storedArticleEngine)
    }

    @Test
    fun `a tap while the quiet pass runs is answered and the same language is reported`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        coEvery { account.findArticle(any()) } returns russianArticle

        val detecting = CountDownLatch(1)
        val released = CountDownLatch(1)

        every { languageDetector.detect(any()) } answers {
            detecting.countDown()
            released.await(WAIT_STEP_MS * 200, TimeUnit.MILLISECONDS)
            "ru"
        }

        val viewModel = buildViewModel()

        viewModel.load(ARTICLE_ID)

        // The quiet pass of the open is inside the detector, so it holds the one job slot.
        awaitUntil { detecting.count == 0L }

        viewModel.translateAsync()

        released.countDown()

        awaitUntil { viewModel.translationState == TranslationUiState.SAME_LANGUAGE }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        assertEquals(0L, cacheRows())
    }

    @Test
    fun `the quiet pass that opens after the tap leaves the same language alone`() {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.ON_OPEN)

        // Already in the target language, so both passes stop at the check and no engine is asked.
        // The first detection is the tap's, the second one is the quiet pass of the open.
        val detections = AtomicInteger(0)
        val quietDetecting = CountDownLatch(1)

        every { languageDetector.detect(any()) } answers {
            if (detections.getAndIncrement() == 1) {
                quietDetecting.countDown()
            }

            "ru"
        }

        // Without a link there is no page to fetch, so the tap is answered at once instead of
        // waiting for the whole article.
        coEvery { account.findArticle(any()) } returns russianArticle.copy(url = null)

        // The quiet pass of the open does not start before the cache lookup of the open returns.
        // Holding it there puts the pass strictly after the tap's answer, which is the order the
        // race of a loaded machine produces on its own.
        val cacheChecked = CountDownLatch(1)
        val answerGiven = CountDownLatch(1)

        val records = mockk<TranslationRecords> {
            coEvery { findByHashes(any(), any(), any()) } coAnswers {
                cacheChecked.countDown()
                answerGiven.await(WAIT_STEP_MS * 400, TimeUnit.MILLISECONDS)
                emptyMap()
            }
        }

        val viewModel = buildViewModel(records)

        viewModel.load(ARTICLE_ID)

        awaitUntil { cacheChecked.count == 0L }

        viewModel.translateAsync()

        awaitUntil { viewModel.translationState == TranslationUiState.SAME_LANGUAGE }

        // Let the tap's own pass return before the quiet one is let through: the ViewModel drops a
        // pass that would start while another one still runs, and this case is about the pass that
        // starts after it.
        Thread.sleep(WAIT_STEP_MS * 8)

        answerGiven.countDown()

        assertTrue(
            "the quiet pass of the open never started",
            quietDetecting.await(TIMEOUT_MS, TimeUnit.MILLISECONDS),
        )

        // The pass runs on the same language and has nothing to add: the answer the reader asked
        // for has to stay on screen.
        val settleUntil = System.currentTimeMillis() + SETTLE_MS

        while (System.currentTimeMillis() < settleUntil) {
            assertEquals(TranslationUiState.SAME_LANGUAGE, viewModel.translationState)
            Thread.sleep(WAIT_STEP_MS)
        }

        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        assertEquals(0, onDeviceEngine.calls)
    }

    @Test
    fun `the background pass leaves the same language alone and writes nothing`() = runBlocking {
        keyStorage.save("sk-test-abcd")
        configureProvider()
        appPreferences.translationWhen.set(TranslationWhen.BACKGROUND)

        coEvery { account.findArticle(ARTICLE_ID) } returns russianArticle

        every { account.unreadArticleIDs(any(), any(), any(), any(), any(), any(), any()) } returns
            listOf(ARTICLE_ID)

        val report = BackgroundTranslator(
            account = account,
            appPreferences = appPreferences,
            engines = TranslationEngines(listOf(translationEngine())),
            budget = budget,
            aiKeyStore = keyStorage,
            detectLanguage = { "ru" },
        ).run()

        assertEquals(0, report.articles)
        coVerify(exactly = 0) { llmClient.chat(any(), any(), any()) }
        assertEquals(0L, cacheRows())
    }

    /** The translation cache of this test's database: a same-language article may leave no row. */
    private fun cacheRows(): Long =
        database.translation_segmentsQueries.countAll().executeAsOne()

    private fun configureProvider() {
        appPreferences.aiEndpoint.set("https://api.deepseek.com/v1")
        appPreferences.aiModel.set("deepseek-chat")
    }

    private fun otherArticle() = article.copy(
        id = OTHER_ID,
        title = OTHER_TITLE,
        contentHTML = "<p>$OTHER_BODY</p>",
    )

    private fun translationOf(vararg translations: Pair<Int, String>): ChatCompletion {
        val segments = translations.joinToString(separator = ",", prefix = "[", postfix = "]") { segment ->
            """{"i":${segment.first},"h":"${segment.second}"}"""
        }

        return ChatCompletion(content = segments, finishReason = "stop")
    }

    private fun buildViewModel(
        translationRecords: TranslationRecords = TranslationRecords(database = database),
    ) = ArticleViewModel(
        account = account,
        appPreferences = appPreferences,
        application = application,
        notificationHelper = mockk<NotificationHelper>(relaxed = true),
        articleCutoff = ArticleSessionCutoff(),
        aiKeyStore = keyStorage,
        languageDetector = languageDetector,
        translationEngines = TranslationEngines(listOf(translationEngine(), onDeviceEngine)),
        translationBudget = budget,
        translationRecords = translationRecords,
    )

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS

        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(WAIT_STEP_MS)
        }

        throw AssertionError("condition not met in ${TIMEOUT_MS}ms")
    }

    private class FakeEngine(
        override val engineTag: String,
        private val answer: TranslationResult? = null,
    ) : TranslationEngine {
        var calls = 0
            private set

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            calls++

            return answer ?: TranslationResult(
                html = "<p>Полный текст статьи</p>",
                title = "Привет",
                translated = 1,
                total = 1,
            )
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
        private const val ARTICLE_ID = "art-1"
        private const val TITLE = "Hello"
        private const val TRANSLATED_TITLE = "Привет"
        private const val OTHER_ID = "art-2"
        private const val OTHER_TITLE = "Second article"
        private const val OTHER_BODY = "Body of the second article"
        private const val FULL_BODY = "Full body of the article"
        private const val BODY_ONE = "First paragraph of the body"
        private const val BODY_TWO = "Second paragraph of the body"
        private const val TRANSLATED_BODY = "Полный текст статьи"
        private const val TRANSLATED_BODY_ONE = "Первый абзац"
        private const val TRANSLATED_BODY_TWO = "Второй абзац"
        private const val TRANSLATION_JSON =
            """[{"i":-1,"h":"$TRANSLATED_TITLE"},{"i":0,"h":"$TRANSLATED_TITLE"}]"""
        private const val TIMEOUT_MS = 20_000L
        private const val SETTLE_MS = 500L
        private const val WAIT_STEP_MS = 25L
    }
}
