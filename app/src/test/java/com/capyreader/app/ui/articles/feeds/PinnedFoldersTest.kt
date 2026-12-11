package com.capyreader.app.ui.articles.feeds

import com.capyreader.app.preferences.AppPreferences
import com.jocmp.capy.Feed
import com.jocmp.capy.Folder
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PinnedFoldersTest {
    private lateinit var appPreferences: AppPreferences

    private val folderWorldNews = Folder(
        title = "Срочные новости мира",
        feeds = emptyList(),
        count = 10L,
    )
    private val folderTech = Folder(
        title = "Технологии",
        feeds = emptyList(),
        count = 3L,
    )
    private val folderScience = Folder(
        title = "Наука",
        feeds = emptyList(),
        count = 0L,
    )

    private val allFolders = listOf(folderWorldNews, folderTech, folderScience)

    @Before
    fun setUp() {
        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
        }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `pinned tag is excluded from tags section and appears in pinned tags`() {
        val pinnedTitles = listOf("Срочные новости мира")

        val pinned = selectPinnedFolders(allFolders, pinnedTitles)
        val unpinned = selectUnpinnedFolders(allFolders, pinnedTitles)

        // Pinned folder is present in pinned section
        assertEquals(1, pinned.size)
        assertEquals("Срочные новости мира", pinned.first().title)

        // Pinned folder is removed from unpinned folders section
        assertEquals(2, unpinned.size)
        assertFalse(unpinned.any { it.title == "Срочные новости мира" })
        assertTrue(unpinned.any { it.title == "Технологии" })
        assertTrue(unpinned.any { it.title == "Наука" })
    }

    @Test
    fun `unpinning returns the tag back to the tags section at its normal place`() {
        val pinnedTitles = listOf("Срочные новости мира")

        // While pinned
        assertEquals(listOf("Технологии", "Наука"), selectUnpinnedFolders(allFolders, pinnedTitles).map { it.title })

        // When unpinned
        val afterUnpin = pinnedTitles - "Срочные новости мира"
        val pinned = selectPinnedFolders(allFolders, afterUnpin)
        val unpinned = selectUnpinnedFolders(allFolders, afterUnpin)

        assertTrue("Pinned folders must be empty after unpin", pinned.isEmpty())
        assertEquals(
            "Unpinned folders must restore original order",
            listOf("Срочные новости мира", "Технологии", "Наука"),
            unpinned.map { it.title },
        )
    }

    @Test
    fun `unknown tag title in preference does not break the list`() {
        val pinnedTitles = listOf("Несуществующий тег", "Удалённая папка")

        val pinned = selectPinnedFolders(allFolders, pinnedTitles)
        val unpinned = selectUnpinnedFolders(allFolders, pinnedTitles)

        // Unknown tags are simply omitted
        assertTrue("No unknown tags should be in pinned section", pinned.isEmpty())
        // Existing folders are untouched
        assertEquals(allFolders.size, unpinned.size)
        assertEquals(allFolders.map { it.title }, unpinned.map { it.title })
    }

    @Test
    fun `multiple pinned folders follow the pinning order`() {
        val pinnedTitles = listOf("Наука", "Срочные новости мира")

        val pinned = selectPinnedFolders(allFolders, pinnedTitles)
        val unpinned = selectUnpinnedFolders(allFolders, pinnedTitles)

        assertEquals(listOf("Наука", "Срочные новости мира"), pinned.map { it.title })
        assertEquals(listOf("Технологии"), unpinned.map { it.title })
    }

    @Test
    fun `preference defaults to empty and persists updates`() {
        assertTrue("Default pinned folders must be empty", appPreferences.pinnedFolderTitles.get().isEmpty())

        val list = listOf("Срочные новости мира")
        appPreferences.pinnedFolderTitles.set(Json.encodeToString(list))
        val decoded = runCatching { Json.decodeFromString<List<String>>(appPreferences.pinnedFolderTitles.get()) }.getOrDefault(emptyList())
        assertEquals(list, decoded)

        appPreferences.pinnedFolderTitles.set("")
        assertTrue(appPreferences.pinnedFolderTitles.get().isEmpty())
    }
}
