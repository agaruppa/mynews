package com.capyreader.app.translation

import com.capyreader.app.preferences.TranslationEngineMode
import com.capyreader.app.preferences.TranslationEngineOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.5.40 regression: the engine of the feed row in "one engine for everything".
 *
 * The owner's report of 0.5.39: the settings said «Один движок на всё» and showed the chat model,
 * the key was stored, the target was `ru` — and the headline pass wrote `picked=google
 * answered=google`. The screen in that mode shows ONE row (the article engine) and hides the feed
 * row; the pass read the stored feed key, which for an install that had never picked one was not
 * stored at all and therefore the build's default (Google). Switching the mode wrote the mode and
 * nothing else.
 *
 * The rule is a plain function so it can be held here, without Android.
 */
class SingleEngineFeedTest {
    @Test
    fun `in single mode the feed engine is the article engine the screen shows`() {
        assertEquals(
            TranslationEngineOption.LLM,
            feedEngineInMode(
                mode = TranslationEngineMode.SINGLE,
                feed = TranslationEngineOption.GOOGLE,
                article = TranslationEngineOption.LLM,
            ),
        )
    }

    @Test
    fun `the owners install - feed key never stored, article key is the chat model`() {
        // storedFeedEngine == null was read as the build default (google); the single engine is llm
        assertEquals(
            TranslationEngineOption.LLM,
            feedEngineInMode(
                mode = TranslationEngineMode.SINGLE,
                feed = null,
                article = TranslationEngineOption.LLM,
            ),
        )
    }

    @Test
    fun `single mode falls back to the feed answer when nothing else is stored`() {
        assertEquals(
            TranslationEngineOption.MLKIT,
            feedEngineInMode(
                mode = TranslationEngineMode.SINGLE,
                feed = TranslationEngineOption.MLKIT,
                article = null,
            ),
        )
    }

    @Test
    fun `single mode with nothing stored stays unstored so the build default wins`() {
        assertNull(
            feedEngineInMode(
                mode = TranslationEngineMode.SINGLE,
                feed = null,
                article = null,
            ),
        )
    }

    @Test
    fun `mixed mode keeps the feed answer alone`() {
        assertEquals(
            TranslationEngineOption.GOOGLE,
            feedEngineInMode(
                mode = TranslationEngineMode.MIXED,
                feed = TranslationEngineOption.GOOGLE,
                article = TranslationEngineOption.LLM,
            ),
        )
        assertNull(
            feedEngineInMode(
                mode = TranslationEngineMode.MIXED,
                feed = null,
                article = TranslationEngineOption.LLM,
            ),
        )
    }

    @Test
    fun `the pass report says which mode it ran in and how many answers were not translations`() {
        val report = TitleTranslator.Report(
            pickedEngine = "llm",
            engineTag = "llm",
            target = "ru",
            mode = TranslationEngineMode.SINGLE.id,
            untranslated = 3,
            samples = listOf("sample 1: \"Learning Action-Conditioned\" hash=abcdef012345 cache=none list=none"),
        )

        val text = TitlePassReportText.format(report, at = 0L)

        assertTrue(text, text.contains("picked=llm answered=llm target=ru mode=single"))
        assertTrue(text, text.contains("untranslated=3"))
        assertTrue(text, text.contains("sample 1: \"Learning Action-Conditioned\""))
    }
}
