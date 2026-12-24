package com.capyreader.app.translation

import com.jocmp.capy.translation.normalizeLanguageTag

/**
 * The language of a text, decided before anything is spent on it: the alphabet first (0 ms, no
 * dependency), then the platform detector, then the policy of the engine that would answer.
 *
 * The case this exists for: the headline of a row is short, and a short headline with a Latin
 * product name in it — "Apple выпустила iPhone 17 Pro" — used to be read as the target language on
 * its own and skipped as "already in Russian". The detector now reads the headline glued to the
 * excerpt, the letters settle the texts whose script cannot be the target at all, and a text the
 * detector cannot name is no longer silently taken for the target language.
 *
 * The platform detector reports no number, only a tag or `und` (see [LanguageDetector]): there is no
 * confidence to threshold, so the rules are the tag and the alphabet.
 */

/** The letters of a text, split by script — the whole input of [AlphabetRules]. */
data class AlphabetCounts(val cyrillic: Int, val latin: Int) {
    val total: Int get() = cyrillic + latin
}

/** What the letters alone say about a text, before any detector runs. */
enum class AlphabetVerdict {
    /** The target's script is absent: the text cannot be in the target language. */
    NOT_TARGET,

    /** The letters prove nothing either way; the detector decides. */
    UNCLEAR,
}

/**
 * Two alphabets are enough for the question the pass asks: is the target's script there at all.
 * The blocks are the Unicode ones, not a spell-checker: no dependency, no table to ship.
 */
object AlphabetRules {
    /** The target languages written in Cyrillic. */
    val CYRILLIC_TARGETS = setOf("ru", "uk", "bg", "sr", "mk", "be")

    /** The target languages written in Latin. */
    val LATIN_TARGETS = setOf("en", "fr", "de", "es", "it", "pt", "nl")

    fun counts(text: CharSequence): AlphabetCounts {
        var cyrillic = 0
        var latin = 0

        text.forEach { character ->
            when {
                character.isCyrillic() -> cyrillic++
                character.isLatin() -> latin++
            }
        }

        return AlphabetCounts(cyrillic = cyrillic, latin = latin)
    }

    fun verdict(text: CharSequence, target: String?): AlphabetVerdict {
        val counts = counts(text)

        // Digits, emoji, a stray dash: no evidence, and a detector asked about it answers nothing.
        if (counts.total == 0) return AlphabetVerdict.UNCLEAR

        val language = normalizeLanguageTag(target) ?: return AlphabetVerdict.UNCLEAR

        // A Cyrillic target and not one Cyrillic letter: a Latin-only headline is English, not
        // Russian with an English word in it.
        if (language in CYRILLIC_TARGETS && counts.cyrillic == 0) {
            return AlphabetVerdict.NOT_TARGET
        }

        // A Latin target and the text is mostly Cyrillic with no Latin at all.
        if (language in LATIN_TARGETS && counts.latin == 0 && counts.cyrillic * 2 > counts.total) {
            return AlphabetVerdict.NOT_TARGET
        }

        return AlphabetVerdict.UNCLEAR
    }

    private fun Char.isCyrillic(): Boolean =
        this in '\u0400'..'\u04FF' ||
            this in '\u0500'..'\u052F' ||
            this in '\u1C80'..'\u1C8F' ||
            this in '\u2DE0'..'\u2DFF' ||
            this in '\uA640'..'\uA69F'

    private fun Char.isLatin(): Boolean =
        this in 'A'..'Z' ||
            this in 'a'..'z' ||
            this in '\u00C0'..'\u024F' ||
            this in '\u1E00'..'\u1EFF'
}

/**
 * The languages this process has already seen per feed, the last [PER_FEED] of each, in memory and
 * nothing else: a headline with no excerpt under it borrows the language of its own feed instead of
 * being detected on its own few words.
 *
 * The map is bounded by [MAX_FEEDS] and drops the least recently used feed past it, so a reader with
 * a thousand feeds cannot grow it without end.
 */
class FeedLanguageCache(
    private val maxFeeds: Int = MAX_FEEDS,
    private val perFeed: Int = PER_FEED,
) {
    private val feeds = object : LinkedHashMap<String, ArrayDeque<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, ArrayDeque<String>>,
        ): Boolean = size > maxFeeds
    }

    /** One detected language of one article of [feedID]. Nothing is remembered about a blank feed. */
    @Synchronized
    fun record(feedID: String?, language: String?) {
        val feed = feedID?.takeIf { it.isNotBlank() } ?: return
        val code = normalizeLanguageTag(language) ?: return

        val seen = feeds.getOrPut(feed) { ArrayDeque() }

        seen.addLast(code)

        while (seen.size > perFeed) {
            seen.removeFirst()
        }
    }

    /**
     * The language most of the last [PER_FEED] articles of [feedID] are in — a tie goes to the newest
     * of them — or null while the feed has told this process nothing yet.
     */
    @Synchronized
    fun dominant(feedID: String?): String? {
        val seen = feedID?.let { feeds[it] } ?: return null

        if (seen.isEmpty()) return null

        val counted = mutableMapOf<String, Int>()

        seen.forEach { language -> counted[language] = (counted[language] ?: 0) + 1 }

        var dominant: String? = null
        var best = 0

        seen.forEach { language ->
            val count = counted.getValue(language)

            // `>=` walks from the oldest to the newest, so the newest of the leaders wins a tie.
            if (count >= best) {
                dominant = language
                best = count
            }
        }

        return dominant
    }

    @Synchronized
    fun size(): Int = feeds.size

    @Synchronized
    fun clear() = feeds.clear()

    companion object {
        /** Feeds remembered at once; the oldest one is dropped past this. */
        const val MAX_FEEDS = 200

        /** Articles of a feed whose language is kept — "the last ten" of the brief. */
        const val PER_FEED = 10

        /** The cache of the process: a pass builds its own translator and still reads this one. */
        val shared = FeedLanguageCache()
    }
}

/**
 * One decision about one text, taken before a request is built: skip it, translate it, or leave it
 * where it is. Everything the caller needs to act is here, so the policy lives in one place.
 */
data class LanguageDecision(
    val action: Action,
    /** ISO 639-1 of the text when it could be named — the language the engine is told. */
    val language: String? = null,
    /**
     * The alphabet flagged the text — the target's script is absent, or practically so. The detector
     * may still have been asked to name it (see [TranslationLanguageGate.decide]).
     */
    val byAlphabet: Boolean = false,
    /** Nothing could name the language — no letter evidence, no feed history, no detector answer. */
    val undetected: Boolean = false,
) {
    enum class Action {
        /** Already in the target language: nothing to send, the cache is told so. */
        SAME_LANGUAGE,

        /** Send it — the engine answers with the text unchanged if it turns out to be the target. */
        TRANSLATE,

        /** Leave the original: the on-device engine cannot translate a language it cannot name. */
        LEAVE_ORIGINAL,
    }
}

/**
 * The same-language check, in the order the brief asks for: normalize, alphabet, detector, and the
 * engine's own policy for a text no detector could name.
 *
 * [onDevice] is the ML Kit engine — it needs a source language to pick a model, so an unnamed text is
 * left alone rather than sent; the chat model is asked anyway, because its prompt returns a segment
 * already in the target language untouched and the next pass learns the language from the answer.
 */
class TranslationLanguageGate(
    private val detect: (String) -> String,
    private val feedLanguages: FeedLanguageCache = FeedLanguageCache.shared,
) {
    fun remember(feedID: String?, language: String?) = feedLanguages.record(feedID, language)

    fun dominantLanguage(feedID: String?): String? = feedLanguages.dominant(feedID)

    /**
     * [text] is what the alphabet reads — the whole text, or the headline glued to the excerpt.
     * [known] is a language already established for this feed: when it is there the detector is not
     * asked at all.
     *
     * A text the letters flag as [AlphabetVerdict.NOT_TARGET] still has to be named: the on-device
     * engine picks its model by source language, and a decision without one reached it as "no model"
     * (MODEL_NOT_FOUND) on two thirds of a pass. So the alphabet only sets
     * [LanguageDecision.byAlphabet]; the language comes from [known] or the detector, as it does for
     * the rest.
     */
    fun decide(
        text: String,
        target: String,
        onDevice: Boolean,
        known: String? = null,
    ): LanguageDecision {
        val targetLanguage = normalizeLanguageTag(target)

        if (targetLanguage == null) {
            // No target language is not a comparison: the caller's own rules decide what to do.
            return LanguageDecision(action = LanguageDecision.Action.TRANSLATE)
        }

        val byAlphabet = AlphabetRules.verdict(text, targetLanguage) == AlphabetVerdict.NOT_TARGET

        val named = normalizeLanguageTag(known) ?: normalizeLanguageTag(detect(text))

        // 0.5.38: the letters are authoritative. [AlphabetVerdict.NOT_TARGET] means the script of
        // the target language is absent from the text, so the text cannot be in the target
        // language — and a detector that names the target for it (the platform one reads a short
        // Latin headline as the phone's own language) is simply wrong. That wrong answer used to
        // win: the line was written into the cache as "already in the target language" under the
        // feed engine, every later pass and every article of the same headline read that row and
        // sent nothing, and the headline stayed in its own language for good. When the two
        // disagree the language is left unnamed (the chat model is given the line and answers an
        // already-target segment unchanged) and the line is never settled as the target.
        val language = if (byAlphabet && named == targetLanguage) null else named

        if (language == null) {
            return if (onDevice) {
                LanguageDecision(
                    action = LanguageDecision.Action.LEAVE_ORIGINAL,
                    byAlphabet = byAlphabet,
                    undetected = true,
                )
            } else {
                LanguageDecision(
                    action = LanguageDecision.Action.TRANSLATE,
                    byAlphabet = byAlphabet,
                    undetected = true,
                )
            }
        }

        return if (language == targetLanguage) {
            LanguageDecision(
                action = LanguageDecision.Action.SAME_LANGUAGE,
                language = language,
                byAlphabet = byAlphabet,
            )
        } else {
            LanguageDecision(
                action = LanguageDecision.Action.TRANSLATE,
                language = language,
                byAlphabet = byAlphabet,
            )
        }
    }
}
