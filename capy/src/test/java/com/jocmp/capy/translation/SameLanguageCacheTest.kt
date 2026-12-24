package com.jocmp.capy.translation

import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.TranslationSegmentStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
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
import kotlin.test.assertTrue

/**
 * 0.5.38 regression: the list no longer draws a cache row that is not a translation.
 *
 * A headline row written down as "already in the target language" (or as untranslatable by an
 * engine) holds the source text itself. [TranslationRecords.findByHashesAnyEngine] used to return
 * it like any answer, so the list looked translated while it showed the original words and the
 * "some rows are still missing" check ([com.capyreader.app.ui.articles.TranslatedLinesSource.hasMissing])
 * saw nothing to do — no pass was ever asked for again. Only an [TranslationSegmentStatus.OK] row
 * counts now, and a wrong verdict can be taken back ([TranslationRecords.deleteSegment]) so the
 * line is asked for again.
 */
class SameLanguageCacheTest {
    private lateinit var database: Database
    private lateinit var records: TranslationRecords

    private val headline = "Apple launches iPhone 17 Pro"

    private val client: OkHttpClient
        get() = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val request = chain.request()
            val response = buildJsonObject {
                putJsonArray("choices") {
                    add(
                        buildJsonObject {
                            put("finish_reason", "stop")
                            put(
                                "message",
                                buildJsonObject {
                                    put("role", "assistant")
                                    put("content", """[{"i":-1,"h":"Apple представила iPhone 17 Pro"}]""")
                                },
                            )
                        }
                    )
                }
            }.toString()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("")
                .body(response.toResponseBody("application/json".toMediaType()))
                .build()
        }).build()

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("samelang")
        records = TranslationRecords(database)
    }

    private fun translator() = ArticleTranslator(
        database = database,
        llmClient = LlmClient(client = client, apiKey = { "sk-test" }),
        budget = UnlimitedTranslationBudget,
        configProvider = { LlmConfig(endpoint = "https://api.deepseek.com/v1", model = "deepseek-chat") },
        now = { 1000L },
    )

    @Test
    fun aSameLanguageRowIsNotShownAsATranslation() = runTest {
        val hash = fragmentHash(headline)

        records.upsert(
            sourceHash = hash,
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = headline,
            engine = "llm",
            status = TranslationSegmentStatus.SAME_LANGUAGE,
        )

        val shown = records.findByHashesAnyEngine(
            sourceHashes = listOf(hash),
            targetLanguage = "ru",
            preferredEngine = "llm",
        )

        assertTrue(shown.isEmpty(), "a wrong 'same language' verdict is not a translation: $shown")
    }

    @Test
    fun aTranslationRowIsStillShown() = runTest {
        val hash = fragmentHash(headline)

        records.upsert(
            sourceHash = hash,
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = "Apple представила iPhone 17 Pro",
            engine = "llm",
        )

        val shown = records.findByHashesAnyEngine(
            sourceHashes = listOf(hash),
            targetLanguage = "ru",
            preferredEngine = "google",
        )

        assertEquals("Apple представила iPhone 17 Pro", shown[hash])
    }

    @Test
    fun aWrongVerdictTakenBackLetsTheHeadlineBeTranslatedAgain() = runTest {
        val hash = fragmentHash(headline)

        records.upsert(
            sourceHash = hash,
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = headline,
            engine = "llm",
            status = TranslationSegmentStatus.SAME_LANGUAGE,
        )

        // The headline pass reads the letters, sees a Latin line under a Russian target, and takes
        // the wrong row back before it asks the engine again.
        records.deleteSegment(sourceHash = hash, targetLanguage = "ru", engine = "llm")

        val result = translator().translate(
            TranslationRequest(
                articleID = "article-1",
                title = headline,
                html = "",
                targetLanguage = "ru",
                detectedLanguage = null,
            )
        )

        assertEquals(expected = 1, actual = result.requests, message = "the engine is asked again")
        assertEquals(expected = 1, actual = result.translated)
        assertEquals(expected = "Apple представила iPhone 17 Pro", actual = result.title)

        val shown = records.findByHashesAnyEngine(
            sourceHashes = listOf(hash),
            targetLanguage = "ru",
            preferredEngine = "llm",
        )

        assertEquals("Apple представила iPhone 17 Pro", shown[hash])
    }
}
