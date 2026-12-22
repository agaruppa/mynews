package com.capyreader.app.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 0.5.38 regression: the letters beat the detector.
 *
 * The platform detector reads a short Latin headline on a Russian phone as Russian. The gate used
 * to believe it: the headline was decided "already in the target language", written into the cache
 * under the headline's hash as SAME_LANGUAGE, and from then on the pass, the article and the list
 * all read that row and asked for nothing — the headline stayed in English for good. The alphabet
 * says the target's script is absent from the line, which is proof the line is not in the target
 * language; that verdict now wins.
 *
 * Plain JUnit on purpose: no Robolectric, so it runs on the build machine (the Robolectric native
 * runtime has no aarch64 Linux build).
 */
class TranslationLanguageGateTest {
    private fun gate(detected: String) = TranslationLanguageGate(detect = { detected })

    @Test
    fun aLatinHeadlineNamedRussianIsStillTranslated() {
        val decision = gate(detected = "ru").decide(
            text = "Apple launches iPhone 17 Pro",
            target = "ru",
            onDevice = false,
        )

        assertEquals(LanguageDecision.Action.TRANSLATE, decision.action)
        assertNull("a detector answer the letters contradict is not passed to the engine", decision.language)
        assertEquals(true, decision.byAlphabet)
        assertEquals(true, decision.undetected)
    }

    @Test
    fun aLatinHeadlineNamedRussianIsNotWrittenDownAsTheTargetOnTheDeviceEngine() {
        val decision = gate(detected = "ru").decide(
            text = "Apple launches iPhone 17 Pro",
            target = "ru",
            onDevice = true,
        )

        // The on-device engine needs a source language; the wrong one is not handed to it, and the
        // line is left alone rather than settled as "already Russian".
        assertEquals(LanguageDecision.Action.LEAVE_ORIGINAL, decision.action)
        assertNull(decision.language)
    }

    @Test
    fun aLatinHeadlineNamedEnglishIsTranslatedWithItsLanguage() {
        val decision = gate(detected = "en").decide(
            text = "Apple launches iPhone 17 Pro",
            target = "ru",
            onDevice = false,
        )

        assertEquals(LanguageDecision.Action.TRANSLATE, decision.action)
        assertEquals("en", decision.language)
    }

    @Test
    fun aRussianHeadlineIsStillLeftAlone() {
        val decision = gate(detected = "ru").decide(
            text = "Встреча прошла в Пекине",
            target = "ru",
            onDevice = false,
        )

        assertEquals(LanguageDecision.Action.SAME_LANGUAGE, decision.action)
        assertEquals("ru", decision.language)
    }

    @Test
    fun aFeedLanguageThatContradictsTheLettersDoesNotWinEither() {
        val decision = gate(detected = "en").decide(
            text = "Apple launches iPhone 17 Pro",
            target = "ru",
            onDevice = false,
            known = "ru",
        )

        assertEquals(LanguageDecision.Action.TRANSLATE, decision.action)
        assertNull(decision.language)
    }
}
