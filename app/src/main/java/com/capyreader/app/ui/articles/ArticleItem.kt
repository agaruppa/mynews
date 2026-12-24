package com.capyreader.app.ui.articles

import com.jocmp.capy.Article

/**
 * One row of the list, with the two lines it draws decided before any layout reads them: the
 * headline and the excerpt the background translation pass already stored, or the article's own
 * when the cache holds nothing for it.
 *
 * The domain [Article] is left alone on purpose — the wrapper lives in the app module, so the
 * SQLDelight models, the serialisation and the `capy` tests stay as they are. Every list layout
 * takes an [ArticleItem], so a card that reads `article.title` past the translation no longer
 * compiles.
 */
data class ArticleItem(
    val article: Article,
    val displayTitle: String,
    val displaySummary: String?,
) {
    /** The article's identifier: the stable key of a list row, not a line of text. */
    val id: String get() = article.id
}

/** The two lines a list row can have translated; blank means "the cache has nothing to show". */
data class TranslatedLines(
    val title: String = "",
    val summary: String = "",
)

/**
 * The one point where a translation is put in front of the original: a line without a cached
 * translation keeps the article's own, and both lines follow the same rule.
 */
fun Article.toItem(translated: TranslatedLines?): ArticleItem = ArticleItem(
    article = this,
    displayTitle = translated?.title?.takeIf { it.isNotBlank() } ?: title,
    displaySummary = (translated?.summary?.takeIf { it.isNotBlank() } ?: summary)
        .takeIf { it.isNotBlank() },
)
