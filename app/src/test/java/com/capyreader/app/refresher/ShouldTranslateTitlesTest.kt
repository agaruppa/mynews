package com.capyreader.app.refresher

import com.capyreader.app.preferences.TranslationTrigger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule of the title pass, on its own: the headlines of the list are translated after a refresh
 * in every mode but "never". The article modes — "on open", "on the button", "in the background" —
 * say when a body is translated; they never meant that a headline was left in its own language,
 * which is what the pass asked before this rule and why "on open" and "on the button" installed
 * nothing.
 */
class ShouldTranslateTitlesTest {
    @Test
    fun `in the background the headlines are translated`() {
        assertTrue(shouldTranslateTitles(TranslationTrigger.BACKGROUND))
    }

    @Test
    fun `on open the headlines are translated`() {
        assertTrue(shouldTranslateTitles(TranslationTrigger.ON_OPEN))
    }

    @Test
    fun `on the button the headlines are translated`() {
        assertTrue(shouldTranslateTitles(TranslationTrigger.ON_BUTTON))
    }

    @Test
    fun `never leaves the headlines alone`() {
        assertFalse(shouldTranslateTitles(TranslationTrigger.NEVER))
    }
}
