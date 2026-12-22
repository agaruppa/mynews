package com.capyreader.app.translation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.5.40 regression: an answer of the endpoint that is the line itself was written down as a
 * translation.
 *
 * The Google GTX endpoint answers the text unchanged when the languages of the request are the
 * same, and it answers a name or an abbreviation with itself. `GoogleGtxEngine` stored every
 * non-blank answer as an `OK` row of `translation_segments` and counted it in `translated`, so the
 * pass reported `titles=113 summaries=112 failed=0` over lines that were never translated, the list
 * read those rows as translations and drew the English headline, and `hasMissing` saw nothing left
 * to ask for — the line was frozen for good.
 */
class GoogleAnswerTranslationTest {
    private val headline = "Learning Action-Conditioned World Model through Point Trajectory Forecasting"

    @Test
    fun `a russian answer for a latin headline is a translation`() {
        assertTrue(
            googleAnswerIsTranslation(
                sourceHtml = headline,
                answerHtml = "Изучение модели мира, обусловленной действием, посредством прогнозирования траектории точки",
                targetLanguage = "ru",
            )
        )
    }

    @Test
    fun `the endpoint answering the line itself for a latin headline is not a translation`() {
        assertFalse(googleAnswerIsTranslation(headline, headline, "ru"))
    }

    @Test
    fun `an answer that only differs in case or spacing is the line itself`() {
        assertFalse(googleAnswerIsTranslation(headline, "  learning action-conditioned   world model through point trajectory forecasting ", "ru"))
    }

    @Test
    fun `a latin brand the endpoint leaves alone is not a translation either`() {
        assertFalse(googleAnswerIsTranslation("GPT-5", "GPT-5", "ru"))
    }

    @Test
    fun `a line already in the target script is allowed to come back unchanged`() {
        // The gate settles such a line before it is sent; if it is sent anyway (an article body),
        // an unchanged answer is not a failure — the letters are the target's own.
        assertTrue(googleAnswerIsTranslation("Привет, мир", "Привет, мир", "ru"))
    }

    @Test
    fun `a blank answer is never a translation`() {
        assertFalse(googleAnswerIsTranslation(headline, "   ", "ru"))
    }

    @Test
    fun `markup of an answer does not change the verdict`() {
        assertFalse(
            googleAnswerIsTranslation(
                sourceHtml = "Learning Action-Conditioned World Model",
                answerHtml = "<b>Learning Action-Conditioned World Model</b>",
                targetLanguage = "ru",
            )
        )
        assertTrue(
            googleAnswerIsTranslation(
                sourceHtml = "Learning Action-Conditioned World Model",
                answerHtml = "<b>Модель мира, обусловленная действием</b>",
                targetLanguage = "ru",
            )
        )
    }
}
