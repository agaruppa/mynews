package com.capyreader.app.common

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.preference.PreferenceManager
import java.util.Locale

/**
 * 0.5.55: the language of the interface, chosen inside the app (Settings -> Language).
 *
 * The app is Compose on [androidx.activity.ComponentActivity] and does not depend on AppCompat, so
 * `AppCompatDelegate.setApplicationLocales` is not available. The choice is stored under
 * [PREFS_KEY] and applied by wrapping the base context of the application and of every activity
 * ([wrap]); an empty tag means "the system decides" and leaves the context untouched, which is what
 * the Android 13+ per-app language screen writes into the app's configuration.
 */
object AppLanguage {
    const val PREFS_KEY = "app_language"

    /** The tag for "follow the system", including the per-app language of Android 13+. */
    const val SYSTEM = ""

    /**
     * Every language that has a `values-*` translation folder in this repository, plus English.
     * The list is pinned by [AppLanguageTest] so a new folder cannot be forgotten here, and it is
     * the same set `res/xml/locales_config.xml` declares to the system.
     */
    val languageTags: List<String> = listOf(
        "en",
        "ar",
        "be",
        "bg",
        "cs",
        "cy",
        "da",
        "de",
        "el",
        "es",
        "et",
        "eu",
        "fr",
        "gl",
        "hu",
        "in",
        "it",
        "iw",
        "ja",
        "ko",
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

    /** "System language" first, then the translated languages. */
    val options: List<String>
        get() = listOf(SYSTEM) + languageTags

    /** A stored value is only accepted when it is one of the known tags; anything else is system. */
    fun normalize(tag: String?): String {
        val candidate = tag?.trim().orEmpty()

        if (candidate.isEmpty()) {
            return SYSTEM
        }

        return languageTags.firstOrNull { it.equals(candidate, ignoreCase = true) } ?: SYSTEM
    }

    fun localeOf(tag: String): Locale? {
        val normalized = normalize(tag)

        return if (normalized == SYSTEM) null else Locale.forLanguageTag(normalized)
    }

    /**
     * The name of the language in the language itself ("Русский", "Українська"), so the row reads
     * the same whatever the interface is currently in. [systemLabel] is used for [SYSTEM].
     */
    fun displayName(tag: String, systemLabel: String): String {
        val locale = localeOf(tag) ?: return systemLabel
        val name = locale.getDisplayLanguage(locale).ifBlank { locale.language }

        return name.replaceFirstChar { it.titlecase(locale) }
    }

    fun storedTag(context: Context): String {
        val stored = PreferenceManager
            .getDefaultSharedPreferences(context)
            .getString(PREFS_KEY, SYSTEM)

        return normalize(stored)
    }

    fun save(context: Context, tag: String) {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putString(PREFS_KEY, normalize(tag))
            .apply()
    }

    /**
     * The base context of the application and of every activity goes through here. With no stored
     * language the context is returned untouched, so the system (and the per-app language of
     * Android 13+) keeps deciding.
     */
    fun wrap(base: Context): Context {
        val locale = localeOf(storedTag(base)) ?: return base

        Locale.setDefault(locale)

        val configuration = Configuration(base.resources.configuration).apply {
            setLocales(LocaleList(locale))
            setLayoutDirection(locale)
        }

        return base.createConfigurationContext(configuration)
    }
}
