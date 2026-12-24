package com.jocmp.capy.persistence

import com.jocmp.capy.Account
import com.jocmp.capy.InMemoryDatabaseProvider
import com.jocmp.capy.db.Database
import com.jocmp.capy.fixtures.AccountFixture
import com.jocmp.capy.fixtures.FeedFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M12: the sidebar order lives in `sidebar_order` and nowhere else. Nothing an account delegate
 * writes touches it, so a refresh cannot reorder or forget what the owner moved.
 */
class SidebarOrderRecordsTest {
    @JvmField
    @Rule
    val folder = TemporaryFolder()

    private lateinit var database: Database
    private lateinit var records: SidebarOrderRecords

    @Before
    fun setup() {
        database = InMemoryDatabaseProvider.build("777")
        records = SidebarOrderRecords(database)
    }

    @Test
    fun upsertAndReadBack() = runTest {
        database.sidebar_orderQueries.upsert(itemKey = "feed:a", position = 1L)
        database.sidebar_orderQueries.upsert(itemKey = "folder:News", position = 0L)

        assertEquals(
            mapOf("folder:News" to 0L, "feed:a" to 1L),
            records.positions(),
        )
    }

    @Test
    fun setOrderWritesEveryPositionAndOverwritesTheOldOnes() = runTest {
        records.setOrder(listOf("feed:a", "feed:b", "feed:c"))
        records.setOrder(listOf("feed:c", "feed:a", "feed:b"))

        assertEquals(
            mapOf("feed:c" to 0L, "feed:a" to 1L, "feed:b" to 2L),
            records.positions(),
        )
    }

    @Test
    fun deleteByKeysForgetsOnlyTheGivenItems() = runTest {
        records.setOrder(listOf("feed:a", "feed:b"))

        records.deleteByKeys(listOf("feed:a"))

        assertEquals(mapOf("feed:b" to 1L), records.positions())
    }

    @Test
    fun moveSwapsWithTheNeighbour() = runTest {
        records.setOrder(listOf("feed:a", "feed:b", "feed:c"))

        val moved = records.move(
            siblings = listOf("feed:a", "feed:b", "feed:c"),
            itemKey = "feed:c",
            delta = -1,
        )

        assertTrue(moved)
        assertEquals(
            mapOf("feed:a" to 0L, "feed:c" to 1L, "feed:b" to 2L),
            records.positions(),
        )
    }

    @Test
    fun moveRefusesToLeaveTheGroup() = runTest {
        records.setOrder(listOf("feed:a", "feed:b"))

        assertFalse(records.move(siblings = listOf("feed:a", "feed:b"), itemKey = "feed:a", delta = -1))
        assertFalse(records.move(siblings = listOf("feed:a", "feed:b"), itemKey = "feed:b", delta = 1))
        assertFalse(records.move(siblings = listOf("feed:a", "feed:b"), itemKey = "feed:zzz", delta = 1))

        assertEquals(mapOf("feed:a" to 0L, "feed:b" to 1L), records.positions())
    }

    @Test
    fun orderSurvivesAResync() = runTest {
        val account = buildAccount(feeds = listOf("Alpha", "Zeta"))
        val zeta = account.feeds.first().last()

        assertTrue(account.moveSidebarFeed(feedID = zeta.id, delta = -1))
        assertEquals(listOf("Zeta", "Alpha"), account.feeds.first().map { it.title })

        // A re-sync upserts the same feeds again: new URLs, same ids.
        resync(feeds = listOf("Alpha", "Zeta"))

        assertEquals(listOf("Zeta", "Alpha"), account.feeds.first().map { it.title })
        assertTrue(records.positions().isNotEmpty())
    }

    @Test
    fun foldersFollowTheStoredPositionsAndFallBackToTitles() = runTest {
        val account = buildAccount(
            feeds = listOf("One", "Two"),
            folderNames = listOf("Zeta", "Alpha"),
        )

        assertEquals(listOf("Alpha", "Zeta"), account.folders.first().map { it.title })

        records.setOrder(listOf("folder:Zeta"))

        assertEquals(listOf("Zeta", "Alpha"), account.folders.first().map { it.title })
    }

    @Test
    fun feedsWithoutAPositionKeepTheirAlphabeticalOrderBehindThePlacedOnes() = runTest {
        val account = buildAccount(feeds = listOf("Alpha", "Beta", "Gamma"))
        val beta = account.feeds.first().first { it.title == "Beta" }

        records.setOrder(listOf("feed:${beta.id}"))

        assertEquals(listOf("Beta", "Alpha", "Gamma"), account.feeds.first().map { it.title })
    }

    @Test
    fun aFeedMovesAmongTheFeedsOfItsOwnFolder() = runTest {
        val account = buildAccount(
            feeds = listOf("Alpha", "Zeta", "Loose"),
            folderNames = listOf("News"),
        )
        val zeta = account.allFeeds.first().first { it.title == "Zeta" }

        assertTrue(account.moveSidebarFeed(feedID = zeta.id, delta = -1))

        assertEquals(
            mapOf("feed:alpha" to 0L, "feed:zeta" to 1L, "feed:loose" to 2L),
            records.positions(),
        )
        assertEquals(
            listOf("Alpha", "Zeta", "Loose"),
            account.folders.first().first().feeds.map { it.title },
        )
    }

    private fun buildAccount(
        feeds: List<String>,
        folderNames: List<String> = emptyList(),
    ): Account {
        val account = AccountFixture.create(parentFolder = folder, database = database)

        resync(feeds = feeds, folderNames = folderNames)

        return account
    }

    private fun resync(
        feeds: List<String>,
        folderNames: List<String> = emptyList(),
    ) {
        val fixtures = FeedFixture(database)

        feeds.forEach { title ->
            fixtures.create(
                feedID = title.lowercase(),
                title = title,
                feedURL = "https://${title.lowercase()}.example.com",
                folderNames = folderNames,
            )
        }
    }
}
