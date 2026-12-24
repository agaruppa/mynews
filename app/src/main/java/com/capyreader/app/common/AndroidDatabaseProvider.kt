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

                private fun tryEnableWriteAheadLogging(db: SupportSQLiteDatabase) {
                    try {
                        db.enableWriteAheadLogging()
                        db.execSQL("PRAGMA synchronous = NORMAL")
                    } catch (e: Exception) {
                        CapyLog.error("androiddb", e)
                    }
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
