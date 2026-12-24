package com.capyreader.app.common

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.DatabaseProvider
import com.jocmp.capy.db.Database
import com.jocmp.capy.logging.CapyLog
import java.util.concurrent.ConcurrentHashMap

class AndroidDatabaseProvider(private val context: Context) : DatabaseProvider {
    /**
     * The open connections, keyed by account, so maintenance can run SQLite pragmas on the very
     * connection the app uses instead of opening a second one against the same file.
     */
    private val opened = ConcurrentHashMap<String, SupportSQLiteDatabase>()

    override fun build(accountID: String): Database {
        val driver = AndroidSqliteDriver(
            Database.Schema,
            context,
            databaseName(accountID),
            windowSizeBytes = 8 * 1024 * 1024,
            /**
             * - https://developer.android.com/topic/performance/sqlite-performance-best-practices#enable-write-ahead
             */
            callback = object : AndroidSqliteDriver.Callback(Database.Schema) {
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    super.onConfigure(db)
                    tryEnableWriteAheadLogging(db)
                    opened[accountID] = db
                }

                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    restoreTranslationCache(db)
                }

                /**
                 * 0.5.54: the intermediate build that stamped `user_version = 38` on the phone also
                 * left that database without `translation_segments` — 0.5.54 logged
                 * "no such table: translation_segments" from `TitleTranslationWorker` on it. The
                 * 37 -> 38 migration cannot put the table back there, because a database already at
                 * 38 runs no migration at all.
                 *
                 * The table and its two indexes are re-created exactly as migrations 27, 30, 33 and
                 * 34 leave them, and `IF NOT EXISTS` makes this a no-op on every healthy database.
                 * It is a cache, so an empty table costs nothing but re-translating.
                 */
                private fun restoreTranslationCache(db: SupportSQLiteDatabase) {
                    try {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS translation_segments (
                              source_hash TEXT NOT NULL,
                              target_language TEXT NOT NULL,
                              engine TEXT NOT NULL,
                              article_id TEXT NOT NULL,
                              translated_html TEXT NOT NULL,
                              created_at INTEGER NOT NULL,
                              status TEXT NOT NULL DEFAULT 'OK',
                              PRIMARY KEY (source_hash, target_language, engine)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS translation_segments_article_id " +
                                "ON translation_segments(article_id)"
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS translation_segments_created_at " +
                                "ON translation_segments(created_at)"
                        )
                    } catch (e: Exception) {
                        CapyLog.error("androiddb:restore_translation_cache", e)
                    }
                }

                private fun tryEnableWriteAheadLogging(db: SupportSQLiteDatabase) {
                    try {
                        db.enableWriteAheadLogging()
                        db.execSQL("PRAGMA synchronous = NORMAL")
                    } catch (e: Exception) {
                        CapyLog.error("androiddb", e)
                    }
                }

                /**
                 * A database newer than the build's schema must not take the app down. The default
                 * callback throws `SQLiteException: Can't downgrade database from version N to N-1`,
                 * which is a crash on the very first screen after an update — it happened with
                 * 0.5.53, where an intermediate build stamped `user_version = 38` and the repository
                 * generated 37 (see `37_ReconcileSchemaVersion.sqm`).
                 *
                 * The rows on disk stay as they are: SQLite reads a table that carries an extra
                 * column fine, and the missing ones read as null. `db.version` is put back to the
                 * version found on disk so the file keeps saying what it really is; the framework
                 * stamps the schema version after this callback returns either way.
                 */
                override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    CapyLog.info(
                        "androiddb:downgrade",
                        mapOf("oldVersion" to oldVersion, "newVersion" to newVersion),
                    )

                    db.version = oldVersion
                }
            }
        )

        return Database(driver)
    }

    override fun delete(accountID: String) {
        opened.remove(accountID)
        context.deleteDatabase(databaseName(accountID))
    }

    /**
     * `PRAGMA optimize` — refreshes the planner statistics the date-window queries need. Cheap, so
     * it runs after every maintenance pass.
     */
    fun optimize(accountID: String) {
        execSQL(accountID, "PRAGMA optimize")
    }

    /**
     * `VACUUM` — rewrites the file, returning free pages to the file system. Blocks the database and
     * needs free space close to the file size, so only the maintenance panel asks for it.
     */
    fun vacuum(accountID: String) {
        execSQL(accountID, "VACUUM")
    }

    private fun execSQL(accountID: String, statement: String) {
        val database = opened[accountID]

        if (database == null) {
            CapyLog.info("androiddb:not_open", mapOf("statement" to statement))
            return
        }

        database.execSQL(statement)
    }

    private fun databaseName(accountID: String): String {
        return "articles_$accountID"
    }
}
