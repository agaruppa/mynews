package com.capyreader.app.ui.articles.magazine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MagazineSpanPatternTest {
    @Test
    fun `every fifth index is a hero`() {
        assertTrue(listOf(0, 5, 10).all { magazineHeroSpan(it) })
    }

    @Test
    fun `no two consecutive indices are heroes`() {
        assertFalse((0..50).any { magazineHeroSpan(it) && magazineHeroSpan(it + 1) })
    }

    @Test
    fun `indices between heroes are half width`() {
        assertFalse(listOf(1, 2, 3, 4, 6, 9, 11).any { magazineHeroSpan(it) })
    }

    @Test
    fun `hero and card keep their own aspect ratio`() {
        assertEquals(
            MAGAZINE_HERO_IMAGE_ASPECT_RATIO,
            magazineImageAspectRatio(hero = true),
            0.01f
        )
        assertEquals(
            MAGAZINE_CARD_IMAGE_ASPECT_RATIO,
            magazineImageAspectRatio(hero = false),
            0.01f
        )
    }
}
