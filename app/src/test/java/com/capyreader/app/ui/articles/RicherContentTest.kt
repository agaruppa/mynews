package com.capyreader.app.ui.articles

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The page fetch must not make an article poorer than the feed it came from: a table-laid-out post
 * (yaplakal.com) came back as the page's chrome, and that chrome replaced the feed's own text.
 */
class RicherContentTest {
    @Test
    fun `keeps the feed text when the extraction is poorer`() {
        val feed = """
            <p>Девушке из Красноярска забыли отключить доступ к корпоративному счёту, чем она и
            воспользовалась. За три месяца она совершила 405 поездок, в том числе на новую работу.
            Теперь девушке грозит уголовная ответственность за мошенничество.</p>
        """.trimIndent()
        val extracted = """
            <p>26 ноября 2026 г. в 05:39 от adm@yaplakal.com (shurup)</p>
            <p>Понравился пост?</p>
            <p>Только зарегистрированные и авторизованные пользователи могут оставлять комментарии.</p>
        """.trimIndent()

        assertEquals(feed, richerContent(feedContent = feed, extractedContent = extracted))
    }

    @Test
    fun `takes the extraction when it is richer than the feed`() {
        val feed = "<p>Россиянка потратила ₽330 тыс. на такси за счёт бывшего работодателя.</p>"
        val extracted = """
            <div class="postcolor extended">
              <p>Девушке из Красноярска забыли отключить доступ к корпоративному счёту, чем она и
              воспользовалась. За три месяца она совершила 405 поездок, в том числе на новую работу.</p>
              <p><img src="//r00.yaplakal.ru/pics/pics_preview/4/5/8/21429854.jpg"></p>
            </div>
        """.trimIndent()

        assertEquals(extracted, richerContent(feedContent = feed, extractedContent = extracted))
    }
}
