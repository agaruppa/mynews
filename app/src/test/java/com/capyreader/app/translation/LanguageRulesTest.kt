package com.capyreader.app.translation

import com.jocmp.capy.translation.languagesMatch
import com.jocmp.capy.translation.normalizeLanguageTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The language code and the letters, on their own: two rules of the same-language check that need no
 * detector, no database and no Android.
 */
class LanguageRulesTest {
    @Test
    fun `a regional tag is its language, and nothing else is a language`() {
        // Rule 1: ISO 639-1, two letters — "en-CA" is "en".
        assertEquals("en", normalizeLanguageTag("en-CA"))
        assertEquals("ru", normalizeLanguageTag("ru-RU"))
        assertEquals("pt", normalizeLanguageTag("pt-BR"))
        assertEquals("sr", normalizeLanguageTag("sr-Latn"))

        // Unknown, undetected, empty: no language at all, never a string that matches something.
        assertNull(normalizeLanguageTag(null))
        assertNull(normalizeLanguageTag(""))
        assertNull(normalizeLanguageTag("  "))
        assertNull(normalizeLanguageTag("und"))
        assertNull(normalizeLanguageTag("not-a-language"))

        assertTrue(languagesMatch("en-CA", "en"))
        assertTrue(languagesMatch("ru-RU", "ru"))
        assertFalse(languagesMatch("en", "ru"))
        assertFalse(languagesMatch("und", "en"))
        assertFalse(languagesMatch(null, "en"))
    }

    @Test
    fun `a latin-only headline is not russian and a cyrillic text is not english`() {
        // Rule 3: the alphabet, before the detector.
        assertEquals(
            AlphabetVerdict.NOT_TARGET,
            AlphabetRules.verdict("Apple launches iPhone 17 Pro", "ru"),
        )
        assertEquals(
            AlphabetVerdict.NOT_TARGET,
            AlphabetRules.verdict("Встреча прошла в Пекине", "en"),
        )

        // Script present: the letters prove nothing, and the detector decides.
        assertEquals(
            AlphabetVerdict.UNCLEAR,
            AlphabetRules.verdict("Встреча прошла в Пекине", "ru"),
        )
        assertEquals(AlphabetVerdict.UNCLEAR, AlphabetRules.verdict("Hello", "en"))

        // No letters at all is no evidence, not an answer.
        assertEquals(AlphabetVerdict.UNCLEAR, AlphabetRules.verdict("17 — 42", "ru"))

        // A target outside both alphabets is left to the detector.
        assertEquals(AlphabetVerdict.UNCLEAR, AlphabetRules.verdict("Hello", "zh"))
    }

    @Test
    fun `a feed lends the language most of its last articles are in`() {
        val cache = FeedLanguageCache()

        assertNull(cache.dominant("feed-1"))

        cache.record("feed-1", "en-CA")
        cache.record("feed-1", "en")
        cache.record("feed-1", "ru")

        assertEquals("en", cache.dominant("feed-1"))
        assertNull("another feed knows nothing of this one", cache.dominant("feed-2"))
    }

    @Test
    fun `a tie goes to the newest article of the feed`() {
        val cache = FeedLanguageCache()

        cache.record("feed-1", "ru")
        cache.record("feed-1", "en")

        assertEquals("en", cache.dominant("feed-1"))
    }

    @Test
    fun `a feed keeps the last ten articles and the cache the last two hundred feeds`() {
        val small = FeedLanguageCache(maxFeeds = 2, perFeed = 3)

        listOf("ru", "ru", "ru", "en", "en").forEach { small.record("feed-1", it) }

        assertEquals("the oldest of the five is dropped", "en", small.dominant("feed-1"))

        listOf("feed-0", "feed-1", "feed-2").forEach { small.record(it, "en") }

        assertEquals("the oldest feed is dropped past the cap", 2, small.size())
        assertNull(small.dominant("feed-0"))
        assertEquals("en", small.dominant("feed-2"))

        assertEquals(200, FeedLanguageCache.MAX_FEEDS)
        assertEquals(10, FeedLanguageCache.PER_FEED)
    }

    @Test
    fun `a decision turns on the target, the alphabet and the engine`() {
        val gate = TranslationLanguageGate(detect = { "en" })

        assertEquals(
            LanguageDecision.Action.SAME_LANGUAGE,
            gate.decide(text = "Встреча прошла в Пекине", target = "ru-RU", onDevice = true, known = "ru").action,
        )

        val byAlphabet = gate.decide(
            text = "Apple launches iPhone 17 Pro",
            target = "ru",
            onDevice = true,
            known = null,
        )

        assertEquals(LanguageDecision.Action.TRANSLATE, byAlphabet.action)
        assertTrue("the letters flag the text", byAlphabet.byAlphabet)

        // Nothing can name the text: the on-device engine is not sent it, the chat model is.
        val unnamed = TranslationLanguageGate(detect = { "und" })

        assertEquals(
            LanguageDecision.Action.LEAVE_ORIGINAL,
            unnamed.decide(text = "17 — 42", target = "ru", onDevice = true).action,
        )
        assertEquals(
            LanguageDecision.Action.TRANSLATE,
            unnamed.decide(text = "17 — 42", target = "ru", onDevice = false).action,
        )
    }

    @Test
    fun `the letters never decide alone and a latin-only line is named before ml kit is asked`() {
        // The defect this covers: the alphabet branch answered "translate" with no language at all,
        // ML Kit then found no source to pick a model by and the pass reported a missing model on
        // two thirds of its lines. A latin-only line under a Russian target is the same case.
        val latinOnly = "Apple launches iPhone 17 Pro"

        var calls = 0
        val detected = TranslationLanguageGate(detect = { calls++; "en" })
        val named = detected.decide(text = latinOnly, target = "ru", onDevice = true)

        assertEquals(LanguageDecision.Action.TRANSLATE, named.action)
        assertEquals("the text is named, the engine is told what to translate from", "en", named.language)
        assertTrue("the letters still said the target's script is absent", named.byAlphabet)
        assertEquals("the detector named the text", 1, calls)

        // A language the feed has already given: it wins, and the detector is not asked at all.
        calls = 0
        val fromFeed = detected.decide(text = latinOnly, target = "ru", onDevice = true, known = "en-CA")

        assertEquals(LanguageDecision.Action.TRANSLATE, fromFeed.action)
        assertEquals("en", fromFeed.language)
        assertEquals("a known language costs no detector call", 0, calls)

        // No detector answer at all: the on-device engine is not sent the line, it keeps its words.
        val unnamed = TranslationLanguageGate(detect = { "und" })
        val left = unnamed.decide(text = latinOnly, target = "ru", onDevice = true)

        assertEquals(LanguageDecision.Action.LEAVE_ORIGINAL, left.action)
        assertTrue(left.undetected)
        assertNull(left.language)

        // No detector answer, the chat model: asked anyway, and the answer may name the language.
        val sent = unnamed.decide(text = latinOnly, target = "ru", onDevice = false)

        assertEquals(LanguageDecision.Action.TRANSLATE, sent.action)
        assertTrue(sent.undetected)

        // 0.5.38: the letters say "not Russian" and the detector says Russian. The detector is
        // wrong — the target's script is absent from the line — and its answer used to win: the
        // line was written into the cache as SAME_LANGUAGE and stayed English for good. Now the
        // contradiction leaves the language unnamed: the on-device engine is not sent the line,
        // the chat model is asked, and the line is never settled as the target.
        val contradiction = TranslationLanguageGate(detect = { "ru" }).decide(
            text = latinOnly,
            target = "ru",
            onDevice = true,
        )

        assertEquals(LanguageDecision.Action.LEAVE_ORIGINAL, contradiction.action)
        assertNull("a language the letters contradict is not passed on", contradiction.language)
        assertTrue(contradiction.byAlphabet)

        val chatModel = TranslationLanguageGate(detect = { "ru" }).decide(
            text = latinOnly,
            target = "ru",
            onDevice = false,
        )

        assertEquals(LanguageDecision.Action.TRANSLATE, chatModel.action)
        assertNull(chatModel.language)
    }
}
