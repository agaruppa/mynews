package com.capyreader.app.ui.articles.magazine

/**
 * The mosaic rhythm: every fifth article is a full-width hero card, the four in between are
 * half-width cards. A full-line item always closes the current grid line, so
 * `[hero][1][1][1][1][hero]…` tiles without holes.
 */
const val MAGAZINE_HERO_EVERY = 5

fun magazineHeroSpan(index: Int): Boolean = index % MAGAZINE_HERO_EVERY == 0

const val MAGAZINE_HERO_IMAGE_ASPECT_RATIO = 1.6f

const val MAGAZINE_CARD_IMAGE_ASPECT_RATIO = 1f

fun magazineImageAspectRatio(hero: Boolean): Float =
    if (hero) MAGAZINE_HERO_IMAGE_ASPECT_RATIO else MAGAZINE_CARD_IMAGE_ASPECT_RATIO
