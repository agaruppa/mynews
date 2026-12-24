package com.capyreader.app.ui.archive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.ui.articles.ArticleItem
import com.capyreader.app.ui.articles.TranslatedLinesSource
import com.capyreader.app.ui.articles.toItem
import com.jocmp.capy.Account
import com.jocmp.capy.Article
import com.jocmp.capy.persistence.ArticleRecords
import com.jocmp.capy.persistence.TranslationRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * P14: the one archive of the application.
 *
 * The archive is not a second table: [archiveArticles] derives it from the rows the list already
 * holds — every article a new issue has displaced, once the grace of [ARCHIVE_GRACE_HOURS] has run
 * out and the owner has not starred it or saved it for later. This ViewModel loads that set,
 * translates the headlines it can (the same cache and the same rule
 * the list uses, so the archive shows what the list would have shown), searches it as the owner
 * types, and removes what the retention has expired.
 */
class ArchiveViewModel(
    account: Account,
    private val appPreferences: AppPreferences,
    private val translationRecords: TranslationRecords?,
) : ViewModel() {
    private val articleRecords = ArticleRecords(account.database)

    private var archive: List<Article> = emptyList()

    /** The one substitution point of the archive: every row carries the line it shows. */
    private val lines: TranslatedLinesSource? = translationRecords?.let { records ->
        TranslatedLinesSource(
            records = records,
            targetLanguage = { appPreferences.translationTargetLanguage.get() },
            engine = { "" },
        )
    }

    private var items: List<ArticleItem> = emptyList()

    private var query: String = ""

    private val _rows = MutableStateFlow(emptyList<ArchiveRow>())

    /** The rows the screen draws, already searched and newest publication date first. */
    val rows: StateFlow<List<ArchiveRow>> = _rows

    init {
        viewModelScope.launch { reload() }
    }

    /** Reloads the archive, runs the retention, and redraws the rows under the current search. */
    suspend fun reload() {
        withContext(Dispatchers.IO) {
            // P14fix2: the archive reads the whole history, ignores the channel's daily quota (the
            // previous issue goes in whole, unread articles and quota extras included) and has no
            // window of its own — [archiveCandidates] holds that one query.
            val candidates = articleRecords.archiveCandidates()

            val archive = archiveArticles(
                articles = candidates,
                currentBatch = articleRecords.journalCurrentBatch().keys,
                passMarks = articleRecords.refreshPassMarks(),
                now = Instant.now(),
                // The owner's rule: what he saved to the read-later list is never archived. One
                // query for the whole pass, compared by the normalized address of the article.
                readLaterURLs = articleRecords.readLaterURLs()
                    .mapNotNull(::normalizeArticleURL)
                    .toSet(),
            )

            val expired = archiveExpired(
                archive = archive,
                retention = appPreferences.archiveRetention.get(),
                now = Instant.now(),
            )

            if (expired.isNotEmpty()) {
                articleRecords.deletePages(expired.map { it.id })
            }

            val kept = archive - expired.toSet()

            this@ArchiveViewModel.archive = kept
            items = translatedItems(kept)

            draw()
        }
    }

    /** The search field: filtering happens as the owner types, and clearing it returns everything. */
    fun updateQuery(value: String) {
        query = value
        draw()
    }

    private fun draw() {
        val byID = items.associateBy { it.id }
        val found = archiveSearch(archive, byID, query).map { it.id }.toSet()

        _rows.value = archiveRows(items.filter { it.id in found })
    }

    /**
     * The headlines the translation cache already holds for the archive's articles — read only, no
     * provider request, the same cache the list reads. With the translation off the archive shows
     * the original headlines.
     */
    private suspend fun translatedItems(articles: List<Article>): List<ArticleItem> {
        val source = lines

        if (source == null || appPreferences.translationTrigger.get() == TranslationTrigger.NEVER) {
            return articles.map { it.toItem(translated = null) }
        }

        // A fresh generation per pass: a headline stored by a background run since the last reload
        // is read again instead of being served from the previous answers.
        val generation = System.nanoTime()

        return articles.map { article ->
            article.toItem(translated = source.lines(article, generation = generation))
        }
    }
}

