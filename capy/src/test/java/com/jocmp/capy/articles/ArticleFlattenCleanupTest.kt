package com.jocmp.capy.articles

import com.jocmp.capy.Article
import com.jocmp.mallet.LinearText
import java.net.URL
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 0.5.58: the reader draws the same clean article the translator is asked about — one pass, one
 * set of switches (Settings → «Очистка статей»), and the switches reach [Article.flatten].
 */
class ArticleFlattenCleanupTest {
    private val contentHTML = """
        <h1>Заголовок статьи</h1>
        <p>Первый абзац статьи, ради которого всё и открывалось.</p>
        <p>Второй абзац статьи: он тоже неприкосновенен.</p>
        <div class="share-buttons"><a href="https://vk.com/share?url=x">ВКонтакте</a></div>
        <div class="related-articles"><a href="/b">Другая новость дня</a></div>
        <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло.</p>
        <p>Четвёртый абзац статьи, и на нём текст заканчивается.</p>
    """.trimIndent()

    @Test
    fun `the reader is not given the share row and the read-also block`() {
        val text = article().flatten().text()

        assertFalse(text.contains("ВКонтакте"), text)
        assertFalse(text.contains("Другая новость дня"), text)
        assertTrue(text.contains("Третий абзац статьи"), text)
        assertTrue(text.contains("Первый абзац статьи"), text)
    }

    @Test
    fun `the switches of the settings panel reach the reader`() {
        val text = article().flatten(CleanupOptions(share = false, related = false)).text()

        assertTrue(text.contains("ВКонтакте"), text)
        assertTrue(text.contains("Другая новость дня"), text)
    }

    @Test
    fun `with the master switch off the reader gets the body as it came`() {
        val text = article().flatten(CleanupOptions(enabled = false)).text()

        assertTrue(text.contains("ВКонтакте"), text)
        assertTrue(text.contains("Другая новость дня"), text)
    }

    private fun com.jocmp.mallet.LinearArticle.text(): String =
        elements.filterIsInstance<LinearText>().joinToString("\n") { it.text }

    private fun article(): Article {
        val now = ZonedDateTime.now()

        return Article(
            id = "1",
            feedID = "1",
            title = "Заголовок статьи",
            author = null,
            contentHTML = contentHTML,
            url = URL("https://example.com/a"),
            summary = "",
            imageURL = null,
            updatedAt = now,
            publishedAt = now,
            read = false,
            starred = false,
        )
    }
}
