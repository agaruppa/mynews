package com.capyreader.app.ui.articles.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P14fix2: the reader draws the read toggle only for an article of the current issue.
 *
 * An article opened from the archive already happened, and the archive is not a deferred list — the
 * ТЗ leaves no way back into the list, grey or otherwise — so the toggle is not drawn for it. The
 * flag is the one the archive screen put on the route when it opened the article, not a second
 * archive query inside the reader.
 */
class ArticleReadToggleTest {
    @Test
    fun `an article opened from the archive shows no read toggle`() {
        assertFalse(showsReadToggle(openedFromArchive = true))
    }

    @Test
    fun `an article of the current issue keeps its read toggle`() {
        assertTrue(showsReadToggle(openedFromArchive = false))
    }
}
