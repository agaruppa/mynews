package com.jocmp.capy.persistence

import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.ArticleFixture
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TranslationRecordsTest {
    private lateinit var database: Database
    private lateinit var records: TranslationRecords

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("777")
        records = TranslationRecords(database)
    }

    @OptIn(FlowPreview::class)
    @Test
    fun cacheFlowEmitsEqualTimestampUpdatesAndOlderRowDeletes() = runBlocking {
        val cache = Channel<Pair<Long, Map<String, String>>>(Channel.UNLIMITED)
        val collector = launch {
            records.cacheVersion().debounce(30).collect { version ->
                cache.send(version to records.findByHashes(listOf("new", "equal", "old"), "ru", "llm"))
            }
        }
        suspend fun next() = withTimeout(5_000) { cache.receive() }
        suspend fun write(hash: String, value: String, stamp: Long) =
            records.upsert(hash, "ru", "article", value, "llm", createdAt = stamp)

        try {
            assertEquals(0L to emptyMap<String, String>(), next())
            write("new", "Первый", 100)
            assertEquals(100L to mapOf("new" to "Первый"), next())
            write("equal", "Второй", 100)
            assertEquals(100L to mapOf("new" to "Первый", "equal" to "Второй"), next())
            write("new", "Исправлено", 100)
            assertEquals(100L to mapOf("new" to "Исправлено", "equal" to "Второй"), next())
            write("old", "Устаревший", 10)
            assertEquals(100L to mapOf("new" to "Исправлено", "equal" to "Второй", "old" to "Устаревший"), next())
            assertEquals(1L, records.deleteOlderThan(50))
            assertEquals(100L to mapOf("new" to "Исправлено", "equal" to "Второй"), next())
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun upsertAndFind() = runTest {
        records.upsert(
            sourceHash = "hash-1",
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = "Привет",
            engine = "llm",
            createdAt = 1L,
        )

        val found = records.findByHashes(listOf("hash-1"), targetLanguage = "ru", engine = "llm")

        assertEquals(expected = mapOf("hash-1" to "Привет"), actual = found)
    }

    @Test
    fun findIgnoresOtherLanguagesAndMissingHashes() = runTest {
        records.upsert(
            sourceHash = "hash-1",
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = "Привет",
            engine = "llm",
            createdAt = 1L,
        )

        val otherLanguage = records.findByHashes(listOf("hash-1"), targetLanguage = "de", engine = "llm")
        val missing = records.findByHashes(listOf("hash-2"), targetLanguage = "ru", engine = "llm")

        assertTrue(otherLanguage.isEmpty())
        assertTrue(missing.isEmpty())
    }

    @Test
    fun enginesDoNotOverwriteEachOther() = runTest {
        records.upsert(
            sourceHash = "hash-1",
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = "Привет",
            engine = "llm",
            createdAt = 1L,
        )

        records.upsert(
            sourceHash = "hash-1",
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = "Здравствуйте",
            engine = "mlkit",
            createdAt = 2L,
        )

        val llm = records.findByHashes(listOf("hash-1"), targetLanguage = "ru", engine = "llm")
        val mlkit = records.findByHashes(listOf("hash-1"), targetLanguage = "ru", engine = "mlkit")
        val any = records.findByHashesAnyEngine(
            sourceHashes = listOf("hash-1"),
            targetLanguage = "ru",
            preferredEngine = "mlkit",
        )

        assertEquals(expected = mapOf("hash-1" to "Привет"), actual = llm)
        assertEquals(expected = mapOf("hash-1" to "Здравствуйте"), actual = mlkit)
        assertEquals(expected = mapOf("hash-1" to "Здравствуйте"), actual = any)
    }

    @Test
    fun upsertOverwritesSameSegment() = runTest {
        records.upsert(
            sourceHash = "hash-1",
            targetLanguage = "ru",
            articleID = "article-1",
            translatedHTML = "Привет",
            engine = "llm",
            createdAt = 1L,
        )

        records.upsert(
            sourceHash = "hash-1",
            targetLanguage = "ru",
            articleID = "article-2",
            translatedHTML = "Здравствуйте",
            engine = "llm",
            createdAt = 2L,
        )

        val found = records.findByHashes(listOf("hash-1"), targetLanguage = "ru", engine = "llm")

        assertEquals(expected = mapOf("hash-1" to "Здравствуйте"), actual = found)
        assertEquals(expected = 1L, actual = records.countByArticle("article-2"))
    }

    @Test
    fun countByArticle() = runTest {
        listOf("hash-1", "hash-2").forEachIndexed { index, hash ->
            records.upsert(
                sourceHash = hash,
                targetLanguage = "ru",
                articleID = "article-1",
                translatedHTML = "text $index",
                engine = "llm",
                createdAt = index.toLong(),
            )
        }

        assertEquals(expected = 2L, actual = records.countByArticle("article-1"))
        assertEquals(expected = 0L, actual = records.countByArticle("article-2"))
    }

    @Test
    fun deleteOlderThanKeepsStarredArticles() = runTest {
        val articles = ArticleFixture(database)
        val starred = articles.create(starred = true)
        val plain = articles.create(starred = false)

        listOf(starred.id to "hash-starred", plain.id to "hash-plain").forEach { (id, hash) ->
            records.upsert(
                sourceHash = hash,
                targetLanguage = "ru",
                articleID = id,
                translatedHTML = "Текст",
                engine = "llm",
                createdAt = 1L,
            )
        }

        val deleted = records.deleteOlderThan(before = 1_000L)

        assertEquals(expected = 1L, actual = deleted)
        assertEquals(expected = 1L, actual = records.countByArticle(starred.id))
        assertEquals(expected = 0L, actual = records.countByArticle(plain.id))
    }
}
