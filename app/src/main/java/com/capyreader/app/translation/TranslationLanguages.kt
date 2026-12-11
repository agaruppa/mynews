package com.capyreader.app.translation

import java.util.Locale

/**
 * The languages a translation can be asked for — one list for the settings screen and for the
 * first-launch question, so the two can never offer different answers.
 *
 * The codes are the ones the interface already ships in `res/xml/locales_config.xml`, plus `ru`
 * and `en`, the two the owner reads. A code here is always an explicit choice: there is no empty
 * entry and no "same as the system", because a phone set to English says nothing about the
 * language the owner wants the news in.
 */
object TranslationTargetLanguages {
    /** ISO 639-1 codes — and the three regional tags the interface already uses — in that order. */
    val codes: List<String> = listOf(
        "ar",
        "bg",
        "cs",
        "cy",
        "de",
        "el",
        "en",
        "es",
        "et",
        "eu",
        "fr",
        "gl",
        "in",
        "it",
        "lv",
        "ml",
        "nb",
        "ne",
        "nl",
        "pl",
        "pt",
        "pt-BR",
        "ro",
        "ru",
        "sr-Latn",
        "sv",
        "ta",
        "tr",
        "uk",
        "zh-CN",
        "zh-TW",
    )

    /**
     * The name of a language in that language — "Русский", "English", "Deutsch" — so the owner
     * picks a language in the language itself instead of reading it through the phone's own.
     */
    fun displayName(code: String): String {
        if (code.isBlank()) return ""

        val locale = Locale.forLanguageTag(code)
        val name = locale.getDisplayName(locale).ifBlank { code }

        return name.replaceFirstChar { it.titlecase(locale) }
    }

    /**
     * What the first-launch question starts on: the language of the interface when the list has
     * it, English otherwise. A starting point of the dialog, never an answer stored on its own.
     */
    fun systemDefault(): String {
        val language = Locale.getDefault().language

        return language.takeIf { it in codes } ?: FALLBACK
    }

    private const val FALLBACK = "en"
}
