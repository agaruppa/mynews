package com.jocmp.capy.translation

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TranslationResponseParserTest {
    @Test
    fun plainJSON() {
        val parsed = TranslationResponseParser.parse("""[{"i":0,"h":"Привет"},{"i":1,"h":"Мир"}]""")

        assertEquals(
            expected = listOf(TranslationSegment(0, "Привет"), TranslationSegment(1, "Мир")),
            actual = parsed,
        )
    }

    @Test
    fun codeFence() {
        val parsed = TranslationResponseParser.parse(
            "```json\n[{\"i\":0,\"h\":\"Привет\"}]\n```"
        )

        assertEquals(expected = listOf(TranslationSegment(0, "Привет")), actual = parsed)
    }

    @Test
    fun textAroundTheArray() {
        val parsed = TranslationResponseParser.parse(
            "Here is the translation:\n[{\"i\":0,\"h\":\"Привет\"}]\nHope this helps."
        )

        assertEquals(expected = listOf(TranslationSegment(0, "Привет")), actual = parsed)
    }

    @Test
    fun notJSON() {
        assertTrue(TranslationResponseParser.parse("no json here").isEmpty())
        assertTrue(TranslationResponseParser.parse("[{\"i\":0,").isEmpty())
    }

    @Test
    fun missingAndExtraIndices() {
        val parsed = TranslationResponseParser.parse(
            """[{"i":0,"h":"a"},{"h":"no index"},{"i":9,"h":"extra"}]"""
        )

        assertEquals(expected = listOf(0, Int.MIN_VALUE, 9), actual = parsed.map { it.index })
    }

    @Test
    fun foreignTagsAreParsedAndLeftForTheSanitizer() {
        val parsed = TranslationResponseParser.parse("""[{"i":0,"h":"<script>x</script>"}]""")

        assertEquals(expected = 1, actual = parsed.size)
        assertTrue(parsed.first().html.contains("script"))
    }
}
