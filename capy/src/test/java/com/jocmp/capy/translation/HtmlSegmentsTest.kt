package com.jocmp.capy.translation

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class HtmlSegmentsTest {
    @Test
    fun segmentsCollectEveryBlock() {
        val segments = HtmlSegments.parse(
            html = "<p>One</p><h2>Two</h2><ul><li>Three</li><li>Four</li></ul>",
            title = "Title",
        )

        val values = segments.segments.associate { it.index to it.html }

        assertEquals(expected = "Title", actual = values[HtmlSegments.TITLE_INDEX])
        assertEquals(expected = "One", actual = values[0])
        assertEquals(expected = "Two", actual = values[1])
        assertEquals(expected = "Three", actual = values[2])
        assertEquals(expected = "Four", actual = values[3])
    }

    @Test
    fun nestedListsGiveOneSegmentPerItem() {
        val segments = HtmlSegments.parse(
            html = "<ul><li>Outer<ul><li>Inner</li></ul></li></ul>",
        )

        assertEquals(expected = listOf("Outer", "Inner"), actual = segments.segments.map { it.html })
    }

    @Test
    fun aSentenceCutByInlineTagsIsOneSegment() {
        val html = """<p>See <a href="https://example.com/a" class="link">this</a> page</p>"""

        val segments = HtmlSegments.parse(html = html)

        assertEquals(
            expected = listOf("""See <a href="https://example.com/a" class="link">this</a> page"""),
            actual = segments.segments.map { it.html },
        )
    }

    @Test
    fun mergeRestoresTheInlineMarkupWithTheSourceAttributes() {
        val html = """<p>See <a href="https://example.com/a" class="link">this</a> page</p>"""

        val segments = HtmlSegments.parse(html = html)

        val merged = segments.merge(
            mapOf(0 to """Посмотрите <a href="https://example.com/a">эту</a> страницу""")
        )

        assertEquals(
            expected = """<p>Посмотрите <a href="https://example.com/a" class="link">эту</a> страницу</p>""",
            actual = merged.html,
        )
    }

    @Test
    fun aBlockWithBoldWordsStaysOneSegmentAndKeepsItsBold() {
        val html = "<p>Hello <b>world</b> again</p>"

        val segments = HtmlSegments.parse(html = html)

        assertEquals(expected = listOf("Hello <b>world</b> again"), actual = segments.segments.map { it.html })

        val merged = segments.merge(mapOf(0 to "Привет <b>мир</b> снова"))

        assertEquals(expected = "<p>Привет <b>мир</b> снова</p>", actual = merged.html)
    }

    @Test
    fun aBlockWithTwoParagraphsIsTwoSegments() {
        val segments = HtmlSegments.parse(
            html = "<p>First sentence <em>of the</em> story.</p><p>Second sentence.</p>",
        )

        assertEquals(
            expected = listOf(
                "First sentence <em>of the</em> story.",
                "Second sentence.",
            ),
            actual = segments.segments.map { it.html },
        )
    }

    @Test
    fun imagesAndLineBreaksSplitTheBlockAndAreKept() {
        val html = "<div>Первый абзац<br>Второй абзац</div>"
        val segments = HtmlSegments.parse(html = html)

        assertEquals(
            expected = listOf("Первый абзац", "Второй абзац"),
            actual = segments.segments.map { it.html },
        )

        val merged = segments.merge(mapOf(0 to "First line", 1 to "Second line"))

        assertEquals(expected = "<div>First line<br>Second line</div>", actual = merged.html)
    }

    @Test
    fun preAndCodeAreSkipped() {
        val segments = HtmlSegments.parse(
            html = "<p>Text</p><pre>code here</pre><p><code>inline</code> tail</p>",
        )

        val values = segments.segments.map { it.html }

        assertEquals(expected = listOf("Text", "tail"), actual = values)
        assertFalse(values.any { it.contains("code here") })
        assertFalse(values.any { it.contains("inline") })
    }

    @Test
    fun scriptsAndStylesAreSkipped() {
        val segments = HtmlSegments.parse(
            html = "<style>.a{color:red}</style><script>var a = 1</script><p>Word</p>",
        )

        assertEquals(expected = listOf("Word"), actual = segments.segments.map { it.html })
    }

    @Test
    fun hiddenElementsAreSkipped() {
        val segments = HtmlSegments.parse(
            html = "<p>Shown</p><p hidden>Hidden</p><p style=\"display: none\">Also hidden</p>",
        )

        assertEquals(expected = listOf("Shown"), actual = segments.segments.map { it.html })
    }

    @Test
    fun emptyAndLetterlessBlocksAreSkipped() {
        val segments = HtmlSegments.parse(html = "<p> </p><p>123 — !</p><p>Word</p>")

        assertEquals(expected = listOf("Word"), actual = segments.segments.map { it.html })
    }

    @Test
    fun anIconLinkIsNoSegment() {
        val segments = HtmlSegments.parse(
            html = "<p><a href=\"https://example.com\"><img src=\"https://example.com/a.png\"></a>" +
                "→</p><p>Word</p>",
        )

        assertEquals(expected = listOf("Word"), actual = segments.segments.map { it.html })
    }

    @Test
    fun mergeKeepsUntranslatedBlocks() {
        val html = "<p>Hello <b>world</b></p><p>Second</p>"
        val segments = HtmlSegments.parse(html = html)

        val merged = segments.merge(mapOf(0 to "Привет <b>мир</b>"))

        assertEquals(
            expected = "<p>Привет <b>мир</b></p><p>Second</p>",
            actual = merged.html,
        )
    }

    @Test
    fun aPlainTextAnswerDropsTheMarkupOfTheBlockButKeepsItsWords() {
        val html = "<p>Hello <b>world</b></p><p>Second</p>"
        val segments = HtmlSegments.parse(html = html)

        val merged = segments.merge(mapOf(0 to "Привет, мир"))

        assertEquals(expected = "<p>Привет, мир</p><p>Second</p>", actual = merged.html)
    }

    @Test
    fun mergeUpdatesTitle() {
        val segments = HtmlSegments.parse(html = "<p>Text</p>", title = "Hello")

        val merged = segments.merge(mapOf(HtmlSegments.TITLE_INDEX to "Привет", 0 to "Текст"))

        assertEquals(expected = "Привет", actual = merged.title)
        assertEquals(expected = "<p>Текст</p>", actual = merged.html)
    }

    @Test
    fun mergeKeepsTheImagesOfTheArticle() {
        val html = """<div><p>Above</p><img src="https://example.com/a.png"><p>Below</p></div>"""

        val segments = HtmlSegments.parse(html = html)

        val merged = segments.merge(mapOf(0 to "Сверху", 1 to "Снизу"))

        assertTrue(merged.html.contains("""<img src="https://example.com/a.png">"""))
        assertTrue(merged.html.contains("Сверху"))
        assertTrue(merged.html.contains("Снизу"))
    }

    @Test
    fun blankAnswerKeepsTheOriginalWords() {
        val segments = HtmlSegments.parse(html = "<p>Hello <b>world</b></p>")

        val merged = segments.merge(mapOf(0 to "  "))

        assertEquals(expected = "<p>Hello <b>world</b></p>", actual = merged.html)
    }

    @Test
    fun anEmptyAnswerTakesTheBlockOutAndLeavesTheRest() {
        // 0.5.42: `""` is the model saying "this block is not part of the article" — the block goes,
        // its neighbours stay translated and in order, and the wrapper it filled goes with it.
        val segments = HtmlSegments.parse(
            html = "<p>Hello</p><div><p>Buy now</p></div><p>World</p>",
        )

        val merged = segments.merge(mapOf(0 to "Привет", 1 to "", 2 to "Мир"))

        assertFalse(merged.html.contains("Buy now"))
        assertFalse(merged.html.contains("<div>"), "an empty wrapper goes with the block")
        assertTrue(merged.html.contains("<p>Привет</p>"))
        assertTrue(merged.html.contains("<p>Мир</p>"))
    }

    @Test
    fun aDroppedBlockLeavesItsNeighboursApartWhenTheAnswerIsReadBack() {
        // 0.5.42: the translation chain lays the finished html out block by block again. Dropping a
        // block takes exactly one block out of that reading — never two neighbours glued into one —
        // and the hidden placeholder is what keeps them apart.
        val segments = HtmlSegments.parse(
            html = "<div>First part <p>Buy now</p>Second part</div>",
        )

        assertEquals(
            expected = listOf("First part", "Buy now", "Second part"),
            actual = segments.segments.map { it.html },
        )

        val merged = segments.merge(mapOf(0 to "Первая часть", 1 to "", 2 to "Вторая часть"))

        assertFalse(merged.html.contains("Buy now"))

        val reread = HtmlSegments.parse(html = merged.html)

        assertEquals(
            expected = listOf("Первая часть", "Вторая часть"),
            actual = reread.segments.map { it.html },
        )
    }

    @Test
    fun anEmptyAnswerNeverEmptiesTheTitle() {
        // 0.5.42: the headline is never a block to leave out, and merge keeps the source title.
        val segments = HtmlSegments.parse(html = "<p>Hello</p>", title = "Title")

        val merged = segments.merge(mapOf(HtmlSegments.TITLE_INDEX to ""))

        assertEquals(expected = "Title", actual = merged.title)
        assertTrue(merged.html.contains("<p>Hello</p>"))
    }

    @Test
    fun markupInAnAnswerIsReducedToItsWords() {
        val segments = HtmlSegments.parse(html = "<p>Hello</p>")

        val merged = segments.merge(mapOf(0 to "<b>Привет</b> <script>alert(1)</script>там"))

        assertEquals(expected = "<p>Привет там</p>", actual = merged.html)
    }

    @Test
    fun injectedTagFallsBackToPlainText() {
        val sanitized = HtmlSegments.sanitize(
            sourceHtml = "<b>Hi</b> there",
            translatedHtml = "<b>Привет</b> <script>alert(1)</script>там",
        )

        assertFalse(sanitized.contains("<script"))
        assertTrue(sanitized.isNotBlank())
    }

    @Test
    fun changedLinkTargetFallsBackToPlainText() {
        val sanitized = HtmlSegments.sanitize(
            sourceHtml = """<a href="https://example.com">link</a>""",
            translatedHtml = """<a href="https://evil.example">ссылка</a>""",
        )

        assertFalse(sanitized.contains("href"))
        assertEquals(expected = "ссылка", actual = sanitized)
    }

    @Test
    fun plainTextSummaryIsOneBodySegment() {
        val segments = HtmlSegments.parse(html = "Просто текст без разметки.", title = "")

        assertEquals(
            expected = listOf("Просто текст без разметки."),
            actual = segments.segments.map { it.html },
        )
    }

    @Test
    fun titleAndOneBodyBlockAreBothTranslated() {
        val segments = HtmlSegments.parse(html = "<p>Body</p>", title = "Title")

        assertEquals(
            expected = listOf(HtmlSegments.TITLE_INDEX, 0),
            actual = segments.segments.map { it.index },
        )

        val merged = segments.merge(
            mapOf(HtmlSegments.TITLE_INDEX to "Заголовок", 0 to "Тело")
        )

        assertEquals(expected = "Заголовок", actual = merged.title)
        assertEquals(expected = "<p>Тело</p>", actual = merged.html)
    }

    @Test
    fun aBodyInDivsIsTranslatedEvenWhenOneParagraphExists() {
        val segments = HtmlSegments.parse(
            html = "<div class=\"credits\"><p>Photo: AP</p></div>" +
                "<div class=\"story\">The first paragraph of the story runs on.<br>" +
                "The second paragraph of the story runs on as well.</div>",
            title = "Title",
        )

        val values = segments.segments.associate { it.index to it.html }

        assertEquals(expected = 4, actual = segments.segments.size)
        assertEquals(expected = "Title", actual = values[HtmlSegments.TITLE_INDEX])
        assertEquals(expected = "Photo: AP", actual = values[0])
        assertEquals(expected = "The first paragraph of the story runs on.", actual = values[1])
        assertEquals(expected = "The second paragraph of the story runs on as well.", actual = values[2])

        val merged = segments.merge(
            mapOf(
                0 to "Фото: AP",
                1 to "Первый абзац истории.",
                2 to "Второй абзац истории.",
            )
        )

        assertTrue(merged.html.contains("Первый абзац истории."))
        assertTrue(merged.html.contains("Второй абзац истории."))
        assertTrue(merged.html.contains("Фото: AP"))
        assertFalse(merged.html.contains("The first paragraph"))
    }

    @Test
    fun aLetterlessBodyGetsNoSegmentOfItsOwn() {
        val segments = HtmlSegments.parse(html = "<div><img src=\"https://example.com/a.png\"></div>")

        assertTrue(segments.segments.isEmpty())
    }

    @Test
    fun anEmptyBlockIsNotLostAndNotTranslated() {
        val html = "<p>Hello</p><p></p><p>   </p><p>World</p>"

        val segments = HtmlSegments.parse(html = html)

        assertEquals(expected = listOf("Hello", "World"), actual = segments.segments.map { it.html })

        val merged = segments.merge(mapOf(0 to "Привет", 1 to "Мир"))

        assertEquals(
            expected = "<p>Привет</p><p></p><p>   </p><p>Мир</p>",
            actual = merged.html,
        )
    }

    @Test
    fun nestedBlocksAreNotLostWhenTheContainerIsTranslated() {
        val html = "<div class=\"wrap\"><p>One</p><section><p>Two</p></section></div>"

        val segments = HtmlSegments.parse(html = html)

        assertEquals(expected = listOf("One", "Two"), actual = segments.segments.map { it.html })

        val merged = segments.merge(mapOf(0 to "Один", 1 to "Два"))

        assertEquals(
            expected = "<div class=\"wrap\"><p>Один</p><section><p>Два</p></section></div>",
            actual = merged.html,
        )
    }

    @Test
    fun theInlineTextBetweenBlocksIsASegmentOfItsOwn() {
        val html = "<div>Intro<p>Para</p> tail</div>"

        val segments = HtmlSegments.parse(html = html)

        assertEquals(expected = listOf("Intro", "Para", "tail"), actual = segments.segments.map { it.html })

        val merged = segments.merge(mapOf(0 to "Вступление", 1 to "Абзац", 2 to "хвост"))

        assertEquals(
            expected = "<div>Вступление<p>Абзац</p> хвост</div>",
            actual = merged.html,
        )
    }

    @Test
    fun aTableRowIsTranslatedCellByCell() {
        val html = "<table><tr><td>One</td><td><b>Two</b></td></tr></table>"

        val segments = HtmlSegments.parse(html = html)

        assertEquals(expected = listOf("One", "<b>Two</b>"), actual = segments.segments.map { it.html })
    }

    @Test
    fun blockTextStripsTheInlineMarkup() {
        assertEquals(
            expected = "See this page",
            actual = HtmlSegments.blockText("""See <a href="https://example.com">this</a> page"""),
        )
    }

    @Test
    fun fragmentHashNormalizesMarkup() {
        assertEquals(
            expected = fragmentHash("<p>Hello</p>"),
            actual = fragmentHash("<p>Hello</p> "),
        )

        assertNotEquals(fragmentHash("<p>Hello</p>"), fragmentHash("<p>Bye</p>"))
    }
}
