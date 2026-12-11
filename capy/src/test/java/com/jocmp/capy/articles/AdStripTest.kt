package com.jocmp.capy.articles

import com.jocmp.capy.articles.AdStrip.stripAds
import org.jsoup.Jsoup
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdStripTest {
    @Test
    fun `an erid banner inside a paragraph goes and the neighbours stay`() {
        val html = """
            <p>Первый абзац статьи.</p>
            <p><a href="https://example.com/click?erid=4CQwVszH9pUkFtvXhcn">Купить сейчас</a></p>
            <p>Третий абзац статьи.</p>
        """.trimIndent()

        val result = html.stripAds()

        assertFalse(result.contains("erid="), "the tracked link is gone")
        assertFalse(result.contains("Купить сейчас"), "the banner text is gone")
        assertTrue(result.contains("Первый абзац статьи."), "the paragraph above is untouched")
        assertTrue(result.contains("Третий абзац статьи."), "the paragraph below is untouched")
        assertEquals(2, paragraphCount(result))
    }

    @Test
    fun `a container named has-ads that holds the article survives with all its paragraphs`() {
        val paragraphs = (1..5).joinToString("") {
            "<p>Абзац номер $it, довольно длинный, чтобы статья осталась статьёй.</p>"
        }
        val html = "<div class=\"article has-ads\">$paragraphs</div>"

        val result = html.stripAds()

        assertEquals(5, paragraphCount(result))
        assertTrue(result.contains("class=\"article has-ads\""), "the container keeps its attributes")
        assertTrue(result.contains("Абзац номер 3"), "the words are all there")
    }

    @Test
    fun `a promo container with one line goes`() {
        val html = "<div class=\"promo\">Скидка 50% на всё</div>"

        val result = html.stripAds()

        assertFalse(result.contains("Скидка"), "the promo is gone")
        assertFalse(result.contains("promo"), "and its container with it")
    }

    @Test
    fun `header, thread and download are not touched`() {
        val html = """
            <header><p>Имя сайта</p></header>
            <div class="thread"><p>Текст обсуждения</p></div>
            <div class="download"><a href="https://example.com/file.zip">Скачать</a></div>
        """.trimIndent()

        val result = html.stripAds()

        assertEquals(normalized(html), result, "an article without advertising comes back as it was")
    }

    @Test
    fun `a tracking pixel goes only when both of its sizes are tiny`() {
        val kept = listOf(
            "<img src=\"https://example.com/no-size.png\">",
            "<img src=\"https://example.com/one-size.png\" width=\"1\">",
            "<img src=\"https://example.com/zero-width.png\" width=\"0\">",
            "<img src=\"https://example.com/photo.png\" width=\"600\" height=\"400\">",
            "<img src=\"https://example.com/styled-photo.png\" style=\"width:640px;height:480px\">",
        )
        val removed = listOf(
            "<img src=\"https://example.com/pixel-1.png\" width=\"1\" height=\"1\">",
            "<img src=\"https://example.com/pixel-2.png\" width=\"2\" height=\"2\">",
            "<img src=\"https://example.com/pixel-style.png\" style=\"width:1px;height:1px\">",
        )

        for (image in kept) {
            assertTrue(image.stripAds().contains("src="), "kept: $image")
        }

        for (image in removed) {
            assertFalse(image.stripAds().contains("src="), "removed: $image")
        }
    }

    @Test
    fun `class and id are matched on token boundaries, whatever the case`() {
        val advertising = listOf(
            "<div class=\"Promo\">Распродажа</div>",
            "<div id=\"AdBanner\"><span>Распродажа</span></div>",
            "<div class=\"adBanner\">Распродажа</div>",
            "<div class=\"SPONSOR\">Распродажа</div>",
            "<div class=\"has-ads\">Распродажа</div>",
        )

        for (html in advertising) {
            assertFalse(html.stripAds().contains("Распродажа"), "removed: $html")
        }

        val ordinary = listOf(
            "add", "addButton", "header", "thread", "shadow", "loading",
            "adaptive", "download", "downloadButton", "read", "readingList", "badge",
        )

        for (token in ordinary) {
            val html = "<div class=\"$token\">Обычный блок $token</div>"

            assertTrue(html.stripAds().contains("Обычный блок $token"), "kept: class=\"$token\"")
        }
    }

    @Test
    fun `ad network links and frames go`() {
        val html = """
            <p>Читайте <a href="https://an.yandex.ru/count/abc" rel="nofollow">здесь</a>.</p>
            <p>И <a href="https://example.com/page" rel="sponsored">тут</a>.</p>
            <iframe src="https://ads.adfox.ru/123456"></iframe>
            <ins class="adsbygoogle"></ins>
            <div id="div-gpt-ad-12345"></div>
            <div data-ad-slot="98765"></div>
        """.trimIndent()

        val result = html.stripAds()

        assertFalse(result.contains("an.yandex.ru"))
        assertFalse(result.contains("adfox"))
        assertFalse(result.contains("adsbygoogle"))
        assertFalse(result.contains("div-gpt-ad"))
        assertFalse(result.contains("data-ad-slot"))
        assertFalse(result.contains("rel=\"sponsored\""))
        assertTrue(result.contains("Читайте"), "the sentence around the link stays")
    }

    @Test
    fun `an empty table cell and a rule survive the clean-up`() {
        val html = """
            <table>
             <tbody>
              <tr>
               <td></td>
               <td>Ячейка</td>
              </tr>
             </tbody>
            </table>
            <hr>
            <div class="promo">Рекламный блок</div>
            <p>Текст статьи.</p>
        """.trimIndent()

        val result = html.stripAds()

        assertFalse(result.contains("Рекламный блок"))
        assertTrue(result.contains("<td></td>"), "the empty cell is still a cell")
        assertTrue(result.contains("<hr>"), "the rule is still there")
        assertTrue(result.contains("Текст статьи."))
    }

    @Test
    fun `a second pass changes nothing`() {
        val html = """
            <p>Первый абзац.</p>
            <div class="promo">Реклама</div>
            <p><a href="https://example.com/?erid=abc">Купить</a></p>
            <img src="https://example.com/pixel.png" width="1" height="1">
            <p>Последний абзац.</p>
        """.trimIndent()

        val once = html.stripAds()
        val twice = once.stripAds()

        assertEquals(once, twice)
    }

    @Test
    fun `html without advertising comes back as it was`() {
        val html = """
            <p>Первый абзац статьи.</p>
            <p>Второй абзац со <a href="https://example.com/page">ссылкой</a>.</p>
            <figure><img src="https://example.com/photo.jpg" width="800" height="600"></figure>
            <blockquote>Цитата.</blockquote>
        """.trimIndent()

        assertEquals(normalized(html), html.stripAds())
    }

    @Test
    fun `an empty or tagless string comes back untouched`() {
        assertEquals("", "".stripAds())
        assertEquals("   ", "   ".stripAds())
        assertEquals("просто текст без разметки", "просто текст без разметки".stripAds())
    }

    /**
     * The cost of the pass on a body of the size a long article has: parse, strip, serialize.
     * Measured on the machine that runs the build, best of three after a warm-up run; the reading
     * is printed so the report can quote it.
     */
    @Test
    fun `a three hundred kilobyte body is stripped within the budget`() {
        val body = StringBuilder()
        var index = 0

        while (body.length < 300 * 1024) {
            index++
            body.append(
                "<p>Абзац $index: несколько слов текста, <a href=\"https://example.com/p/$index\">ссылка</a> " +
                    "и ещё одно предложение, чтобы строка была длинной.</p>"
            )

            if (index % 25 == 0) body.append("<div class=\"promo\">Рекламный блок $index</div>")
            if (index % 40 == 0) {
                body.append("<img src=\"https://example.com/pixel.png\" width=\"1\" height=\"1\">")
            }
        }

        val html = body.toString()

        html.stripAds()

        var best = Long.MAX_VALUE

        repeat(3) {
            val started = System.nanoTime()
            html.stripAds()
            best = minOf(best, System.nanoTime() - started)
        }

        val milliseconds = best / 1_000_000.0

        println("AdStrip: ${html.length} chars stripped in $milliseconds ms (best of three)")

        assertTrue(
            milliseconds < 5_000,
            "stripping ${html.length} chars took $milliseconds ms",
        )
    }

    private fun normalized(html: String): String {
        val document = Jsoup.parseBodyFragment(html)

        document.outputSettings().prettyPrint(false)

        return document.body().html()
    }

    private fun paragraphCount(html: String): Int = Jsoup.parseBodyFragment(html).body().select("p").size
}
