package com.jocmp.capy.articles

/**
 * File name for a saved article: the title in lower case with the characters common file systems
 * refuse replaced by `-`. Unicode letters are kept on purpose — a Cyrillic title stays readable
 * (`кровля-тест-2026`), a transliteration would not be. An empty result falls back to the article
 * id so two untitled articles never share a name.
 */
object ArticleSlug {
    private val FORBIDDEN = Regex("[/\\\\:*?\"<>|#^\\[\\]()%]")
    private val CONTROL = Regex("[\\p{Cntrl}]")
    private val WHITESPACE = Regex("[\\s\\u00A0]+")
    private val DASHES = Regex("-{2,}")
    private const val MAX_LENGTH = 80

    fun slugify(title: String, fallbackID: String): String {
        val slug = title
            .lowercase()
            .replace(CONTROL, "-")
            .replace(FORBIDDEN, "-")
            .replace(WHITESPACE, "-")
            .replace(DASHES, "-")
            .trim('-', '.', ' ')
            .take(MAX_LENGTH)
            .trim('-', '.', ' ')

        return slug.ifBlank { "article-${fallbackID.take(8)}" }
    }

    /** `slug.md`, the name the exporter writes. */
    fun fileName(title: String, fallbackID: String): String = "${slugify(title, fallbackID)}.md"
}
