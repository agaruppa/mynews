package com.capyreader.app.translation

import android.app.Application
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationTrigger
import com.jocmp.capy.db.Database
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.logging.Logging
import com.jocmp.capy.logging.StdErrLogging
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.TitleBatch
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import com.jocmp.capy.translation.TranslationSegmentStatus
import com.jocmp.capy.translation.fragmentHash
import java.util.UUID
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

/**
 * The load pass: the two lines of a list row — the headline and the excerpt under it — on the
 * on-device engine, without a chat-model key. Here is what the owner asked for: it translates when
 * ML Kit is the engine and no key is stored, it does nothing only under "never" — every other
 * mode translates the headlines too — a line already in the target language is left alone, and
 * the model is looked for
 * before the pass starts instead of after it hangs.
 */
@RunWith(RobolectricTestRunner::class)
class TitleTranslationWorkerTest {
    private val context get() = RuntimeEnvironment.getApplication() as Application

    private lateinit var appPreferences: AppPreferences

    private lateinit var journal: Journal

    private var driver: SqlDriver? = null

    @Before
    fun setUp() {
        journal = Journal()
        CapyLog.install(journal)

        appPreferences = AppPreferences(context).also { it.clearAll() }
        appPreferences.translationTargetLanguage.set("ru")
        // The headline pass follows every mode but "never"; a test about the mode sets its own.
        appPreferences.translationTrigger.set(TranslationTrigger.BACKGROUND)
    }

    @After
    fun tearDown() {
        driver?.close()
        driver = null

        CapyLog.install(StdErrLogging())

        // The Koin context is global: a class that leaves it started breaks every later test.
        stopKoin()
    }

    @Test
    fun `translates headlines with the on-device engine and no chat-model key`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(engine = engine, hasKey = false, titles = listOf("Hello", "World")).run()

        assertEquals(2, report.titles)
        assertEquals(listOf("Hello", "World"), engine.titles)
        assertTrue("the body must never be sent", engine.requests.all { it.html.isEmpty() })
    }

    @Test
    fun `an empty target language is not the system one and stops the pass`() = runTest {
        appPreferences.translationTargetLanguage.set("")
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(engine = engine, hasKey = false, titles = listOf("Hello")).run()

        assertEquals(0, report.titles)
        assertEquals(0, report.summaries)
        assertEquals(
            "an English headline must not count as translated just because the phone is English",
            0,
            report.sameLanguage,
        )
        assertTrue("nothing is sent without a target language", engine.requests.isEmpty())
        assertTrue(journal.describe(), journal.has("why=NO_TARGET"))
    }

    @Test
    fun `the picked language reaches the request as it was stored`() = runTest {
        appPreferences.translationTargetLanguage.set("ru")
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        translator(engine = engine, hasKey = false, titles = listOf("Hello")).run()

        assertEquals(listOf("ru"), engine.requests.map { it.targetLanguage })
    }

    @Test
    fun `the excerpt is translated in the same pass and asked for on its own`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello"),
            summaries = listOf("A one-line teaser"),
        ).run()

        assertEquals(1, report.titles)
        assertEquals(1, report.summaries)
        assertEquals(listOf("Hello", "A one-line teaser"), engine.titles)
        // Each line travels on its own: the engine caches a segment keyed by the hash of the text,
        // so the excerpt key is its own and cannot overwrite the headline of the same article.
        assertTrue(engine.requests.all { it.html.isEmpty() })
        assertTrue(
            "the headline and the excerpt are two cache keys",
            engine.titles.map(::fragmentHash).toSet().size == 2,
        )
    }

    @Test
    fun `an excerpt that repeats the headline is not asked for twice`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello"),
            summaries = listOf("Hello"),
        ).run()

        assertEquals(listOf("Hello"), engine.titles)
    }

    @Test
    fun `never translates nothing`() = runTest {
        appPreferences.translationTrigger.set(TranslationTrigger.NEVER)
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(engine = engine, hasKey = false, titles = listOf("Hello")).run()

        assertEquals(0, report.titles)
        assertTrue(engine.requests.isEmpty())
    }

    @Test
    fun `on open translates the headlines as well`() = runTest {
        appPreferences.translationTrigger.set(TranslationTrigger.ON_OPEN)
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(engine = engine, hasKey = false, titles = listOf("Hello")).run()

        assertEquals(1, report.titles)
        assertEquals(listOf("Hello"), engine.titles)
    }

    @Test
    fun `on the button translates the headlines as well`() = runTest {
        appPreferences.translationTrigger.set(TranslationTrigger.ON_BUTTON)
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(engine = engine, hasKey = false, titles = listOf("Hello")).run()

        assertEquals(1, report.titles)
        assertEquals(listOf("Hello"), engine.titles)
    }

    @Test
    fun `a headline already in the target language is skipped`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Привет", "Hello"),
            detect = { text -> if (text == "Привет") "ru" else "en" },
        ).run()

        assertEquals(1, report.sameLanguage)
        assertEquals(listOf("Hello"), engine.titles)
    }

    @Test
    fun `a line the cache marked SAME_LANGUAGE is closed without the detector`() = runTest {
        val records = records()

        records.upsert(
            sourceHash = fragmentHash("Привет"),
            targetLanguage = "ru",
            articleID = "article-0",
            translatedHTML = "Привет",
            engine = TranslationEngineOption.MLKIT.id,
            status = TranslationSegmentStatus.SAME_LANGUAGE,
        )

        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Привет"),
            detect = { throw AssertionError("the detector must not be asked for a cached line") },
            records = records,
        ).run()

        assertEquals(1, report.cachedSame)
        assertEquals(0, report.sameLanguage)
        assertTrue("nothing is sent for a line the cache has settled", engine.requests.isEmpty())
        assertTrue(journal.describe(), journal.has("cached_same=1"))
    }

    @Test
    fun `a line skipped for its language is written down and the next pass reads it`() = runTest {
        val records = records()
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Привет"),
            detect = { "ru" },
            records = records,
        ).run()

        val cached = records.findSegments(
            sourceHashes = listOf(fragmentHash("Привет")),
            targetLanguage = "ru",
            engine = engine.engineTag,
        )

        assertEquals(TranslationSegmentStatus.SAME_LANGUAGE, cached[fragmentHash("Привет")]?.status)
        assertEquals("Привет", cached[fragmentHash("Привет")]?.translatedHTML)

        // The second pass does not run the detector on the same line again.
        val second = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Привет"),
            detect = { throw AssertionError("the detector must not be asked twice") },
            records = records,
        ).run()

        assertEquals(1, second.cachedSame)
        assertEquals(0, second.sameLanguage)
        assertTrue(engine.requests.isEmpty())
    }

    @Test
    fun `a line the cache marked UNSUPPORTED is not sent to the engine`() = runTest {
        val records = records()

        records.upsert(
            sourceHash = fragmentHash("Hello"),
            targetLanguage = "ru",
            articleID = "article-0",
            translatedHTML = "Hello",
            engine = TranslationEngineOption.MLKIT.id,
            status = TranslationSegmentStatus.UNSUPPORTED,
        )

        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello"),
            records = records,
        ).run()

        assertEquals(1, report.cachedUnsupported)
        assertEquals(0, report.titles)
        assertTrue("this engine cannot translate the line and is not asked", engine.requests.isEmpty())
        assertTrue(journal.describe(), journal.has("cached_unsupported=1"))
    }

    @Test
    fun `one pass stops at the cap`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)
        val titles = (1..(TitleTranslator.MAX_TITLES + 5)).map { "Headline $it" }

        translator(engine = engine, hasKey = false, titles = titles).run()

        assertEquals(TitleTranslator.MAX_TITLES, engine.titles.size)
    }

    @Test
    fun `a failing engine is counted and does not stop the pass`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id, error = TranslationError.LOCAL_MODEL)

        val report = translator(engine = engine, hasKey = false, titles = listOf("Hello", "World")).run()

        assertEquals(2, report.failed)
        assertEquals(TranslationError.LOCAL_MODEL, report.error)
    }

    @Test
    fun `a model still to be downloaded waits for wifi instead of knocking every fifteen minutes`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id, error = TranslationError.NETWORK)
        appPreferences.translationModelPending.set(true)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello"),
            onWifi = false,
        ).run()

        assertEquals(0, report.titles)
        assertTrue("the engine must not be asked again", engine.requests.isEmpty())
    }

    @Test
    fun `a pass that finds no model writes the wait down for the owner`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id, error = TranslationError.NETWORK)

        translator(engine = engine, hasKey = false, titles = listOf("Hello")).run()

        assertTrue(appPreferences.translationModelPending.get())
    }

    @Test
    fun `no model on mobile data is not tried at all and says the download has to wait`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello"),
            onWifi = false,
        ).run()

        assertEquals(0, report.titles)
        assertEquals(0, report.summaries)
        assertTrue("nothing is asked of a model that is not on the phone", engine.requests.isEmpty())
        assertTrue("the wait is written down, and the list turns it into a message", appPreferences.translationModelPending.get())
        assertFalse(appPreferences.translationModelDownloaded.get())
    }

    @Test
    fun `no model on wifi is the pass that downloads it, and the model is written down as there`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello"),
            onWifi = true,
        ).run()

        assertEquals(1, report.titles)
        assertEquals(listOf("Hello"), engine.titles)
        assertTrue(appPreferences.translationModelDownloaded.get())
        assertFalse(appPreferences.translationModelPending.get())
    }

    @Test
    fun `a model already downloaded translates on mobile data`() = runTest {
        appPreferences.translationModelDownloaded.set(true)
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello"),
            onWifi = false,
        ).run()

        assertEquals(1, report.titles)
        assertEquals(listOf("Hello"), engine.titles)
    }

    @Test
    fun `a headline with a latin brand in it is not taken for the target language`() = runTest {
        // Rule 3 and the sample of rule 2: "Apple выпустила iPhone 17 Pro" is the headline that used
        // to be read as Russian on its own few words — a Latin name and one verb.
        val engine = RecordingEngine(ArticleTranslator.TAG)

        val report = translator(
            engine = engine,
            hasKey = true,
            titles = listOf("Apple выпустила iPhone 17 Pro"),
            summaries = listOf("The company showed the phone in Cupertino."),
            detect = { "en" },
        ).run()

        assertEquals("not the same language", 0, report.sameLanguage)
        assertEquals(
            "the headline goes to the engine, twice over the row",
            1,
            engine.titles.count { it == "Apple выпустила iPhone 17 Pro" },
        )
    }

    @Test
    fun `a headline in the target language is skipped and the engine is never called`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Встреча прошла в Пекине"),
            detect = { "ru" },
        ).run()

        assertEquals(1, report.sameLanguage)
        assertTrue("nothing is sent for a line already in the target language", engine.requests.isEmpty())
    }

    @Test
    fun `a latin-only headline is flagged by the alphabet and named for ml kit`() = runTest {
        // Rule 3: zero Cyrillic letters under a Cyrillic target. The letters flag the line, but ML
        // Kit picks its model by source language, so the detector still has to name it: a decision
        // that left the language out came back as MODEL_NOT_FOUND on two thirds of a pass.
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Apple launches iPhone 17 Pro"),
            detect = { "en" },
        ).run()

        assertEquals(listOf("Apple launches iPhone 17 Pro"), engine.titles)
        assertEquals("en", engine.requests.single().detectedLanguage)
        assertEquals(1, report.skippedByAlphabet)
        assertTrue(journal.describe(), journal.has("skipped_by_alphabet=1"))
    }

    @Test
    fun `a headline nothing can name is sent to the chat model`() = runTest {
        // Rule 4: the chat model gets the segment and answers it unchanged if it is the target.
        val engine = RecordingEngine(ArticleTranslator.TAG)

        val report = translator(
            engine = engine,
            hasKey = true,
            titles = listOf("Привет"),
            detect = { "und" },
        ).run()

        assertEquals(listOf("Привет"), engine.titles)
        assertEquals(1, report.sentUndetected)
        assertTrue(journal.describe(), journal.has("sent_undetected=1"))
    }

    @Test
    fun `a headline nothing can name is left alone on the on-device engine`() = runTest {
        // Rule 4: ML Kit needs a source language to pick a model, and the cache is not told anything.
        val records = records()
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Привет"),
            detect = { "und" },
            records = records,
        ).run()

        assertTrue("nothing is sent", engine.requests.isEmpty())
        assertEquals(0, report.sentUndetected)
        assertTrue(
            "no status is written, so a later pass can try again",
            records.findSegments(
                sourceHashes = listOf(fragmentHash("Привет")),
                targetLanguage = "ru",
                engine = engine.engineTag,
            ).isEmpty(),
        )
    }

    @Test
    fun `a headline with no excerpt takes the language of its feed`() = runTest {
        // Rule 2: no excerpt under the headline — the feed's own language is used, not the detector.
        val feedLanguages = FeedLanguageCache().also { it.record("feed-1", "ru") }
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Привет"),
            detect = { text -> throw AssertionError("the feed already knows: $text") },
            feedLanguages = feedLanguages,
            feedIDs = mapOf("article-0" to "feed-1"),
        ).run()

        assertEquals(1, report.sameLanguage)
        assertTrue("nothing is sent", engine.requests.isEmpty())
    }

    @Test
    fun `headlines of a pass travel together on an engine that takes several segments`() = runTest {
        val engine = BatchingEngine(GoogleGtxEngine.TAG)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello", "World", "Again"),
            summaries = listOf("A teaser", "Another teaser", "A third teaser"),
        ).run()

        assertEquals(3, report.titles)
        assertEquals(3, report.summaries)
        // One request for the three headlines and one for the three excerpts, not six.
        assertEquals(2, engine.requests.size)
        assertEquals("Hello", engine.requests.first().title)
        assertTrue(
            "the rest of the batch travels as paragraphs",
            engine.requests.first().html == "<p>World</p><p>Again</p>",
        )
        assertTrue(journal.describe(), journal.has("batched=6"))
    }

    @Test
    fun `a batch that does not come back in parts is asked for line by line`() = runTest {
        val engine = BatchingEngine(GoogleGtxEngine.TAG, parts = false)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello", "World", "Again"),
        ).run()

        // The shared request, then the three lines on their own.
        assertEquals(4, engine.requests.size)
        assertEquals(3, report.titles)
    }

    @Test
    fun `every headline is translated before any excerpt`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello", "World"),
            summaries = listOf("First teaser", "Second teaser"),
        ).run()

        assertEquals(
            listOf("Hello", "World", "First teaser", "Second teaser"),
            engine.titles,
        )
    }

    @Test
    fun `the on-device engine keeps one line per request`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello", "World"),
        ).run()

        assertEquals(2, engine.requests.size)
        assertTrue("no line is packed into the body", engine.requests.all { it.html.isEmpty() })
    }

    @Test
    fun `batches of a long list travel in a wave, not one after another`() = runTest {
        val engine = SlowBatchingEngine(GoogleGtxEngine.TAG)
        val titles = (0 until 60).map { "Headline number $it of the list" }

        val report = translator(engine = engine, hasKey = false, titles = titles).run()

        assertEquals(60, report.titles)
        // Batches of at most BATCH_MAX_CHARS characters: five requests for sixty lines.
        assertTrue("requests=${engine.requests.size}", engine.requests.size in 4..6)
        assertTrue(
            "at most ${engine.maxInFlight} requests were in flight at once",
            engine.maxInFlight >= 2,
        )
    }

    @Test
    fun `rows the cache already holds do not take the places of a pass`() = runTest {
        val records = records()
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)
        val cached = (1..TitleTranslator.MAX_TITLES).map { "Cached $it" }

        cached.forEachIndexed { index, title ->
            records.upsert(
                sourceHash = fragmentHash(title),
                targetLanguage = "ru",
                articleID = "article-$index",
                translatedHTML = "Перевод $index",
                engine = engine.engineTag,
                status = TranslationSegmentStatus.OK,
            )
        }

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = cached + listOf("Fresh headline"),
            records = records,
        ).run()

        assertEquals(listOf("Fresh headline"), engine.titles)
        assertEquals(1, report.rows)
        assertEquals(0, report.remaining)
    }

    @Test
    fun `what the cap left is remaining work for the next pass`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)
        val titles = (1..(TitleTranslator.MAX_TITLES + 5)).map { "Headline $it" }

        val report = translator(engine = engine, hasKey = false, titles = titles).run()

        assertEquals(TitleTranslator.MAX_TITLES, report.rows)
        assertEquals(5, report.remaining)
    }

    @Test
    fun `the report names the channels and the priorities of the rows`() = runTest {
        val engine = RecordingEngine(TranslationEngineOption.MLKIT.id)

        val report = translator(
            engine = engine,
            hasKey = false,
            titles = listOf("Hello", "World"),
            feedIDs = mapOf("article-0" to "feed-a", "article-1" to "feed-b"),
            feedTags = mapOf(
                "feed-a" to TitleFeed(title = "arXiv cs.AI", priority = "feed"),
                "feed-b" to TitleFeed(title = "MacRumors", priority = "main"),
            ),
        ).run()

        assertTrue(report.rowsFeeds, report.rowsFeeds.contains("arXiv cs.AI[feed]=1"))
        assertTrue(report.rowsFeeds, report.rowsFeeds.contains("MacRumors[main]=1"))
        assertTrue(report.rowsFeeds, report.rowsFeeds.contains("priorities:"))
        assertTrue(report.rowsFeeds, report.rowsFeeds.contains("feed=1"))
        assertTrue(report.rowsFeeds, report.rowsFeeds.contains("main=1"))
    }

    private fun translator(
        engine: TranslationEngine,
        hasKey: Boolean,
        titles: List<String>,
        summaries: List<String?> = emptyList(),
        detect: (String) -> String = { "en" },
        onWifi: Boolean = true,
        records: TranslationRecords? = null,
        feedLanguages: FeedLanguageCache = FeedLanguageCache(),
        feedIDs: Map<String, String> = emptyMap(),
        feedTags: Map<String, TitleFeed> = emptyMap(),
    ): TitleTranslator = TitleTranslator(
        source = FakeSource(
            titles = titles,
            summaries = summaries,
            feedIDs = feedIDs,
            feedTags = feedTags,
        ),
        appPreferences = appPreferences,
        engines = TranslationEngines(listOf(engine)),
        aiKeyStore = FakeKeyStorage(hasKey),
        detectLanguage = detect,
        isOnWifi = { onWifi },
        records = records,
        feedLanguages = feedLanguages,
    )

    /** P9: a cache of its own, so one test's rows never reach the next one. */
    private fun records(): TranslationRecords {
        val cacheDriver = AndroidSqliteDriver(
            schema = Database.Schema,
            context = context,
            name = "p9-status-${UUID.randomUUID()}.db",
        )

        driver = cacheDriver

        return TranslationRecords(Database(cacheDriver))
    }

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

    private class FakeSource(
        private val titles: List<String>,
        private val summaries: List<String?> = emptyList(),
        private val feedIDs: Map<String, String> = emptyMap(),
        private val feedTags: Map<String, TitleFeed> = emptyMap(),
    ) : TitleSource {
        override suspend fun articleIDs(): List<String> = titles.indices.map { "article-$it" }

        override suspend fun title(articleID: String): String? =
            titles.getOrNull(index(articleID) ?: return null)

        override suspend fun summary(articleID: String): String? =
            summaries.getOrNull(index(articleID) ?: return null)

        override suspend fun feedID(articleID: String): String? = feedIDs[articleID]

        override suspend fun feedTag(feedID: String): TitleFeed? = feedTags[feedID]

        private fun index(articleID: String): Int? =
            articleID.removePrefix("article-").toIntOrNull()
    }

    private class RecordingEngine(
        private val tag: String,
        private val error: TranslationError? = null,
    ) : TranslationEngine {
        val requests = mutableListOf<TranslationRequest>()

        val titles: List<String>
            get() = requests.map { it.title }

        override val engineTag: String = tag

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            requests += request

            return TranslationResult(
                html = request.html,
                title = "переведено: ${request.title}",
                translated = if (error == null) 1 else 0,
                total = 1,
                error = error,
            )
        }
    }

    /**
     * 0.5.31: an engine that answers a batch the way Google and the chat model do — one translated
     * paragraph per line sent. With [parts] off it answers with no paragraphs at all, which is what
     * the pass has to notice instead of reading the first line's answer as the second line's.
     */
    private class BatchingEngine(
        private val tag: String,
        private val parts: Boolean = true,
    ) : TranslationEngine {
        val requests = mutableListOf<TranslationRequest>()

        override val engineTag: String = tag

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            requests += request

            val count = Regex("<p>").findAll(request.html).count()
            val rest = if (count == 0) {
                emptyList()
            } else {
                TitleBatch.parts(request.html, count).orEmpty()
            }

            val html = if (parts) {
                rest.joinToString(separator = "") { line -> "<p>переведено: $line</p>" }
            } else {
                ""
            }

            return TranslationResult(
                html = html,
                title = "переведено: ${request.title}",
                translated = 1 + rest.size,
                total = 1 + rest.size,
            )
        }
    }

    /**
     * 0.5.37: a batching engine that counts how many requests are in flight at once. It sleeps on
     * real time (the pass runs its wave on Dispatchers.IO), so a wave that really is parallel shows
     * as more than one request at a time.
     */
    private class SlowBatchingEngine(private val tag: String) : TranslationEngine {
        val requests = java.util.Collections.synchronizedList(mutableListOf<TranslationRequest>())

        private val inFlight = java.util.concurrent.atomic.AtomicInteger(0)

        private val peak = java.util.concurrent.atomic.AtomicInteger(0)

        val maxInFlight: Int
            get() = peak.get()

        override val engineTag: String = tag

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            val current = inFlight.incrementAndGet()

            peak.updateAndGet { maxOf(it, current) }

            requests += request

            kotlinx.coroutines.delay(WAVE_DELAY_MILLIS)

            inFlight.decrementAndGet()

            val count = Regex("<p>").findAll(request.html).count()
            val rest = if (count == 0) emptyList() else TitleBatch.parts(request.html, count).orEmpty()

            return TranslationResult(
                html = rest.joinToString(separator = "") { line -> "<p>переведено: $line</p>" },
                title = "переведено: ${request.title}",
                translated = 1 + rest.size,
                total = 1 + rest.size,
            )
        }

        private companion object {
            const val WAVE_DELAY_MILLIS = 80L
        }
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
