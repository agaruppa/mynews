package com.jocmp.capy.articles

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArticleSlugTest {
    @Test
    fun forbiddenCharactersBecomeDashes() {
        assertEquals(
            "a-b-c-d-e-f-g-h-i-j-k-l-m-n-o-p",
            ArticleSlug.slugify("""a/b\c:d*e?f"g<h>i|j#k^l[m]n(o)p%""", "id"),
        )
    }

    @Test
    fun cyrillicIsKept() {
        assertEquals("кровля-тест-2026", ArticleSlug.slugify("Кровля тест 2026", "id"))
    }

    @Test
    fun longTitlesAreCutToEightyCharacters() {
        val slug = ArticleSlug.slugify("word ".repeat(40), "id")

        assertTrue(slug.length <= 80, "slug is ${slug.length} characters")
        assertTrue(slug.startsWith("word-word"))
    }

    @Test
    fun anEmptyTitleFallsBackToTheArticleID() {
        assertEquals("article-12345678", ArticleSlug.slugify("   ", "12345678-90ab-cdef"))
    }

    @Test
    fun theFileIsNamedWithTheMarkdownExtension() {
        assertEquals("roof-2026.md", ArticleSlug.fileName("Roof 2026", "id"))
    }
}

class MarkdownDocumentTest {
    private val published = ZonedDateTime.of(2026, 11, 20, 9, 30, 0, 0, ZoneId.of("America/Toronto"))

    private fun document(
        title: String = "Roof test 2026",
        labels: List<String> = listOf("roof", "tpo"),
        body: String = "# Heading\n\nBody text.",
    ) = MarkdownDocument(
        title = title,
        url = "https://example.com/roof",
        author = "John Writer",
        publishedAt = published,
        feedTitle = "Roofing Weekly",
        labels = labels,
        savedAt = published,
        lang = "ru",
        body = body,
    )

    @Test
    fun theHeaderHasTheEightKeysInOrder() {
        val lines = document().render().lines()
        val keys = lines.drop(1).takeWhile { it != "---" }.map { it.substringBefore(":") }

        assertEquals(
            listOf("title", "url", "author", "published", "feed", "labels", "saved", "lang"),
            keys,
        )
        assertEquals("---", lines.first())
    }

    @Test
    fun theBodyFollowsTheHeader() {
        val rendered = document().render()

        assertTrue(rendered.endsWith("# Heading\n\nBody text.\n"))
        assertTrue(rendered.contains("---\n\n# Heading"))
    }

    @Test
    fun quotesColonsAndNewLinesDoNotBreakTheYaml() {
        val rendered = document(title = "He said \"hi\": a \\ b\nnext line").render()

        assertTrue(rendered.contains("""title: "He said \"hi\": a \\ b next line""""))
        assertTrue(rendered.lines().count { it == "---" } == 2)
    }

    @Test
    fun theDateIsIso8601WithAnOffset() {
        val rendered = document().render()

        assertTrue(
            rendered.contains("published: \"2026-11-20T09:30:00-05:00\""),
            rendered.lines().first { it.startsWith("published") },
        )
    }

    @Test
    fun emptyLabelsAreAnEmptyInlineList() {
        val rendered = document(labels = emptyList()).render()

        assertTrue(rendered.contains("labels: []"))
    }

    @Test
    fun labelsAreAnInlineList() {
        val rendered = document(labels = listOf("roof", "tpo")).render()

        assertTrue(rendered.contains("""labels: ["roof", "tpo"]"""))
    }

    @Test
    fun missingValuesBecomeEmptyStrings() {
        val rendered = MarkdownDocument(
            title = "T",
            url = null,
            author = null,
            publishedAt = null,
            feedTitle = null,
            body = "",
        ).render()

        assertTrue(rendered.contains("url: \"\""))
        assertTrue(rendered.contains("published: \"\""))
        assertTrue(rendered.endsWith("---\n"))
    }
}
