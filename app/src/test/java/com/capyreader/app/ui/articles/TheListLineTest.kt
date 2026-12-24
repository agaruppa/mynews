package com.capyreader.app.ui.articles

import com.jocmp.capy.Article
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Наряд 4a: the two lines a list row draws are decided by [toItem], before any layout reads the
 * article — the headline and the excerpt under it. The rule is one for both lines: the cached
 * translation when there is one, the article's own line when there is not.
 */
class TheListLineTest {
    private val article: Article = mockk {
        every { title } returns "Hello"
        every { summary } returns "A one-line teaser"
    }

    @Test
    fun `a translated excerpt is the line the row shows`() {
        val translated = TranslatedLines(title = "Привет", summary = "Одна строка анонса")

        val item = article.toItem(translated)

        assertEquals("Привет", item.displayTitle)
        assertEquals("Одна строка анонса", item.displaySummary)
    }

    @Test
    fun `without a translation the row keeps the original lines`() {
        val item = article.toItem(null)

        assertEquals("Hello", item.displayTitle)
        assertEquals("A one-line teaser", item.displaySummary)
    }

    @Test
    fun `a translation of the headline alone leaves the original excerpt in place`() {
        val item = article.toItem(TranslatedLines(title = "Привет"))

        assertEquals("Привет", item.displayTitle)
        assertEquals("A one-line teaser", item.displaySummary)
    }

    @Test
    fun `an article without an excerpt has none to show`() {
        val bare = mockk<Article> {
            every { title } returns "Hello"
            every { summary } returns ""
        }

        assertNull(bare.toItem(TranslatedLines(title = "Привет")).displaySummary)
    }
}
