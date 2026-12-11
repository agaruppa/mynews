package com.capyreader.app.ui.articles

import com.capyreader.app.translation.LanguageDetector
import com.capyreader.app.transfers.MarkdownExportItem
import com.jocmp.capy.Account
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.articles.HtmlToMarkdown
import com.jocmp.capy.articles.MarkdownDocument
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.common.withIOContext
import com.jocmp.capy.db.Database
import com.jocmp.capy.persistence.ArticleRecords
import kotlinx.coroutines.flow.first
import java.time.ZonedDateTime

/**
 * Builds the Markdown document of M3 from what is already on the device: no network call, the body
 * is [Article.content] as it stands (the reader's "extract full text" is the user's own button).
 *
 * The front matter gets the feed title from the feed record, the labels from the saved searches of
 * the article and the language from the platform detector.
 */
class ArticleMarkdownProvider(
    private val account: Account,
    database: Database,
    private val languageDetector: LanguageDetector,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
) {
    private val articles = ArticleRecords(database)

    suspend fun document(article: Article): MarkdownDocument = withIOContext {
        val body = article.content

        MarkdownDocument(
            title = article.title,
            url = article.url?.toString() ?: article.siteURL,
            author = article.author,
            publishedAt = article.publishedAt,
            feedTitle = account.findFeed(article.feedID)?.title,
            labels = account.getArticleSavedSearches(article.id).first(),
            savedAt = now(),
            lang = languageDetector.detect(body),
            body = HtmlToMarkdown.convert(body, baseUrl = article.url?.toString() ?: article.siteURL),
        )
    }

    suspend fun item(article: Article): MarkdownExportItem =
        MarkdownExportItem(articleID = article.id, document = document(article))

    /**
     * The starred batch: the existing `byStatus` query, the file name is computed at export time
     * from the title in the database.
     */
    suspend fun starredItems(limit: Long = STARRED_LIMIT): List<MarkdownExportItem> = withIOContext {
        articles.byStatus.all(
            status = ArticleStatus.STARRED,
            limit = limit,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            // P14fix: an export of the starred articles, not the list — a starred article that was
            // read has left the list but is still exported.
            wholeHistory = true,
        ).executeAsList().map { article ->
            MarkdownExportItem(articleID = article.id, document = document(article))
        }
    }

    companion object {
        const val STARRED_LIMIT = 500L
    }
}
