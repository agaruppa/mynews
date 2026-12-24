package com.jocmp.capy.articles

import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import java.io.File
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * pikabu.ru serves its pages as windows-1251 and keeps the post in a single `.story__content` block.
 * The generic extractor scored the surrounding chrome instead of the post: the picture post
 * https://pikabu.ru/story/ne_vsyo_u_nas_poteryano_14566378 came back with 12 characters of text and
 * no image at all, https://pikabu.ru/story/shabbat_shalom_14566716 with 0.
 *
 * Fixtures (mercuryparser/src/test/resources/fixtures/pikabu.ru/, saved as UTF-8, downloaded with
 * `Mozilla/5.0 (Linux; Android 14)`):
 * - story_ne_vsyo_u_nas_poteryano_14566378.html — a picture post: the body is one image, the caption
 *   is the image `alt`, there is no text block.
 * - story_otvet_na_post_voditelskoe_14567226.html — a text post of six paragraphs.
 */
class PikabuExtractorTest {
    @Test
    fun `picture post keeps its image and is not reduced to a fragment`() = runTest {
        val content = parse("story_ne_vsyo_u_nas_poteryano_14566378.html")

        assertTrue(content.contains("<img"), "post image is missing, got: ${content.take(400)}")
        assertTrue(
            visibleText(content).isNotBlank(),
            "post text is empty, got: ${content.take(400)}",
        )
        assertTrue(
            content.contains("Не всё у нас потеряно"),
            "post caption is missing, got: ${content.take(400)}",
        )
    }

    @Test
    fun `text post starts with the post body, not with page chrome`() = runTest {
        val content = parse("story_otvet_na_post_voditelskoe_14567226.html")

        assertTrue(
            content.contains("Каждый год ноябрьский снег каждый раз ка"),
            "post body is missing, got: ${content.take(400)}",
        )
    }

    @Test
    fun `russian text comes out readable, not as mojibake`() = runTest {
        val content = parse("story_otvet_na_post_voditelskoe_14567226.html")

        assertTrue(
            content.contains("тормозной путь на льду"),
            "cyrillic text is unreadable, got: ${content.take(400)}",
        )
        listOf("\uFFFD", "Ð", "Ñ", "Ã", "Å").forEach { marker ->
            assertFalse(
                content.contains(marker),
                "mojibake marker $marker in: ${content.take(400)}",
            )
        }
    }

    @Test
    fun `comments and page chrome stay out of the post`() = runTest {
        listOf(
            "story_otvet_na_post_voditelskoe_14567226.html",
            "story_ne_vsyo_u_nas_poteryano_14566378.html",
        ).forEach { fixture ->
            val content = parse(fixture)

            listOf("Комментарии", "Показать ещё", "story__share", "story__tags").forEach { chrome ->
                assertFalse(
                    content.contains(chrome),
                    "$chrome leaked into $fixture: ${content.take(400)}",
                )
            }
        }
    }

    private suspend fun parse(fixture: String): String {
        val parser = MercuryParser { Result.success(read(fixture)) }

        return parser.fetch(URL("https://pikabu.ru/story/post_${fixture.removeSuffix(".html")}"))
            .getOrThrow()
    }

    /** The text of the extracted block; a picture post carries its caption in the image `alt`. */
    private fun visibleText(html: String): String {
        val doc = Jsoup.parse(html)

        return doc.text().ifBlank { doc.select("img[alt]").attr("alt") }
    }

    /**
     * The fixtures live in the mercuryparser module, which owns the extractor; another module's test
     * resources are not on capy's test classpath, so walk up from the test working directory (the
     * capy module) to the checkout root.
     */
    private fun read(fixture: String): String {
        val relative = "mercuryparser/src/test/resources/fixtures/pikabu.ru/$fixture"
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile

        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }

        error("fixture not found: $relative (working directory: ${System.getProperty("user.dir")})")
    }
}
