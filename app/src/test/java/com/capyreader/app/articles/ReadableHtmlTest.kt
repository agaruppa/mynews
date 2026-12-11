package com.capyreader.app.articles

import com.jocmp.capy.articles.readableHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P8b: the readable look of the article body, markup half.
 *
 * The test drives the production function [readableHtml] — the one the reader calls before the
 * body is linearized — and reads the paragraphs back out of its answer. Fixtures are the shapes
 * real feeds send: line breaks instead of paragraphs, bare `div`s, a paragraph torn in two, empty
 * and repeated blocks, and the blocks that must not move.
 */
class ReadableHtmlTest {
    @Test
    fun lineBreaksBecomeParagraphs() {
        val html = "<p>Первый абзац.<br>Второй абзац.</p>"

        assertEquals(
            listOf("Первый абзац.", "Второй абзац."),
            paragraphs(html.readableHtml()),
        )
    }

    @Test
    fun blocksWithoutParagraphTagsBecomeParagraphs() {
        val html = "<div>Первый абзац.</div><div>Второй абзац.</div>"

        assertEquals(
            listOf("Первый абзац.", "Второй абзац."),
            paragraphs(html.readableHtml()),
        )
    }

    @Test
    fun textInADivIsSplitByLineBreaks() {
        val html = "<div>Первый абзац.<br>Второй абзац.</div>"

        assertEquals(
            listOf("Первый абзац.", "Второй абзац."),
            paragraphs(html.readableHtml()),
        )
    }

    @Test
    fun aParagraphTornInTwoIsGluedBackWhenThePieceStartsLowercase() {
        val html = "<div>Он открыл дверь и<br>вошёл в комнату.</div>"

        assertEquals(
            listOf("Он открыл дверь и вошёл в комнату."),
            paragraphs(html.readableHtml()),
        )
    }

    @Test
    fun aParagraphWithoutItsFinalStopIsGluedBack() {
        val html = "<p>Он открыл дверь и</p><p>Вошёл в комнату.</p>"

        assertEquals(
            listOf("Он открыл дверь и Вошёл в комнату."),
            paragraphs(html.readableHtml()),
        )
    }

    @Test
    fun emptyAndRepeatedParagraphsAreDropped() {
        val html = """
            <div>
              <p></p>
              <p>Один и тот же абзац.</p>
              <p>Один и тот же абзац.</p>
              <p>   </p>
              <p>Другой абзац.</p>
            </div>
        """.trimIndent()

        assertEquals(
            listOf("Один и тот же абзац.", "Другой абзац."),
            paragraphs(html.readableHtml()),
        )
    }

    @Test
    fun spacesDashesAndQuotesAreNormalized() {
        val html = "<p>Старый\u00A0дом \u2014 и \u201Cновый\u201D дом.</p>"

        assertEquals(
            listOf("Старый дом — и «новый» дом."),
            paragraphs(html.readableHtml()),
        )
    }

    @Test
    fun headingsListsQuotesTablesAndPicturesStayWhereTheyAre() {
        val html = """
            <div>
              <h2>Заголовок</h2>
              <div>Первый абзац.<br>Второй абзац.</div>
              <ul><li>Пункт списка</li></ul>
              <blockquote>Цитата</blockquote>
              <table><tr><td>Ячейка</td></tr></table>
              <img src="https://example.com/photo.jpg">
            </div>
        """.trimIndent()

        val result = html.readableHtml()

        assertEquals(
            listOf("Первый абзац.", "Второй абзац."),
            paragraphs(result),
        )

        val order = listOf(
            "<h2>",
            "Первый абзац.",
            "<ul>",
            "<blockquote>",
            "<table>",
            "<img",
        ).map { tag ->
            assertTrue("$tag is missing from $result", result.contains(tag))
            result.indexOf(tag)
        }

        assertEquals(order.sorted(), order)
    }
}

/** The text of every `<p>` of the answer, in order. */
private fun paragraphs(html: String): List<String> {
    return Regex("<p>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
        .findAll(html)
        .map { match -> match.groupValues[1].replace(Regex("<[^>]+>"), "").trim() }
        .filter { it.isNotEmpty() }
        .toList()
}
