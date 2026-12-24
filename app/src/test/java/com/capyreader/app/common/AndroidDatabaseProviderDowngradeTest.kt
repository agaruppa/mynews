package com.capyreader.app.common

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.db.Database
import org.koin.core.context.stopKoin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 0.5.54: a database whose `user_version` is ahead of the schema the build generates must open
 * instead of taking the app down.
 *
 * 0.5.53 shipped `user_version = 37` (migrations 1..36 in the repository). An intermediate build
 * installed on the owner's phone wrote `user_version = 38` from a 37th migration that never landed
 * here, and the next 0.5.53 install died on the first screen with
 * `SQLiteException: Can't downgrade database from version 38 to 37`.
 *
 * Two things keep it from happening again, and this test pins both:
 *   * `37_ReconcileSchemaVersion.sqm` moves the generated version to 38 — a database at 37 is
 *     upgraded with no statements, a database already at 38 is left alone;
 *   * `AndroidDatabaseProvider` overrides `onDowngrade`, so a database from a *future* build logs
 *     and opens instead of throwing.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidDatabaseProviderDowngradeTest {
    private lateinit var application: Application

    private val accountID = "downgrade-test"

    /** The version migrations 1..36 generate, i.e. what 0.5.53 wrote for every user. */
    private val schemaOf053 = 37

    /** The version this build generates: 37 plus `37_ReconcileSchemaVersion.sqm`. */
    private val currentSchema = 38

    /** The stamp the intermediate build left on the owner's phone. */
    private val stampOfIntermediateBuild = 38

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        application.deleteDatabase(databaseName())
        stopKoin()
    }

    @Test
    fun `a database at version 37 is upgraded to 38 and keeps its rows`() {
        seed(version = schemaOf053)

        assertEquals(listOf("f1"), feedIDs())
        assertEquals(currentSchema, stampedVersion())
    }

    @Test
    fun `a database stamped 38 by the intermediate build opens and keeps its rows`() {
        seed(version = stampOfIntermediateBuild)

        assertEquals(listOf("f1"), feedIDs())
        assertEquals(currentSchema, stampedVersion())
    }

    @Test
    fun `a database newer than the schema is opened instead of throwing`() {
        seed(version = currentSchema + 1)

        assertEquals(listOf("f1"), feedIDs())
    }

    @Test
    fun `a database the intermediate build left without translation_segments gets the table back`() {
        seed(version = stampOfIntermediateBuild)
        openRaw(SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE translation_segments")
        }

        val database = AndroidDatabaseProvider(application).build(accountID)

        assertEquals(listOf("f1"), database.feedsQueries.all().executeAsList().map { it.id })
        assertEquals(0L, database.translation_segmentsQueries.countSegments().executeAsOne())
        assertEquals(currentSchema, stampedVersion())
    }

    private fun feedIDs(): List<String> =
        AndroidDatabaseProvider(application)
            .build(accountID)
            .feedsQueries
            .all()
            .executeAsList()
            .map { it.id }

    /** Builds the current schema, adds one feed, then stamps the file with [version]. */
    private fun seed(version: Int) {
        val driver = AndroidSqliteDriver(Database.Schema, application, databaseName())

        driver.execute(
            identifier = null,
            sql = "INSERT INTO feeds(id, subscription_id, title, feed_url) " +
                "VALUES ('f1', 's1', 'Feed', 'https://example.com/feed')",
            parameters = 0,
        )

        driver.close()

        openRaw(SQLiteDatabase.OPEN_READWRITE).use { it.version = version }
    }

    private fun stampedVersion(): Int = openRaw(SQLiteDatabase.OPEN_READONLY).use { it.version }

    private fun openRaw(flags: Int): SQLiteDatabase =
        SQLiteDatabase.openDatabase(
            application.getDatabasePath(databaseName()).path,
            null,
            flags,
        )

    private fun databaseName(): String = "articles_$accountID"
}
