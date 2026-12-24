package com.capyreader.app.ui.articles

import com.capyreader.app.ui.archive.normalizeArticleURL
import com.jocmp.capy.Article

/**
 * The owner's list: "Список для чтения" — what he asked to read later, one row per address.
 *
 * Saving for later writes a page of its own into the read-later feed (`Account.createPage`), so the
 * saved copy and the article it was saved from are two rows with one URL. `feeds.read_later` holds
 * the addresses (`readLaterURLs`); an article belongs to the list when its own address, normalized
 * by [normalizeArticleURL], is one of them. Two rows of one address are one entry: the channel's
 * article is preferred, because it carries the channel's name on its row, and the saved page is
 * kept as the fallback for an address whose original is no longer in the database.
 *
 * The list is the owner's own set, not an issue: age does not take an article out of it (an address
 * saved thirty days ago is still there) and the per-channel daily quota does not cut it. Both rules
 * are held by the candidates the caller passes — `ArticleRecords.readLaterCandidates` reads the whole
 * history with the quota ignored — and this function has no clock and no quota of its own to apply.
 *
 * The order is the list's usual one: publication date, newest first, the identifier breaking a tie
 * so two runs draw the same list.
 */
fun readLaterArticles(
    candidates: List<Article>,
    savedURLs: Collection<String?>,
    savedPageFeedIDs: Set<String> = emptySet(),
): List<Article> {
    val saved = savedURLs.mapNotNull(::normalizeArticleURL).toSet()

    if (saved.isEmpty()) return emptyList()

    val byAddress = LinkedHashMap<String, Article>()

    candidates.forEach { article ->
        val address = normalizeArticleURL(article.url?.toString()) ?: return@forEach

        if (address !in saved) return@forEach

        val held = byAddress[address]

        val pageReplacesArticle = held != null &&
            held.feedID in savedPageFeedIDs &&
            article.feedID !in savedPageFeedIDs

        if (held == null || pageReplacesArticle) {
            byAddress[address] = article
        }
    }

    return byAddress.values.sortedWith(readLaterOrder)
}

/** Newest publication date first, the identifier breaking a tie as the archive's order does. */
private val readLaterOrder = Comparator<Article> { left, right ->
    val byDate = right.publishedAt.toInstant().compareTo(left.publishedAt.toInstant())

    if (byDate != 0) byDate else right.id.compareTo(left.id)
}
