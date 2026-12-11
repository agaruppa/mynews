package com.jocmp.capy.persistence

import com.jocmp.capy.ArticleStatus

internal data class ArticleStatusPair(
    val read: Boolean?,
    val starred: Boolean?
)

internal val ArticleStatus.toStatusPair: ArticleStatusPair
    get() = when(this) {
        ArticleStatus.ALL -> ArticleStatusPair(read = null, starred = null)
        ArticleStatus.UNREAD -> ArticleStatusPair(read = false, starred = null)
        ArticleStatus.STARRED -> ArticleStatusPair(read = null, starred = true)
    }

/**
 * The status per-feed and per-saved-search counts are taken under: unread everywhere the list shows
 * unread, starred in the starred view. [forCounts] is the pair form of the same rule — the saved
 * query counts pass this status to a counting query, and the two must not drift apart.
 */
internal val ArticleStatus.forCountsStatus: ArticleStatus
    get() = when (this) {
        ArticleStatus.STARRED -> ArticleStatus.STARRED
        else -> ArticleStatus.UNREAD
    }

internal val ArticleStatus.forCounts: ArticleStatusPair
    get() = when(this) {
        ArticleStatus.STARRED -> ArticleStatusPair(read = null, starred = true)
        else -> ArticleStatusPair(read = false, starred = null)
    }
