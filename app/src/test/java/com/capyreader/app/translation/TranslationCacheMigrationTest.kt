package com.capyreader.app.translation

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.db.Database
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * P8a, requirement D: the translation cache is keyed by `(source_hash, target_language, engine)`.
 * The table used to leave `engine` out of the key, so an ML Kit translation and a chat-model
 * translation of the same block were one row and the second overwrote the first.
 *
 * The migration `30_AddEngineToTranslationSegments.sqm` (already at HEAD, commit `8bf7e504`) folds
 * the old descriptive tags (`mlkit:en>ru`, `llm:deepseek`) into the engine they name instead of
 * dropping the rows: the translations are still the right words for the same block, and throwing
 * them away would re-spend the owner's model budget on every article already translated.
 */
@RunWith(RobolectricTestRunner::class)
class TranslationCacheMigrationTest {
    private lateinit var application: Application
    private lateinit var driver: SqlDriver

    /**
     * Schema version 30 is the one built by migrations 1–29: `translation_segments` as migration 27
     * wrote it, with no engine in the key.
     */
    private val beforeEngineInTheKey = 30L

    /** Schema version 31 is the one built by migration 30: the engine is part of the cache key. */
    private val afterEngineInTheKey = 31L

    /** Schema version 33 is the one built by migrations 1–32: a cached block has no status yet. */
    private val beforeStatus = 33L

    /** Schema version 34 is the one migration 33 builds: every cached block carries its status. */
    private val afterStatus = 34L

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()

        driver = AndroidSqliteDriver(
            schema = Database.Schema,
            context = application,
            name = "p8a-migration-${UUID.randomUUID()}.db",
        )

        rewindToTheOldCache()
    }

    @After
    fun tearDown() {
        driver.close()
        stopKoin()
    }

    @Test
    fun `a cache without the engine in its key opens and keeps its rows`() {
        insert(sourceHash = "h1", engine = "mlkit:en>ru", createdAt = 1)
        insert(sourceHash = "h2", engine = "llm:deepseek", createdAt = 2)

        // The old key cannot hold two answers for one block: the second one replaces the first.
        insert(sourceHash = "h1", engine = "llm:deepseek", createdAt = 3)

        // A block only ML Kit ever translated keeps its answer too.
        insert(sourceHash = "h3", engine = "mlkit:en>ru", createdAt = 4)

        assertEquals(listOf("llm:deepseek", "llm:deepseek", "mlkit:en>ru"), engines())

        migrateTheCache()

        assertEquals(3, count())

        // Old rows read as the translation of the engine they came from.
        assertEquals(listOf("llm", "llm", "mlkit"), engines())
    }

    @Test
    fun `the engine is part of the key after the migration`() {
        migrateTheCache()

        insert(sourceHash = "h1", engine = "mlkit", createdAt = 1)
        insert(sourceHash = "h1", engine = "llm", createdAt = 2)

        assertEquals(listOf("mlkit", "llm"), engines())

        // One answer per engine per block: the same engine twice is still one row.
        val rejected = runCatching {
            insert(sourceHash = "h1", engine = "llm", createdAt = 3, replace = false)
        }

        assertTrue(rejected.exceptionOrNull() is SQLiteConstraintException)
        assertEquals(2, count())
    }

    /**
     * P9: a cache written before the status column. Every row in it is a translation a pass really
     * paid for, so the migration has to keep all of them and call them OK — the old cache is valid
     * and must not be re-translated.
     */
    @Test
    fun `a cache without the status column keeps its rows and reads them as OK`() {
        rewindToTheCacheWithoutStatus()

        insertWithoutStatus(sourceHash = "h1", engine = "llm", createdAt = 1)
        insertWithoutStatus(sourceHash = "h2", engine = "mlkit", createdAt = 2)

        assertEquals(2, count())

        migrateTheCache(oldVersion = beforeStatus, newVersion = afterStatus)

        assertEquals(2, count())
        assertEquals(listOf("OK", "OK"), query("SELECT status FROM translation_segments ORDER BY created_at"))
        assertEquals(
            listOf("<p>перевод</p>", "<p>перевод</p>"),
            query("SELECT translated_html FROM translation_segments ORDER BY created_at"),
        )
        assertEquals(listOf("h1", "h2"), query("SELECT source_hash FROM translation_segments ORDER BY created_at"))
    }

    /**
     * Puts `translation_segments` back the way migration 27 left it — the same columns, and a key of
     * `(source_hash, target_language)` with no engine in it. Everything else stays at the current
     * schema: the later migrations do not touch this table, and the whole chain from the first
     * migration is checked by `verifySqlDelightMigration`.
     */
    private fun rewindToTheOldCache() {
        driver.execute(identifier = null, sql = "DROP TABLE translation_segments", parameters = 0)
        driver.execute(
            identifier = null,
            sql = """
                CREATE TABLE translation_segments (
                  source_hash TEXT NOT NULL,
                  target_language TEXT NOT NULL,
                  article_id TEXT NOT NULL,
                  translated_html TEXT NOT NULL,
                  engine TEXT NOT NULL,
                  created_at INTEGER NOT NULL,
                  PRIMARY KEY (source_hash, target_language)
                )
            """.trimIndent(),
            parameters = 0,
        )
        driver.execute(
            identifier = null,
            sql = "CREATE INDEX translation_segments_article_id " +
                "ON translation_segments(article_id)",
            parameters = 0,
        )
    }

    /** Puts `translation_segments` back the way migration 32 left it: no `status` column yet. */
    private fun rewindToTheCacheWithoutStatus() {
        driver.execute(identifier = null, sql = "DROP TABLE translation_segments", parameters = 0)
        driver.execute(
            identifier = null,
            sql = """
                CREATE TABLE translation_segments (
                  source_hash TEXT NOT NULL,
                  target_language TEXT NOT NULL,
                  engine TEXT NOT NULL,
                  article_id TEXT NOT NULL,
                  translated_html TEXT NOT NULL,
                  created_at INTEGER NOT NULL,
                  PRIMARY KEY (source_hash, target_language, engine)
                )
            """.trimIndent(),
            parameters = 0,
        )
        driver.execute(
            identifier = null,
            sql = "CREATE INDEX translation_segments_article_id " +
                "ON translation_segments(article_id)",
            parameters = 0,
        )
    }

    private fun insertWithoutStatus(
        sourceHash: String,
        engine: String,
        createdAt: Long,
    ) = driver.execute(
        identifier = null,
        sql = "INSERT INTO translation_segments" +
            "(source_hash, target_language, engine, article_id, translated_html, created_at) " +
            "VALUES (?, ?, ?, ?, ?, ?)",
        parameters = 6,
        binders = {
            bindString(0, sourceHash)
            bindString(1, "ru")
            bindString(2, engine)
            bindString(3, "article-1")
            bindString(4, "<p>перевод</p>")
            bindLong(5, createdAt)
        },
    )

    private fun migrateTheCache(
        oldVersion: Long = beforeEngineInTheKey,
        newVersion: Long = afterEngineInTheKey,
    ) = Database.Schema.migrate(
        driver = driver,
        oldVersion = oldVersion,
        newVersion = newVersion,
    )

    private fun insert(
        sourceHash: String,
        engine: String,
        createdAt: Long,
        replace: Boolean = true,
    ) = driver.execute(
        identifier = null,
        sql = (if (replace) "INSERT OR REPLACE INTO translation_segments" else "INSERT INTO translation_segments") +
            "(source_hash, target_language, engine, article_id, translated_html, created_at) " +
            "VALUES (?, ?, ?, ?, ?, ?)",
        parameters = 6,
        binders = {
            bindString(0, sourceHash)
            bindString(1, "ru")
            bindString(2, engine)
            bindString(3, "article-1")
            bindString(4, "<p>перевод</p>")
            bindLong(5, createdAt)
        },
    )

    private fun engines(): List<String> = query("SELECT engine FROM translation_segments ORDER BY created_at")

    private fun count(): Long = driver.executeQuery(
        identifier = null,
        sql = "SELECT COUNT(*) FROM translation_segments",
        mapper = { cursor ->
            cursor.next()
            QueryResult.Value(cursor.getLong(0) ?: 0L)
        },
        parameters = 0,
    ).value

    private fun query(sql: String): List<String> = driver.executeQuery(
        identifier = null,
        sql = sql,
        mapper = { cursor ->
            val values = mutableListOf<String>()

            while (cursor.next().value) {
                values += cursor.getString(0).orEmpty()
            }

            QueryResult.Value(values)
        },
        parameters = 0,
    ).value
}
