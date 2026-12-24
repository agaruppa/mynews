package com.capyreader.app.preferences

import androidx.annotation.StringRes
import com.capyreader.app.R

/**
 * How the article list is built: one chronology by publication date ([TIME], the default), or a
 * journal issue — the same chronology with a cap on how many articles one source may bring
 * ([JOURNAL]).
 */
enum class ArticleListGrouping(@StringRes val translationKey: Int) {
    TIME(R.string.article_list_grouping_by_time),
    JOURNAL(R.string.article_list_grouping_journal);

    companion object {
        val default = TIME
    }
}
