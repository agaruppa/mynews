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

    // --- 0.5.59: the "Google preferred source" badge -------------------------------

    /** The badge exactly as 9to5Mac draws it (see the saved badge-sample.html). */
    private val GOOGLE_BADGE = """
        <div class="google-preferred-source-badge">
            <a target="_blank" rel="nofollow" href="https://google.com/preferences/source?q=https://9to5mac.com" aria-label="Add 9to5Mac as a preferred source on Google">
                <img decoding="async" class="google-preferred-source-badge-dark" src="https://9to5mac.com/wp-content/themes/ninetofive/dist/images/google-preferred-source-badge-dark.png" alt="Add 9to5Mac as a preferred source on Google" />
                <img decoding="async" class="google-preferred-source-badge-light" src="https://9to5mac.com/wp-content/themes/ninetofive/dist/images/google-preferred-source-badge-light.png" alt="Add 9to5Mac as a preferred source on Google" />
            </a>
        </div>
    """.trimIndent()

    @Test
    fun `the google preferred source badge goes and the article stays`() {
        val html = """
            <div class="article-body">
                <p>Proton Translate and Apple Translate take different roads to the same place.</p>
                <p>Both keep the text on the phone, but only one of them is open about it.</p>
                $GOOGLE_BADGE
                <p>That is the whole of the difference, and it matters.</p>
            </div>
        """.trimIndent()

        val result = html.stripAds()

        assertFalse(result.contains("preferred source"), "the badge caption is gone")
        assertFalse(result.contains("google-preferred-source"), "the badge markup is gone")
        assertFalse(result.contains("preferences/source"), "the badge link is gone")
        assertFalse(result.contains("google-preferred-source-badge-dark.png"), "the dark plate is gone")
        assertFalse(result.contains("google-preferred-source-badge-light.png"), "the light plate is gone")
        assertTrue(result.contains("Proton Translate and Apple Translate"), "the lead paragraph stays")
        assertTrue(result.contains("only one of them is open about it"), "the second paragraph stays")
        assertTrue(result.contains("That is the whole of the difference"), "the closing paragraph stays")
        assertEquals(3, paragraphCount(result), "the article keeps its three paragraphs")
    }

    @Test
    fun `a badge block without a link goes too`() {
        val html = """
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <div class="google-preferred-source-badge">Add 9to5Mac as a preferred source on Google</div>
            <div class="google-preferred-source-badge"><img src="https://example.com/badge.png" alt="Add 9to5Mac as a preferred source on Google"></div>
            <p>Третий абзац статьи.</p>
        """.trimIndent()

        val result = html.stripAds()

        assertFalse(result.contains("preferred source"), "the words of the badge are gone")
        assertFalse(result.contains("google-preferred-source"), "the containers are gone")
        assertTrue(result.contains("Первый абзац статьи."))
        assertTrue(result.contains("Третий абзац статьи."))
        assertEquals(3, paragraphCount(result))
    }

    @Test
    fun `a link to google preferences source goes whichever way the page writes it`() {
        val hrefs = listOf(
            "https://google.com/preferences/source?q=https://9to5mac.com",
            "https://www.google.com/preferences/source?q=example.com",
            "//google.com/preferences/source?q=example.com",
            "google.com/preferences/source?q=example.com",
            "http://google.com/preferences/source",
        )

        for (href in hrefs) {
            val html = """
                <p>Первый абзац статьи.</p>
                <p>Второй абзац статьи.</p>
                <p><a href="$href">Add as a preferred source on Google</a></p>
                <p>Третий абзац статьи.</p>
            """.trimIndent()

            val result = html.stripAds()

            assertFalse(result.contains("preferred source on Google"), "removed: $href")
            assertFalse(result.contains("preferences/source"), "removed: $href")
            assertTrue(result.contains("Первый абзац статьи."), "kept the text: $href")
        }
    }

    @Test
    fun `an ordinary badge is not a google preferred source badge`() {
        val html = """
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <div class="badge"><p>Новинка недели</p></div>
            <div class="some-badge"><p>Метка редакции</p></div>
            <img class="badge" src="https://example.com/badge.png" alt="badge" width="120" height="40">
            <p>Третий абзац статьи.</p>
        """.trimIndent()

        val result = html.stripAds()

        assertTrue(result.contains("class=\"badge\""), "a plain badge stays")
        assertTrue(result.contains("class=\"some-badge\""), "some-badge stays")
        assertTrue(result.contains("Новинка недели"), "its text stays")
        assertTrue(result.contains("Метка редакции"), "its text stays")
        assertTrue(result.contains("badge.png"), "a picture with the badge class stays")
    }

    @Test
    fun `an ordinary link to google is not touched`() {
        val html = """
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p><a href="https://www.google.com/search?q=proton+translate">Поиск в Google</a></p>
            <p><a href="https://google.com/">Google</a></p>
            <p><a href="https://google.com/preferences/ads">Настройки рекламы</a></p>
            <p><a href="https://blog.google/products/">Блог Google</a></p>
            <p>Третий абзац статьи.</p>
        """.trimIndent()

        val result = html.stripAds()

        assertTrue(result.contains("google.com/search?q=proton+translate"), "a search link stays")
        assertTrue(result.contains("href=\"https://google.com/\""), "the home page link stays")
        assertTrue(result.contains("google.com/preferences/ads"), "the ads preferences link stays")
        assertTrue(result.contains("blog.google/products/"), "a blog link stays")
        assertTrue(result.contains("Поиск в Google"), "the link text stays")
    }

    @Test
    fun `the badge clean-up is idempotent`() {
        val html = """
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            $GOOGLE_BADGE
            <p>Третий абзац статьи.</p>
        """.trimIndent()

        val once = html.stripAds()
        val twice = once.stripAds()

        assertFalse(once.contains("preferred source"))
        assertEquals(once, twice, "a second pass changes nothing")
    }

    @Test
    fun `the badge goes with the master switch on and stays with it off`() {
        val html = """
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            $GOOGLE_BADGE
            <p>Третий абзац статьи.</p>
        """.trimIndent()

        assertFalse(html.stripAds(CleanupOptions.DEFAULT).contains("preferred source"))

        val untouched = html.stripAds(CleanupOptions.OFF)

        assertTrue(untouched.contains("preferred source"), "with the switch off the badge stays")
        assertEquals(html, untouched, "with the switch off the body is as it came")
    }

    private fun normalized(html: String): String {
        val document = Jsoup.parseBodyFragment(html)

        document.outputSettings().prettyPrint(false)

        return document.body().html()
    }

    private fun paragraphCount(html: String): Int = Jsoup.parseBodyFragment(html).body().select("p").size
}
