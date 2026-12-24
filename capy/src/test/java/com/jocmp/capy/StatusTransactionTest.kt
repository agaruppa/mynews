package com.jocmp.capy

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.AccountFixture
import com.jocmp.capy.fixtures.ArticleFixture
import com.jocmp.capy.fixtures.FeedFixture
import com.jocmp.capy.persistence.SyncStatusRecords
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StatusTransactionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun queueFailureRollsBackAndRetrySucceeds() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        Database.Schema.create(driver)
        val db = Database(driver)
        val account = AccountFixture.create(parentFolder = folder, database = db, source = Source.FEEDBIN)
        val article = ArticleFixture(db).create(read = false)
        val queue = SyncStatusRecords(db)
        driver.execute(null, "CREATE TRIGGER fail_queue BEFORE INSERT ON article_sync_statuses BEGIN SELECT RAISE(ABORT, 'test failure'); END", 0)
        assertTrue(account.markRead(article.id).isFailure)
        assertFalse(account.findArticle(article.id)!!.read)
        assertEquals(0L, queue.pendingCount())
        driver.execute(null, "DROP TRIGGER fail_queue", 0)
        assertTrue(account.markRead(article.id).isSuccess)
        assertTrue(account.findArticle(article.id)!!.read)
        assertEquals(listOf(article.id), queue.pendingArticleIDs(SyncStatus.Key.READ))
    }

    @Test fun statusFailureDoesNotQueueAndRetrySucceeds() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        Database.Schema.create(driver)
        val db = Database(driver)
        val account = AccountFixture.create(parentFolder = folder, database = db, source = Source.FEEDBIN)
        val article = ArticleFixture(db).create(read = false)
        val queue = SyncStatusRecords(db)
        driver.execute(null, "CREATE TRIGGER fail_status BEFORE UPDATE ON article_statuses BEGIN SELECT RAISE(ABORT, 'test failure'); END", 0)
        assertTrue(account.markRead(article.id).isFailure)
        assertFalse(account.findArticle(article.id)!!.read)
        assertEquals(0L, queue.pendingCount())
        driver.execute(null, "DROP TRIGGER fail_status", 0)
        assertTrue(account.markRead(article.id).isSuccess)
        assertTrue(account.findArticle(article.id)!!.read)
        assertEquals(listOf(article.id), queue.pendingArticleIDs(SyncStatus.Key.READ))
    }

    @Test fun localStatusDoesNotQueue() = runTest {
        val account = AccountFixture.create(parentFolder = folder, source = Source.LOCAL)
        val article = ArticleFixture(account.database).create(read = false)
        assertTrue(account.markRead(article.id).isSuccess)
        assertTrue(account.addStar(article.id).isSuccess)
        assertTrue(account.findArticle(article.id)!!.starred)
        assertEquals(0L, SyncStatusRecords(account.database).pendingCount())
    }

    @Test fun bulkRollsBackEarlierChunksWhenFinalQueueWriteFails() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        Database.Schema.create(driver)
        val db = Database(driver)
        val account = AccountFixture.create(parentFolder = folder, database = db, source = Source.FEEDBIN)
        val fixture = ArticleFixture(db)
        val first = fixture.create(id = "bulk-0", read = false)
        val feed = FeedFixture(db).create(feedURL = "https://example.com/bulk")
        val ids = listOf(first.id) + (1..1000).map {
            fixture.create(id = "bulk-$it", feed = feed, read = false).id
        }
        val queue = SyncStatusRecords(db)
        driver.execute(null, """
            CREATE TRIGGER fail_bulk BEFORE INSERT ON article_sync_statuses
            WHEN NEW.article_id = 'bulk-1000' BEGIN SELECT RAISE(ABORT, 'test failure'); END
        """.trimIndent(), 0)

        assertTrue(account.markAllRead(ids, batchSize = 1000).isFailure)
        assertEquals(0L, queue.pendingCount())
        for (id in listOf(ids.first(), ids[500], ids.last())) {
            assertFalse(account.findArticle(id)!!.read)
        }

        driver.execute(null, "DROP TRIGGER fail_bulk", 0)
        assertTrue(account.markAllRead(ids + ids.first(), batchSize = 1000).isSuccess)
        assertEquals(1001L, queue.pendingCount())
        assertTrue(account.findArticle(ids.first())!!.read)
        assertTrue(account.findArticle(ids.last())!!.read)
    }

    @Test fun newerReadIntentSurvivesAcknowledgmentOfSelectedStatus() = runTest {
        val account = AccountFixture.create(parentFolder = folder, source = Source.FEEDBIN)
        val article = ArticleFixture(account.database).create(read = false)
        val queue = SyncStatusRecords(account.database)
        assertTrue(account.markRead(article.id).isSuccess)
        val inFlight = queue.selectForSync().single()

        assertTrue(account.markUnread(article.id).isSuccess)
        queue.deleteSelected(listOf(inFlight.articleID), inFlight.key)

        assertFalse(account.findArticle(article.id)!!.read)
        assertEquals(listOf(article.id), queue.pendingArticleIDs(SyncStatus.Key.READ))
        assertFalse(queue.selectForSync().single().flag)
    }

    @Test fun starQueueFailureDoesNotChangeReadOrStar() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        Database.Schema.create(driver)
        val db = Database(driver)
        val account = AccountFixture.create(parentFolder = folder, database = db, source = Source.FEEDBIN)
        val article = ArticleFixture(db).create(read = true)
        driver.execute(null, "CREATE TRIGGER fail_star BEFORE INSERT ON article_sync_statuses BEGIN SELECT RAISE(ABORT, 'test failure'); END", 0)

        assertTrue(account.addStar(article.id).isFailure)
        val actual = account.findArticle(article.id)!!
        assertTrue(actual.read)
        assertFalse(actual.starred)
        assertEquals(0L, SyncStatusRecords(db).pendingCount())
    }
}
