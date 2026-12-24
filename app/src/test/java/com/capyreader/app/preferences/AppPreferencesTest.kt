package com.capyreader.app.preferences

import androidx.preference.PreferenceManager
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.articles.SortOrder
import org.junit.After
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
class AppPreferencesTest {
    private lateinit var appPreferences: AppPreferences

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
    fun `sort order defaults to newest first for each status`() {
        ArticleStatus.entries.forEach { status ->
            assertEquals(
                SortOrder.NEWEST_FIRST,
                appPreferences.articleListOptions.getSortOrder(status).get()
            )
        }
    }

    @Test
    fun `sort order falls back to the legacy sort order`() {
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
            .edit()
            .putString("article_list_sort_order", SortOrder.OLDEST_FIRST.name)
            .commit()

        ArticleStatus.entries.forEach { status ->
            assertEquals(
                SortOrder.OLDEST_FIRST,
                appPreferences.articleListOptions.getSortOrder(status).get()
            )
        }
    }

    @Test
    fun `sort order is independent per status`() {
        appPreferences.articleListOptions.getSortOrder(ArticleStatus.UNREAD).set(SortOrder.OLDEST_FIRST)

        assertEquals(
            SortOrder.NEWEST_FIRST,
            appPreferences.articleListOptions.getSortOrder(ArticleStatus.ALL).get()
        )
        assertEquals(
            SortOrder.OLDEST_FIRST,
            appPreferences.articleListOptions.getSortOrder(ArticleStatus.UNREAD).get()
        )
        assertEquals(
            SortOrder.NEWEST_FIRST,
            appPreferences.articleListOptions.getSortOrder(ArticleStatus.STARRED).get()
        )
    }

    @Test
    fun `pinned folders defaults to empty string`() {
        assertEquals("", appPreferences.pinnedFolderTitles.get())
    }

    @Test
    fun `pinned folders migrates legacy StringSet to JSON and deletes legacy key`() {
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
            .edit()
            .putStringSet("pinned_folder_titles", setOf("Folder A", "Folder B"))
            .commit()

        val raw = appPreferences.pinnedFolderTitles.get()
        val decoded = runCatching { Json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())

        assertEquals(2, decoded.size)
        assertTrue(decoded.contains("Folder A"))
        assertTrue(decoded.contains("Folder B"))

        val legacyKeyExists = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
            .contains("pinned_folder_titles")
        assertFalse("Legacy key must be deleted after migration", legacyKeyExists)
    }

    @Test
    fun `pinned folders does not overwrite existing JSON during legacy migration`() {
        val existing = listOf("Custom Order 1", "Custom Order 2")
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
            .edit()
            .putString("pinned_folders_json", Json.encodeToString(existing))
            .putStringSet("pinned_folder_titles", setOf("Ignored Old Folder"))
            .commit()

        val raw = appPreferences.pinnedFolderTitles.get()
        val decoded = runCatching { Json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())

        assertEquals(existing, decoded)
    }
}
