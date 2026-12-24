package com.capyreader.app.refresher

import android.app.Application
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.ai.AiKeyStore
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.logging.Logging
import com.jocmp.capy.logging.StdErrLogging
import com.jocmp.capy.news.BreakingHeadline
import com.jocmp.capy.news.BreakingNews
import com.jocmp.capy.news.BreakingNewsReport
import com.jocmp.capy.news.HeadlineTranslator
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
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
import java.time.ZonedDateTime

/**
 * P7: the pass over the headlines starts on every refresh path. Here is the rule itself, asked by
 * the planned refresh, the manual one and "important news" — plus the two promises around the
 * on-device model: no pass is queued while the download waits for Wi-Fi, and no pass at all when P1
 * answers "never".
 */
@RunWith(RobolectricTestRunner::class)
class TitleTranslationQueueTest {
    private val context get() = RuntimeEnvironment.getApplication() as Application

    private lateinit var appPreferences: AppPreferences

    private lateinit var journal: Journal

    @After
    fun tearDown() {
        CapyLog.install(StdErrLogging())

        // The Koin context is global and MainApplication.onCreate starts it for every Robolectric
        // test: a class that leaves it started breaks every later test.
        stopKoin()
    }

    @Before
    fun setUp() {
        journal = Journal()
        CapyLog.install(journal)

        appPreferences = AppPreferences(context).also { it.clearAll() }
        appPreferences.translationTrigger.set(TranslationTrigger.BACKGROUND)
        appPreferences.translationTargetLanguage.set("ru")
    }

    @Test
    fun `a manual refresh queues the pass over the headlines`() {
        assertEquals(TitlePassOutcome.QUEUED, queue().afterRefresh())
        assertEquals(1, queued)
    }

    @Test
    fun `important news queues the pass over the headlines`() = runTest {
        appPreferences.breakingNewsEnabled.set(true)

        val refresher = BreakingNewsRefresher(
            appPreferences = appPreferences,
            breakingNews = mockk {
                coEvery { report(any(), any()) } returns Result.success(
                    BreakingNewsReport(
                        headlines = listOf(
                            BreakingHeadline(
                                id = "one",
                                title = "Hello",
                                url = "https://example.com/one",
                                publisherName = null,
                                publisherDomain = null,
                                publishedAt = ZonedDateTime.parse("2026-11-22T10:00:00Z"),
                            )
                        ),
                        window = BreakingNewsReport.Window.FRESH,
                        feeds = BreakingNews.FEEDS.size,
                    )
                )
            },
            translator = mockk<HeadlineTranslator>(relaxed = true),
            aiKeyStore = AiKeyStore(context),
            titlePass = queue(),
        )

        refresher.refresh()

        assertEquals(1, queued)
    }

    @Test
    fun `on open queues the pass over the headlines`() {
        appPreferences.translationTrigger.set(TranslationTrigger.ON_OPEN)

        assertEquals(TitlePassOutcome.QUEUED, queue().afterRefresh())
        assertEquals(1, queued)
    }

    @Test
    fun `on the button queues the pass over the headlines`() {
        appPreferences.translationTrigger.set(TranslationTrigger.ON_BUTTON)

        assertEquals(TitlePassOutcome.QUEUED, queue().afterRefresh())
        assertEquals(1, queued)
    }

    @Test
    fun `the on-device engine queues without a chat-model key`() {
        appPreferences.translationTrigger.set(TranslationTrigger.ON_OPEN)

        queue().afterRefresh()

        assertEquals(1, queued)
        assertTrue("a pass ran on the on-device engine", journal.has("queued=true"))
        assertFalse("the key belongs to the chat model", journal.has("NO_KEY"))
    }

    @Test
    fun `the journal names the never answer with a word of its own`() {
        appPreferences.translationTrigger.set(TranslationTrigger.NEVER)

        queue().afterRefresh()

        assertTrue(journal.describe(), journal.has("queued=false why=OFF"))
    }

    @Test
    fun `no target language queues nothing and the journal says NO_TARGET`() {
        appPreferences.translationTargetLanguage.set("")

        assertEquals(TitlePassOutcome.NO_TARGET, queue().afterRefresh())
        assertEquals(0, queued)
        assertTrue(journal.describe(), journal.has("queued=false why=NO_TARGET"))
    }

    @Test
    fun `an engine this build lacks is read as the default one and the pass is queued`() {
        val engines = TranslationEngines(listOf(ChatModelEngine()))
        appPreferences.feedEngine.set(TranslationEngineOption.MLKIT)

        val outcome = TitleTranslationQueue(
            appPreferences = appPreferences,
            engines = engines,
            aiKeyStore = FakeKeyStorage(key = true),
            isOnWifi = { true },
            enqueue = { queued++ },
        ).also { it.afterRefresh() }.outcome()

        // 0.5.19: the stored engine is not in this build, so the default one is used instead of
        // leaving the headlines untranslated. The value itself is not migrated.
        assertEquals(TitlePassOutcome.QUEUED, outcome)
        assertEquals(TranslationEngineOption.MLKIT, appPreferences.storedFeedEngine)
        assertTrue(journal.describe(), journal.has("queued=true"))
    }

    @Test
    fun `a build with no engine at all is named in the journal`() {
        val engines = TranslationEngines(emptyList())
        appPreferences.feedEngine.set(TranslationEngineOption.MLKIT)

        val outcome = TitleTranslationQueue(
            appPreferences = appPreferences,
            engines = engines,
            aiKeyStore = FakeKeyStorage(key = true),
            isOnWifi = { true },
            enqueue = { queued++ },
        ).also { it.afterRefresh() }.outcome()

        assertEquals(TitlePassOutcome.NO_ENGINE, outcome)
        assertTrue(journal.describe(), journal.has("why=ENGINE_UNAVAILABLE"))
    }

    @Test
    fun `the never answer queues nothing`() {
        appPreferences.translationTrigger.set(TranslationTrigger.NEVER)

        assertEquals(TitlePassOutcome.OFF, queue().afterRefresh())
        assertEquals(0, queued)
    }

    @Test
    fun `a model still to be downloaded waits for wifi instead of knocking every fifteen minutes`() {
        appPreferences.translationModelPending.set(true)

        assertEquals(TitlePassOutcome.WAITING_MODEL, queue(onWifi = false).afterRefresh())
        assertEquals(0, queued)
    }

    @Test
    fun `a model that was never downloaded stops a pass on mobile data and says so`() {
        assertFalse("a fresh install has no model", appPreferences.translationModelDownloaded.get())

        assertEquals(TitlePassOutcome.WAITING_MODEL, queue(onWifi = false).afterRefresh())
        assertEquals(0, queued)
        assertTrue("the list reads this flag to show the message", appPreferences.translationModelPending.get())
    }

    @Test
    fun `a model that was never downloaded is fetched by the pass on wifi`() {
        assertEquals(TitlePassOutcome.QUEUED, queue(onWifi = true).afterRefresh())
        assertEquals(1, queued)
        assertFalse(appPreferences.translationModelPending.get())
    }

    @Test
    fun `a downloaded model translates on mobile data`() {
        appPreferences.translationModelDownloaded.set(true)

        assertEquals(TitlePassOutcome.QUEUED, queue(onWifi = false).afterRefresh())
        assertEquals(1, queued)
    }

    @Test
    fun `the waiting model is fetched once wifi is back`() {
        appPreferences.translationModelPending.set(true)

        assertEquals(TitlePassOutcome.QUEUED, queue(onWifi = true).afterRefresh())
        assertEquals(1, queued)
    }

    @Test
    fun `the chat model without a key queues nothing`() {
        val engines = TranslationEngines(listOf(ChatModelEngine()))

        val outcome = TitleTranslationQueue(
            appPreferences = appPreferences,
            engines = engines,
            aiKeyStore = FakeKeyStorage(key = false),
            isOnWifi = { true },
            enqueue = { queued++ },
        ).outcome()

        assertEquals(TitlePassOutcome.NO_KEY, outcome)
        assertEquals(0, queued)
    }

    private var queued = 0

    private fun queue(onWifi: Boolean = true): TitleTranslationQueue = TitleTranslationQueue(
        appPreferences = appPreferences,
        engines = TranslationEngines(listOf(OnDeviceEngine())),
        aiKeyStore = FakeKeyStorage(key = false),
        isOnWifi = { onWifi },
        enqueue = { queued++ },
    ).also { queued = 0 }

    /** The journal as the reader sees it: one line per event, `event key=value ...`. */
    private class Journal : Logging {
        private val lines = mutableListOf<String>()

        fun has(text: String): Boolean = lines.any { it.contains(text) }

        fun describe(): String = lines.joinToString(separator = "\n")

        override fun debug(event: String, data: Map<String, Any?>) = record(event, data)

        override fun info(event: String, data: Map<String, Any?>) = record(event, data)

        override fun warn(event: String, data: Map<String, String?>) = record(event, data)

        override fun error(event: String, error: Throwable, data: Map<String, Any?>) =
            record(event, data)

        private fun record(event: String, data: Map<String, Any?>) {
            lines += event + " " + data.entries.joinToString(separator = " ") { "${it.key}=${it.value}" }
        }
    }

    private class ChatModelEngine : TranslationEngine {
        override val engineTag: String = TranslationEngineOption.LLM.id

        override suspend fun translate(request: TranslationRequest): TranslationResult = TranslationResult(
            html = request.html,
            title = request.title,
            translated = 0,
            total = 0,
        )
    }

    private class OnDeviceEngine : TranslationEngine {
        override val engineTag: String = TranslationEngineOption.MLKIT.id

        override suspend fun translate(request: TranslationRequest): TranslationResult = TranslationResult(
            html = request.html,
            title = request.title,
            translated = 0,
            total = 0,
        )
    }

    private class FakeKeyStorage(private val key: Boolean) : AiKeyStorage {
        override val hasKey: Boolean
            get() = key

        override fun save(key: String) = Unit

        override fun read(): String? = null

        override fun delete() = Unit

        override fun masked(): String? = null
    }
}
