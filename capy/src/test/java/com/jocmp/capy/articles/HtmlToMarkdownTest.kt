package com.jocmp.capy.articles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HtmlToMarkdownTest {
    private val baseUrl = "https://example.com/posts/roof"

    @Test
    fun emptyHtmlGivesAnEmptyString() {
        assertEquals("", HtmlToMarkdown.convert(""))
        assertEquals("", HtmlToMarkdown.convert("   "))
    }

    @Test
    fun headingsKeepTheirLevel() {
        val html = "<h1>One</h1><h2>Two</h2><h3>Three</h3><h6>Six</h6>"

        assertEquals(
            "# One\n\n## Two\n\n### Three\n\n###### Six",
            HtmlToMarkdown.convert(html),
        )
    }

    @Test
    fun paragraphsAreSeparatedByABlankLine() {
        val html = "<p>First paragraph.</p><p>Second one.</p>"

        assertEquals("First paragraph.\n\nSecond one.", HtmlToMarkdown.convert(html))
    }

    @Test
    fun unorderedAndOrderedLists() {
        val html = "<ul><li>One</li><li>Two</li></ul><ol><li>First</li><li>Second</li></ol>"

        assertEquals(
            "- One\n- Two\n\n1. First\n2. Second",
            HtmlToMarkdown.convert(html),
        )
    }

    @Test
    fun nestedListsAreIndented() {
        val html = "<ul><li>Parent<ul><li>Child</li></ul></li></ul>"

        assertEquals("- Parent\n  - Child", HtmlToMarkdown.convert(html))
    }

    @Test
    fun linksKeepTheirTarget() {
        val html = """<p><a href="/about">About us</a> and <a href="https://other.test/x">other</a></p>"""

        assertEquals(
            "[About us](https://example.com/about) and [other](https://other.test/x)",
            HtmlToMarkdown.convert(html, baseUrl),
        )
    }

    @Test
    fun relativeImagesBecomeAbsoluteUrls() {
        val html = """<p><img src="/img/roof.jpg" alt="Roof"></p>"""

        assertEquals(
            "![Roof](https://example.com/img/roof.jpg)",
            HtmlToMarkdown.convert(html, baseUrl),
        )
    }

    @Test
    fun absoluteImagesAreLeftAlone() {
        val html = """<img src="https://cdn.test/a.png" alt="">"""

        assertEquals("![](https://cdn.test/a.png)", HtmlToMarkdown.convert(html, baseUrl))
    }

    @Test
    fun imagesWithoutABaseAreKeptOnlyWhenAbsolute() {
        val html = """<p><img src="/img/roof.jpg" alt="Roof"> <img src="https://cdn.test/a.png" alt="A"></p>"""

        assertEquals("![A](https://cdn.test/a.png)", HtmlToMarkdown.convert(html))
    }

    @Test
    fun blockquotesArePrefixed() {
        val html = "<blockquote><p>Quoted line</p></blockquote>"

        assertEquals("> Quoted line", HtmlToMarkdown.convert(html))
    }

    @Test
    fun preCodeKeepsFencesAndLanguage() {
        val html = """<pre><code class="language-kotlin">val x = 1</code></pre>"""

        assertEquals("```kotlin\nval x = 1\n```", HtmlToMarkdown.convert(html))
    }

    @Test
    fun inlineFormatting() {
        val html = "<p>Some <strong>bold</strong>, <em>italic</em> and <code>code</code>.</p>"

        assertEquals(
            "Some **bold**, _italic_ and `code`.",
            HtmlToMarkdown.convert(html),
        )
    }

    @Test
    fun tablesBecomeGfm() {
        val html = """
            <table>
              <tr><th>Name</th><th>Value</th></tr>
              <tr><td>TPO</td><td>1.5</td></tr>
            </table>
        """.trimIndent()

        assertEquals(
            "| Name | Value |\n| --- | --- |\n| TPO | 1.5 |",
            HtmlToMarkdown.convert(html),
        )
    }

    @Test
    fun scriptsAndStylesAreDropped() {
        val html = "<script>alert('x')</script><style>p{color:red}</style><p>Kept</p>"

        val markdown = HtmlToMarkdown.convert(html)

        assertEquals("Kept", markdown)
        assertFalse(markdown.contains("alert"))
        assertFalse(markdown.contains("color"))
    }

    @Test
    fun unknownTagsFallBackToTheirText() {
        val html = "<section><custom-tag>Plain text</custom-tag></section>"

        assertEquals("Plain text", HtmlToMarkdown.convert(html))
    }

    @Test
    fun horizontalRuleAndLineBreaks() {
        assertTrue(HtmlToMarkdown.convert("<p>a</p><hr><p>b</p>").contains("---"))
        assertTrue(HtmlToMarkdown.convert("<p>a<br>b</p>").contains("a\nb"))
    }

    @Test
    fun blankLinesNeverTriple() {
        val html = "<div><p>One</p></div><div><p>Two</p></div>"

        assertFalse(HtmlToMarkdown.convert(html).contains("\n\n\n"))
    }

    @Test
    fun figureWithCaptionKeepsBoth() {
        val html = """<figure><img src="/a.png" alt="A"><figcaption>The caption</figcaption></figure>"""

        val markdown = HtmlToMarkdown.convert(html, baseUrl)

        assertTrue(markdown.contains("![A](https://example.com/a.png)"), markdown)
        assertTrue(markdown.contains("The caption"), markdown)
    }
}
