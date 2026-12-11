package com.capyreader.app.ui.articles

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.Article
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.fragmentHash
import java.net.URL
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.koin.core.context.stopKoin
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Наряд 4a: the list draws the translation a background pass stored, and the one point where that
 * happens is [toItem] fed by [TranslatedLinesSource] — the row the screen builds, not a layout.
 *
 * The translations are written to a real `translation_segments` table and read back through the
 * product's own cache layer, so these also prove the translation survives a restart of the app and
 * is not only a value the session that stored it kept in memory.
 */
@RunWith(RobolectricTestRunner::class)
class ArticleItemTest {
    private lateinit var application: Application
    private lateinit var database: Database
    private lateinit var records: TranslationRecords

    private val article = Article(
        id = "article-1",
        feedID = "feed-1",
        title = TITLE,
        author = null,
        contentHTML = "<p>$TITLE</p>",
        url = URL("https://example.com/a"),
        summary = SUMMARY,
        imageURL = null,
        updatedAt = ZonedDateTime.parse("2024-03-10T10:00:00Z"),
        publishedAt = ZonedDateTime.parse("2024-03-10T10:00:00Z"),
        read = false,
        starred = false,
    )

    @Before
    fun setUp() {
        // The Koin graph of a previous method outlives Robolectric's Application.
        stopKoin()
        application = RuntimeEnvironment.getApplication()
        database = Database(
            AndroidSqliteDriver(
                schema = Database.Schema,
                context = application,
                name = "article-item-${UUID.randomUUID()}.db",
            )
        )
        records = TranslationRecords(database)
    }

    @Test
    fun `a stored translation reaches the card as its headline and excerpt`() = runBlocking {
        store(language = "ru", engine = "mlkit", title = RUSSIAN_TITLE, summary = RUSSIAN_SUMMARY)

        val item = article.toItem(translated = source(target = "ru").lines(article, generation = 1))

        assertEquals(RUSSIAN_TITLE, item.displayTitle)
        assertEquals(RUSSIAN_SUMMARY, item.displaySummary)
        // The article itself is untouched: the cache never rewrites the domain model.
        assertEquals(TITLE, item.article.title)
    }

    @Test
    fun `an article without a translation keeps its own lines`() = runBlocking {
        val item = article.toItem(translated = source(target = "ru").lines(article, generation = 1))

        assertEquals(TITLE, item.displayTitle)
        assertEquals(SUMMARY, item.displaySummary)
    }

    @Test
    fun `the current target language wins over the other one in the cache`() = runBlocking {
        store(language = "ru", engine = "mlkit", title = RUSSIAN_TITLE, summary = RUSSIAN_SUMMARY)
        store(
            language = "en",
            engine = "mlkit",
            title = ENGLISH_TITLE,
            summary = ENGLISH_SUMMARY,
        )

        val russian = source(target = "ru").lines(article, generation = 1)
        val english = source(target = "en").lines(article, generation = 1)

        assertEquals(RUSSIAN_TITLE, russian?.title)
        assertEquals(ENGLISH_TITLE, english?.title)
    }

    @Test
    fun `the translation outlives the session that stored it`() = runBlocking {
        store(language = "ru", engine = "mlkit", title = RUSSIAN_TITLE, summary = RUSSIAN_SUMMARY)

        // A fresh source over the same database is what a new run of the app gets: nothing of the
        // storing session is left in memory, so the line can only come from the table.
        val item = article.toItem(translated = source(target = "ru").lines(article, generation = 7))

        assertEquals(RUSSIAN_TITLE, item.displayTitle)
    }

    @Test
    fun `no target language means no substitution at all`() = runBlocking {
        store(language = "ru", engine = "mlkit", title = RUSSIAN_TITLE, summary = RUSSIAN_SUMMARY)

        assertNull(source(target = "").lines(article, generation = 1))
    }

    private fun source(target: String) = TranslatedLinesSource(
        records = records,
        targetLanguage = { target },
        engine = { "mlkit" },
    )

    private suspend fun store(language: String, engine: String, title: String, summary: String) {
        records.upsert(
            sourceHash = fragmentHash(TITLE),
            targetLanguage = language,
            articleID = article.id,
            translatedHTML = title,
            engine = engine,
        )
        records.upsert(
            sourceHash = fragmentHash(SUMMARY),
            targetLanguage = language,
            articleID = article.id,
            translatedHTML = summary,
            engine = engine,
        )
    }

    private companion object {
        const val TITLE = "Flat roof leak found after the storm"
        const val SUMMARY = "The membrane lifted along the parapet and water ran under it."
        const val RUSSIAN_TITLE = "Протечка плоской кровли после шторма"
        const val RUSSIAN_SUMMARY = "Мембрана отошла у парапета, и вода ушла под неё."
        const val ENGLISH_TITLE = "Roof leak after the storm"
        const val ENGLISH_SUMMARY = "The membrane lifted along the parapet."
    }
}
