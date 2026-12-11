package com.capyreader.app.translation

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.nl.translate.Translator
import com.jocmp.capy.db.Database
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.koin.core.context.stopKoin
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * P8a, requirement B: one text node that fails does not end the pass. The other nodes are
 * translated, the failing one keeps its original words, and the result carries the failure — so the
 * reader can say the article is only partly translated instead of showing it as translated.
 */
@RunWith(RobolectricTestRunner::class)
class MlKitSegmentFailureTest {
    private lateinit var database: Database
    private lateinit var languageDetector: LanguageDetector

    @Before
    fun setUp() {
        val application: Application = RuntimeEnvironment.getApplication()

        database = Database(
            AndroidSqliteDriver(
                schema = Database.Schema,
                context = application,
                name = "p8a-${UUID.randomUUID()}.db",
            )
        )

        languageDetector = mockk {
            every { detect(any()) } returns "en"
        }
    }

    @After
    fun tearDown() {
        // The reader's Koin graph is started by the application this test runs under; a class that
        // leaves it running breaks every Robolectric test after it.
        stopKoin()
    }

    @Test
    fun `one failing text node leaves the rest translated and the result flagged`() = runBlocking {
        val engine = engine(failing = "BROKEN node")

        val result = engine.translate(
            TranslationRequest(
                articleID = "article-1",
                title = "",
                html = "<div>First node<br>BROKEN node<br>Third node</div>",
                targetLanguage = "ru",
                detectedLanguage = "en",
            )
        )

        assertEquals(3, result.total)
        assertEquals("two of the three nodes came back", 2, result.translated)
        assertEquals(3, result.bodyTotal)
        assertEquals(2, result.bodyTranslated)
        assertEquals(TranslationError.LOCAL_MODEL, result.error)

        assertTrue(result.html.contains("RU First node"))
        assertTrue(result.html.contains("RU Third node"))
        // The node that failed keeps the words the feed wrote.
        assertTrue(result.html.contains("BROKEN node"))
        assertFalse(result.html.contains("RU BROKEN node"))
    }

    private fun engine(failing: String): MlKitTranslationEngine {
        val translator = mockk<Translator>()

        every { translator.downloadModelIfNeeded(any()) } returns Tasks.forResult(null)
        every { translator.close() } returns Unit
        every { translator.translate(any()) } answers {
            val text = firstArg<String>()

            if (text.contains(failing)) {
                Tasks.forException(IllegalStateException("translation failed"))
            } else {
                Tasks.forResult("RU $text")
            }
        }

        return MlKitTranslationEngine(
            database = database,
            languageDetector = languageDetector,
            createTranslator = { _, _ -> translator },
        )
    }
}
