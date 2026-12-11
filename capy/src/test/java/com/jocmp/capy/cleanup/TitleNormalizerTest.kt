package com.jocmp.capy.cleanup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class TitleNormalizerTest {
    @Test
    fun normalize_ignoresCase() {
        assertEquals("apple", TitleNormalizer.normalize("Apple"))
        assertEquals("apple", TitleNormalizer.normalize("APPLE"))
    }

    @Test
    fun normalize_ignoresPunctuation() {
        assertEquals("итоги2026", TitleNormalizer.normalize("Итоги-2026"))
        assertEquals("итоги2026", TitleNormalizer.normalize("Итоги 2026"))
        assertEquals(
            TitleNormalizer.normalize("Apple представила iPhone"),
            TitleNormalizer.normalize(" apple представила  IPHONE "),
        )
    }

    @Test
    fun normalize_keepsDifferentWordsApart() {
        assertNotEquals(
            TitleNormalizer.normalize("Apple представила iPhone"),
            TitleNormalizer.normalize("… новый iPhone"),
        )
    }

    @Test
    fun normalize_dropsEmoji() {
        assertEquals("greatnews", TitleNormalizer.normalize("Great news 🎉🔥"))
    }

    @Test
    fun normalize_collapsesNonBreakingSpace() {
        assertEquals("appleiphone", TitleNormalizer.normalize("Apple\u00A0iPhone"))
    }

    @Test
    fun normalize_mixesCyrillicAndLatin() {
        assertEquals("iphone15обзор", TitleNormalizer.normalize("iPhone 15 — обзор"))
        assertEquals("iphone15обзор", TitleNormalizer.normalize("IPHONE 15 — ОБЗОР"))
    }

    @Test
    fun normalize_stripsMarkup() {
        assertEquals("applenews", TitleNormalizer.normalize("<i>Apple</i> news"))
    }
}
