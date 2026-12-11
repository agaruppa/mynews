package com.capyreader.app.common

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * P10: the Russian interface must not keep English text.
 *
 * The test reads the two default sets straight from the source tree — `values/` (English) and
 * `values-ru/` (Russian) — and holds them to three rules:
 *
 *  a) every English key is present in the Russian set;
 *  b) every Russian key is present in the English set (a stale key is a defect too);
 *  c) no Russian value repeats its English value word for word, unless the key is listed in
 *     [EQUAL_BY_DESIGN] with a written reason.
 *
 * Keys marked `translatable="false"` in either file are brand names the platform itself must not
 * translate; they take no part in rules (a) and (b). Rule (c) still sees them — an untranslated
 * Russian value is never skipped silently, only excused by name in [EQUAL_BY_DESIGN].
 *
 * The other thirty-odd locales are out of P10's scope by the specification.
 */
class StringParityTest {
    @Test
    fun everyEnglishKeyIsInTheRussianSet() {
        val nonTranslatable = englishNonTranslatableKeys + russianNonTranslatableKeys
        val missing = (english.keys - nonTranslatable - russian.keys).sorted()

        assertEquals(
            "values-ru/strings.xml is missing ${missing.size} key(s): $missing",
            emptyList<String>(),
            missing,
        )
    }

    @Test
    fun everyRussianKeyIsInTheEnglishSet() {
        val nonTranslatable = englishNonTranslatableKeys + russianNonTranslatableKeys
        val extra = (russian.keys - nonTranslatable - english.keys).sorted()

        assertEquals(
            "values/strings.xml is missing ${extra.size} key(s): $extra",
            emptyList<String>(),
            extra,
        )
    }

    @Test
    fun noRussianValueIsWordForWordEnglish() {
        val untranslated = english.keys
            .filter { key -> english[key] == russian[key] }
            .filterNot { key -> EQUAL_BY_DESIGN.containsKey(key) }
            .sorted()

        assertEquals(
            "Russian values still word-for-word English: $untranslated. " +
                "Translate them, or add each key to EQUAL_BY_DESIGN with a reason.",
            emptyList<String>(),
            untranslated,
        )
    }

    @Test
    fun everyExceptionInTheListStillNeedsIt() {
        // A key that has since been translated must lose its excuse, otherwise the list rots into
        // a blanket skip.
        val stale = EQUAL_BY_DESIGN.keys
            .filter { key -> english[key] != russian[key] }
            .sorted()

        assertEquals(
            "EQUAL_BY_DESIGN no longer differs between the sets, drop these keys: $stale",
            emptyList<String>(),
            stale,
        )
    }

    private val english: Map<String, String> = readStrings(ENGLISH).values
    private val russian: Map<String, String> = readStrings(RUSSIAN).values
    private val englishNonTranslatableKeys: Set<String> = readStrings(ENGLISH).nonTranslatable
    private val russianNonTranslatableKeys: Set<String> = readStrings(RUSSIAN).nonTranslatable

    private data class Strings(val values: Map<String, String>, val nonTranslatable: Set<String>)

    private fun readStrings(path: String): Strings {
        val file = File(resDirectory, path)

        check(file.isFile) { "Missing strings file: ${file.absolutePath}" }

        val document = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(file)
        val nodes = document.getElementsByTagName("string")
        val values = linkedMapOf<String, String>()
        val nonTranslatable = linkedSetOf<String>()

        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as Element
            val name = element.getAttribute("name")

            values[name] = element.textContent.trim()

            if (element.getAttribute("translatable") == "false") {
                nonTranslatable.add(name)
            }
        }

        check(values.isNotEmpty()) { "No <string> entries parsed from ${file.absolutePath}" }

        return Strings(values = values, nonTranslatable = nonTranslatable)
    }

    private companion object {
        const val ENGLISH = "values/strings.xml"
        const val RUSSIAN = "values-ru/strings.xml"

        /**
         * Unit tests start in the Gradle module directory, but a run from the repository root is
         * just as likely; walk up from `user.dir` to the directory that owns `settings.gradle.kts`
         * and take the resource root from there.
         */
        val resDirectory: File = run {
            val start = File(System.getProperty("user.dir") ?: ".").absoluteFile
            val root = generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile }
                ?: error("No settings.gradle.kts above ${start.absolutePath}")
            val candidates = listOf(
                File(root, "app/src/main/res"),
                File(root, "src/main/res"),
            )

            candidates.firstOrNull { File(it, ENGLISH).isFile }
                ?: error("No src/main/res/values/strings.xml under ${root.absolutePath}")
        }

        /**
         * Values that are equal in both languages on purpose. Every entry names its reason; a
         * silent skip is exactly what P10 forbids. Test [everyExceptionInTheListStillNeedsIt]
         * drops an entry the moment the value becomes Russian, so the list cannot grow stale.
         */
        val EQUAL_BY_DESIGN: Map<String, String> = mapOf(
            // The application's own name: My News in every language.
            "app_name" to "the app is called My News in every language",
            // Service names shown on the login screen — the accounts are named after the service.
            "account_source_feedbin" to "service name: Feedbin",
            "account_source_freshrss" to "service name: FreshRSS",
            "account_source_miniflux" to "service name: Miniflux",
            // The domain of each service, printed under its name.
            "add_account_feedbin_subtitle" to "the feedbin.com domain under the service name",
            "add_account_freshrss_subtitle" to "the freshrss.org domain under the service name",
            "add_account_miniflux_subtitle" to "the miniflux.app domain under the service name",
            // Font family names come from the font itself, not from a translator.
            "font_option_atkinson_hyperlegible" to "font name: Atkinson Hyperlegible",
            "font_option_inter" to "font name: Inter",
            "font_option_jost" to "font name: Jost",
            "font_option_literata" to "font name: Literata",
            "font_option_poppins" to "font name: Poppins",
            "font_option_vollkorn" to "font name: Vollkorn",
            // A licence name is a proper noun.
            "settings_about_license_value" to "licence name: GNU GPL v3.0",
            // A display technology brand.
            "settings_section_e_ink" to "display technology brand: E Ink",
            // The breaking-news strip names its sources as the outlets spell them.
            "breaking_news_source_google_news" to "news service name: Google News",
            "breaking_news_source_bbc" to "news service name: BBC World",
            "breaking_news_source_al_jazeera" to "news service name: Al Jazeera",
            "breaking_news_source_npr" to "news service name: NPR World",
            "breaking_news_source_dw" to "news service name: DW World",
            // Formats with no words in them: only placeholders and a separator glyph.
            "archive_row_meta" to "a placeholder-joined separator format, no words in it",
            "article_list_journal_limit_one" to "a bare number placeholder, no words in it",
            "auth_fields_api_url_placeholder" to "an example URL, no words to translate",
        )
    }
}
