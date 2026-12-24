package com.capyreader.app.preferences

/**
 * M12: how an article gets translated.
 *
 * [id] is what goes into preferences and it matches
 * [com.jocmp.capy.translation.TranslationEngine.engineTag]. [MANUAL] is not an engine at all: it
 * leaves the article alone and keeps "Open in Google Translate" as the only path.
 */
enum class TranslationEngineOption(val id: String) {
    /** The owner's main online engine: the public Google endpoint, no key, no account. */
    GOOGLE("google"),
    LLM("llm"),
    MLKIT("mlkit"),
    MANUAL("manual"),
    ;

    companion object {
        /**
         * 3B: Google, which needs no key and no account, so a fresh install translates without any
         * setup. A stored answer is never overwritten by this — it is only what a build with no
         * answer, and a stored "manual", are read as.
         */
        val default = GOOGLE

        fun fromId(id: String): TranslationEngineOption = entries.firstOrNull { it.id == id } ?: default
    }
}

/**
 * P1: one engine for everything, or one for the feed and one for the article. The feed row covers
 * the headlines and the excerpts the list shows; the article row covers the body.
 *
 * [MIXED] is the default: both rows then start from whatever the single `engine` answer was, so an
 * install from 0.5.8 reads as two engines that happen to be the same one.
 */
enum class TranslationEngineMode(val id: String) {
    MIXED("mixed"),
    SINGLE("single"),
    ;

    companion object {
        val default = MIXED

        fun fromId(id: String): TranslationEngineMode = entries.firstOrNull { it.id == id } ?: default
    }
}

/**
 * M12: when a translation runs without the owner pressing anything. "In the background" is a pass
 * after a feed refresh; it never runs on its own without a cap.
 *
 * The default is [OFF]: a fresh install translates nothing by itself, so an article opens in the
 * language the feed wrote it in. An install from M11 is moved by [AppPreferences] instead, and the
 * old switch meant "on open".
 */
enum class TranslationWhen(val id: String) {
    OFF("off"),
    ON_OPEN("on_open"),
    BACKGROUND("background"),
    ;

    companion object {
        val default = OFF

        fun fromId(id: String): TranslationWhen = entries.firstOrNull { it.id == id } ?: default
    }
}

/**
 * P1: the single answer to "when does a translation run by itself" — never, when an article opens,
 * only when the owner presses the button, or in the background after a feed refresh. It replaces
 * the set of `TranslationOnOpenTrigger`s that used to sit next to [TranslationWhen]: two answers to
 * one question are one too many, and the old "translate on load" switch is now just [BACKGROUND].
 *
 * An install from 0.5.8 has nothing stored here, so the answer is read from [TranslationWhen] and
 * from the old "translate on load" switch — see `AppPreferences.translationTrigger`.
 *
 * The default is [NEVER]: a fresh install translates only when the owner presses the button.
 */
enum class TranslationTrigger(val id: String) {
    NEVER("never"),
    ON_OPEN("on_open"),
    ON_BUTTON("on_button"),
    BACKGROUND("background"),
    ;

    companion object {
        val default = NEVER

        fun fromId(id: String): TranslationTrigger = entries.firstOrNull { it.id == id } ?: default
    }
}

/**
 * M12: which articles are translated. "All" drops the same-language check, so an article already in
 * the target language is translated as well.
 */
enum class TranslationLanguages(val id: String) {
    DIFFER("differ"),
    ALL("all"),
    ;

    companion object {
        val default = DIFFER

        fun fromId(id: String): TranslationLanguages = entries.firstOrNull { it.id == id } ?: default
    }
}
