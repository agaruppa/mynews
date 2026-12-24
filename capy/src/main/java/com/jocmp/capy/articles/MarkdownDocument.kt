package com.jocmp.capy.articles

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * One article as a Markdown file: a YAML front matter block for Obsidian's properties plus the
 * converted body. The keys merge the two lists the owner asked for (TZ and the brief):
 * `feed` is the source, `labels` are the tags.
 *
 * Every value is quoted, so a colon, a `#` or a quote in a title cannot break the front matter;
 * `\` and `"` are escaped and line breaks collapse to a space. `labels` is an inline list.
 */
data class MarkdownDocument(
    val title: String,
    val url: String?,
    val author: String?,
    val publishedAt: ZonedDateTime?,
    val feedTitle: String?,
    val labels: List<String> = emptyList(),
    val savedAt: ZonedDateTime? = null,
    val lang: String? = null,
    val body: String,
) {
    fun render(): String {
        val header = listOf(
            "title" to title,
            "url" to url.orEmpty(),
            "author" to author.orEmpty(),
            "published" to publishedAt?.format(ISO),
            "feed" to feedTitle.orEmpty(),
            "labels" to labels,
            "saved" to savedAt?.format(ISO),
            "lang" to lang,
        ).joinToString("\n") { (key, value) ->
            when (value) {
                is List<*> -> "$key: ${renderList(value.filterNotNull().map { it.toString() })}"
                null -> "$key: \"\""
                else -> "$key: ${quote(value.toString())}"
            }
        }

        val trimmedBody = body.trim()

        return if (trimmedBody.isEmpty()) {
            "---\n$header\n---\n"
        } else {
            "---\n$header\n---\n\n$trimmedBody\n"
        }
    }

    private fun renderList(values: List<String>): String =
        if (values.isEmpty()) "[]" else values.joinToString(", ", "[", "]") { quote(it) }

    private fun quote(value: String): String {
        val cleaned = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace(Regex("[\\r\\n]+"), " ")

        return "\"$cleaned\""
    }

    private companion object {
        val ISO: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME
    }
}
