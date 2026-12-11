package com.jocmp.capy.articles

import kotlinx.coroutines.test.runTest
import java.io.File
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The first post of a yaplakal.com topic sits in a table-based layout that the generic extractor
 * clears away as boilerplate, so the reader showed the page's chrome (date line, "Понравился
 * пост?", login notice, list of readers) instead of the post. The site's own extractor reads
 * `.postcolor.extended`.
 *
 * Fixture: mercuryparser/src/test/resources/fixtures/yaplakal.com/topic3145920.html — the topic
 * page as downloaded with a plain mobile User-Agent.
 */
class YaplakalExtractorTest {
    private val url = URL("https://www.yaplakal.com/forum1/topic3145920.html")

    @Test
    fun `extracts the first post and leaves the page chrome behind`() = runTest {
        val parser = MercuryParser { Result.success(fixture()) }

        val content = parser.fetch(url).getOrThrow()

        assertTrue(
            content.contains("Девушке из Красноярска забыли отключить доступ"),
            "post body is missing, got: ${content.take(400)}",
        )
        assertTrue(
            content.contains("pics_preview"),
            "post image is missing, got: ${content.take(400)}",
        )
        assertFalse(content.contains("Понравился пост"), "page chrome leaked: ${content.take(400)}")
        assertFalse(content.contains("Пользователей читают эту тему"), "page chrome leaked: ${content.take(400)}")
        assertFalse(content.contains("Только зарегистрированные"), "page chrome leaked: ${content.take(400)}")
        assertFalse(
            content.contains("Размещено через приложение"),
            "the site-app service line is not removed: ${content.take(400)}",
        )
    }

    /**
     * The fixture lives in the mercuryparser module, which owns the extractor; another module's
     * test resources are not on capy's test classpath, so walk up from the test working directory
     * (the capy module) to the checkout root.
     */
    private fun fixture(): String {
        val relative = "mercuryparser/src/test/resources/fixtures/yaplakal.com/topic3145920.html"
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile

        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }

        error("fixture not found: $relative (working directory: ${System.getProperty("user.dir")})")
    }
}
