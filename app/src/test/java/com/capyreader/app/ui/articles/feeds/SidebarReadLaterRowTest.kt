package com.capyreader.app.ui.articles.feeds

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P14fix2: the sidebar keeps one archive (P14, requirement е: "отдельного второго архива
 * (прочитано / читать позже / «Моя библиотека») не заводим"). The «Сохранено на потом» row and its
 * badge are gone from [FeedList]; saving an article for later itself is untouched, so the caption
 * stays in both string files.
 */
class SidebarReadLaterRowTest {
    private val sidebar = sourceFile("src/main/java/com/capyreader/app/ui/articles/feeds/FeedList.kt")

    @Test
    fun `the sidebar draws no saved-for-later row`() {
        val text = sidebar.readText()

        assertFalse("the row's feed must not reach the sidebar", "readLaterFeed" in text)
        assertFalse("the row's caption must not be drawn", "filter_read_later" in text)
    }

    @Test
    fun `saving an article for later still has its caption in both languages`() {
        val english = sourceFile("src/main/res/values/strings.xml").readText()
        val russian = sourceFile("src/main/res/values-ru/strings.xml").readText()

        assertTrue("filter_read_later" in english)
        assertTrue("filter_read_later" in russian)
    }

    /** Unit tests run in the module directory; the repository root is the fallback. */
    private fun sourceFile(path: String): File {
        val fromModule = File(path)

        return if (fromModule.exists()) {
            fromModule
        } else {
            File("../app/$path").also {
                assertTrue("$path not found", it.exists())
            }
        }
    }
}
