package com.jocmp.capy.articles

import com.jocmp.capy.articles.AdStrip.stripAds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 0.5.58: Settings → «Очистка статей». The owner asked for the article he opened to come out clean,
 * so the rules around the article — share buttons, subscribe and promo boxes, "read also" teasers,
 * menus, cookie bars, bare stubs of blocks — are taken out in the same pass as the adverts, and
 * the guards keep the article itself safe.
 *
 * The markup below is the shape the pages actually ship (Lenta, RIA, Habr, a WordPress blog), not
 * a minimal reproduction: that is where the rules have to hold.
 */
class AdStripCleanupTest {
    private val article = """
        <div class="article-body">
        <h1>Заголовок статьи</h1>
        <p>Первый абзац статьи, ради которого всё и открывалось.</p>
        <p>Второй абзац статьи: он тоже неприкосновенен.</p>
        <p>Третий абзац, обычный текст статьи.</p>
        <p>Четвёртый абзац, и на нём текст заканчивается.</p>
        </div>
    """.trimIndent()

    // --- share --------------------------------------------------------------------------------

    @Test
    fun `the share row under the article goes`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="share-buttons">
              <a href="https://vk.com/share.php?url=x">ВКонтакте</a>
              <a href="https://t.me/share/url?url=x">Telegram</a>
              <a href="https://ok.ru/share">Одноклассники</a>
            </div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertFalse(stripped.contains("ВКонтакте"), stripped)
        assertFalse(stripped.contains("share-buttons"), stripped)
        assertTrue(stripped.contains("Третий абзац статьи."), stripped)
        assertTrue(stripped.contains("Первый абзац статьи."), stripped)
    }

    @Test
    fun `a share row is kept when the switch is off`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="share-buttons"><a href="https://vk.com/share">ВКонтакте</a></div>
            </div>
        """.trimIndent()

        val stripped = html.stripAds(CleanupOptions(share = false))

        assertTrue(stripped.contains("ВКонтакте"), stripped)
    }

    // --- subscribe and promo ------------------------------------------------------------------

    @Test
    fun `a subscribe box goes even when it holds a paragraph`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="subscribe">
              <p>Подпишитесь на нашу рассылку и получайте главное за день.</p>
            </div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertFalse(stripped.contains("Подпишитесь на нашу рассылку"), stripped)
        assertTrue(stripped.contains("Третий абзац статьи."), stripped)
    }

    @Test
    fun `a donation appeal and a newsletter box go`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="newsletter-signup">Хотите получать наши письма?</div>
            <div class="donate-box">Поддержите редакцию рублём</div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertFalse(stripped.contains("Хотите получать наши письма?"), stripped)
        assertFalse(stripped.contains("Поддержите редакцию рублём"), stripped)
        assertTrue(stripped.contains("Третий абзац статьи."), stripped)
    }

    // --- related ------------------------------------------------------------------------------

    @Test
    fun `a read-also block with a list of links goes`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <aside class="related-articles">
              <ul>
                <li><a href="/b">Другая новость дня</a></li>
                <li><a href="/c">Ещё одна новость</a></li>
              </ul>
            </aside>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertFalse(stripped.contains("Другая новость дня"), stripped)
        assertFalse(stripped.contains("related-articles"), stripped)
        assertTrue(stripped.contains("Третий абзац статьи."), stripped)
    }

    @Test
    fun `a read-also block with a heading is never removed`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="related-posts">
              <h2>Читайте также</h2>
              <a href="/b">Другая новость дня</a>
            </div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertTrue(stripped.contains("Читайте также"), stripped)
        assertTrue(stripped.contains("Другая новость дня"), stripped)
    }

    // --- navigation and cookie bars -----------------------------------------------------------

    @Test
    fun `breadcrumbs and a cookie bar go`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="breadcrumbs"><a href="/">Главная</a> › <a href="/tech">Технологии</a></div>
            <div id="cookie-consent">Мы используем cookie, чтобы сайт работал.</div>
            <div class="pagination"><a href="?page=2">2</a><a href="?page=3">3</a></div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertFalse(stripped.contains("Главная"), stripped)
        assertFalse(stripped.contains("Мы используем cookie"), stripped)
        assertFalse(stripped.contains("?page=2"), stripped)
        assertTrue(stripped.contains("Третий абзац статьи."), stripped)
    }

    @Test
    fun `a navigation block goes when the switch is on and stays when it is off`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="menu"><a href="/">Главная</a> <a href="/news">Новости</a></div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        assertFalse(html.stripAds().contains("Новости"), html.stripAds())
        assertTrue(html.stripAds(CleanupOptions(navigation = false)).contains("Новости"))
    }

    // --- short blocks -------------------------------------------------------------------------

    @Test
    fun `a bare stub of a block goes`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div>Подписывайтесь на наш канал в Telegram!</div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertFalse(stripped.contains("Подписывайтесь на наш канал"), stripped)
        assertTrue(stripped.contains("Третий абзац статьи."), stripped)
    }

    @Test
    fun `a short block holding a link is not a stub`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="download"><a href="/files/report.pdf">Скачать отчёт</a></div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertTrue(stripped.contains("Скачать отчёт"), stripped)
    }

    @Test
    fun `a short block holding a picture is not a stub`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="caption"><img src="https://example.com/p.jpg" alt=""></div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertTrue(stripped.contains("https://example.com/p.jpg"), stripped)
    }

    // --- the guards ---------------------------------------------------------------------------

    @Test
    fun `the opening of the article is never touched, whatever its classes say`() {
        val html = """
            <div class="article-body">
            <div class="share">Поделиться</div>
            <p>Первый абзац статьи.</p>
            <div class="related">Читайте также</div>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="related">А вот это уже после второго абзаца</div>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertTrue(stripped.contains("Поделиться"), stripped)
        assertTrue(stripped.contains("Читайте также"), stripped)
        assertFalse(stripped.contains("А вот это уже после второго абзаца"), stripped)
    }

    @Test
    fun `the group rules take none of the article when they would eat too much of it`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац.</p>
            <p>Второй абзац.</p>
            <div class="related">Длинный перечень похожих материалов, который по объёму больше половины статьи и потому не должен уходить вместе с остальным.</div>
            </div>
        """.trimIndent()

        val stripped = html.stripAds()

        assertTrue(stripped.contains("Длинный перечень похожих материалов"), stripped)
    }

    @Test
    fun `with the master switch off the body is left exactly as it came`() {
        val html = """
            <div class="promo">Реклама</div>
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="share-buttons"><a href="https://vk.com/share">ВКонтакте</a></div>
            </div>
        """.trimIndent()

        assertEquals(html, html.stripAds(CleanupOptions(enabled = false)))
    }

    @Test
    fun `the clean-up is idempotent`() {
        val html = """
            <div class="article-body">
            <p>Первый абзац статьи.</p>
            <p>Второй абзац статьи.</p>
            <p>Третий абзац статьи, обычный текст, в котором редакция объясняет, что произошло, кто в этом участвовал и что будет дальше.</p>
            <p>Четвёртый абзац статьи, и на нём текст заканчивается: ещё немного подробностей для объёма.</p>
            <div class="share-buttons"><a href="https://vk.com/share">ВКонтакте</a></div>
            <div id="cookie-consent">Мы используем cookie.</div>
            <div>Подписывайтесь на наш канал!</div>
            <p>Третий абзац статьи.</p>
            </div>
        """.trimIndent()

        val once = html.stripAds()

        assertEquals(once, once.stripAds())
    }

    @Test
    fun `the article itself survives the whole clean-up word for word`() {
        val stripped = article.stripAds()

        assertTrue(stripped.contains("Первый абзац статьи, ради которого всё и открывалось."), stripped)
        assertTrue(stripped.contains("Четвёртый абзац, и на нём текст заканчивается."), stripped)
        assertTrue(stripped.contains("Заголовок статьи"), stripped)
    }
}
