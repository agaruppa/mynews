package com.jocmp.capy.translation

import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.TranslationRecords
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 0.5.40: the cache key of a headline is the same on both ends of the pass.
 *
 * The pass sends one line in the title field of a request (`TranslationRequest.title`, the segment
 * with `TITLE_INDEX`), the engine writes it under `fragmentHash` of the text it was given, and the
 * list looks the headline up by `fragmentHash(article.title)`. This test holds the two ends
 * together for the exact headline of the owner's report and pins the read rule that decides what
 * the list draws: an `OK` row is the translation, a `SAME_LANGUAGE` row (the line's own words) is
 * not a translation at all, and a batch of headlines is cached under the hash of each line, never
 * under the hash of the paragraph it travelled in.
 */
class HeadlineCacheKeyTest {
    private lateinit var database: Database
    private lateinit var records: TranslationRecords

    private val headline = "Learning Action-Conditioned World Model through Point Trajectory Forecasting"
    private val russian = "Изучение модели мира, обусловленной действием, посредством прогнозирования траектории точки"

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("777")
        records = TranslationRecords(database)
    }

    @Test
    fun `a cache written for a headline is read back by the hash of the article title`() = runTest {
        records.upsert(
            sourceHash = fragmentHash(headline),
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = russian,
            engine = "google",
            status = TranslationSegmentStatus.OK,
        )

        val list = records.findByHashesAnyEngine(
            sourceHashes = listOf(fragmentHash(headline)),
            targetLanguage = "ru",
            preferredEngine = "google",
        )

        assertEquals(mapOf(fragmentHash(headline) to russian), list)
    }

    @Test
    fun `a row that says already in the target language is not a translation for the list`() = runTest {
        records.upsert(
            sourceHash = fragmentHash(headline),
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = headline,
            engine = "google",
            status = TranslationSegmentStatus.SAME_LANGUAGE,
        )

        val list = records.findByHashesAnyEngine(
            sourceHashes = listOf(fragmentHash(headline)),
            targetLanguage = "ru",
            preferredEngine = "google",
        )

        assertNull(list[fragmentHash(headline)])
    }

    @Test
    fun `a line sent in the title field is keyed by the line itself and not by its markup`() = runTest {
        val segments = HtmlSegments.parse(html = "", title = headline)

        assertEquals(1, segments.segments.size)
        assertEquals(HtmlSegments.TITLE_INDEX, segments.segments.single().index)
        assertEquals(fragmentHash(headline), fragmentHash(segments.segments.single().html))
    }

    @Test
    fun `each line of a headline batch keeps the key of its own text`() = runTest {
        val lines = listOf(headline, "A Second Headline About Robots")
        val segments = HtmlSegments.parse(html = TitleBatch.html(lines.drop(1)), title = lines.first())

        assertEquals(lines.size, segments.segments.size)
        assertEquals(fragmentHash(lines[0]), fragmentHash(segments.segments[0].html))
        assertEquals(fragmentHash(lines[1]), fragmentHash(segments.segments[1].html))
    }
}
