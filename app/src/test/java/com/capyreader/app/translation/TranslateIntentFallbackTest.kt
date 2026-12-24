package com.capyreader.app.translation

import android.app.Application
import android.content.ClipboardManager
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.koin.core.context.stopKoin
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * M11: Google Translate is a manual web action only — the page translation when the article has a
 * link, the text in the clipboard otherwise. No ACTION_SEND, no chosen package.
 */
@RunWith(RobolectricTestRunner::class)
class TranslateIntentFallbackTest {
    private lateinit var application: Application
    private lateinit var translator: TranslateIntentFallback

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        translator = TranslateIntentFallback(application)
        shadowOf(application).clearNextStartedActivities()
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `googleTranslateWebUrl encodes the link`() {
        assertEquals(
            "https://translate.google.com/translate?sl=auto&tl=ru&u=https%3A%2F%2Fex.com%2Fa%3Fb%3D1",
            googleTranslateWebUrl("https://ex.com/a?b=1", "ru"),
        )
    }

    @Test
    fun `an article with a link opens the translated page`() {
        translator.open(
            title = "Hello",
            url = "https://ex.com/a?b=1",
            text = "<p>Hello</p>",
            targetLanguage = "ru",
        )

        val intent = nextIntent()

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(
            "https://translate.google.com/translate?sl=auto&tl=ru&u=https%3A%2F%2Fex.com%2Fa%3Fb%3D1",
            intent.data.toString(),
        )
    }

    @Test
    fun `an article without a link copies its text and opens the translator`() {
        translator.open(
            title = "Hello",
            url = null,
            text = "<p>Hello <b>world</b></p>",
            targetLanguage = "ru",
        )

        val intent = nextIntent()

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(
            "https://translate.google.com/?sl=auto&tl=ru&op=translate",
            intent.data.toString(),
        )

        val clipboard = application.getSystemService(ClipboardManager::class.java)
        val copied = clipboard?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()

        assertTrue(copied.contains("Hello"))
        assertTrue(copied.contains("world"))
        assertFalse(copied.contains("<b>"))
    }

    @Test
    fun `plainText keeps the title above the body`() {
        assertEquals(
            "Hello\n\nBody text",
            plainText(title = "Hello", html = "<p>Body text</p>"),
        )
    }

    @Test
    fun `plainText is cut to the clipboard limit`() {
        val long = "a".repeat(20_000)

        assertEquals(5_000, plainText(title = "", html = long).length)
    }

    private fun nextIntent(): Intent {
        val started = shadowOf(application).nextStartedActivity

        assertNotNull("no activity was started", started)

        return started
    }
}
