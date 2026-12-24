package com.jocmp.capy.persistence.articles

import app.cash.sqldelight.Query
import com.jocmp.capy.db.ArticlesByFeedQueries
import com.jocmp.capy.db.ArticlesBySavedSearchQueries
import com.jocmp.capy.db.ArticlesByStatusQueries
import com.jocmp.capy.db.ArticlesQueries
import com.jocmp.capy.persistence.listMapper

/**
 * 0.5.52: every quota-filtered query exists twice in the .sq files — with the quota and with it
 * left out — and the pair is chosen here, in Kotlin, by the caller's flag.
 *
 * The split exists because of the planner. While the predicate carried `:ignoreQuota` as a bind
 * parameter (`:ignoreQuota OR feeds.daily_quota = 0 OR ... OR articles.quota_hidden = 0`) the
 * disjunction implied nothing about `quota_hidden`, so SQLite could not prove that the partial
 * index `articles_quota_visible (published_at DESC, id DESC) WHERE quota_hidden = 0` covers the
 * list, and it walked the full `articles_published_at_index` with a TEMP B-TREE for the second
 * sort term. The quota variant spells the same rule without the parameter:
 *
 *     AND articles.quota_hidden = 0
 *     AND (feeds.daily_quota = 0 OR COALESCE(article_statuses.starred, 0) = 1
 *          OR articles.quota_hidden = 0)
 *
 * `quota_hidden = 0` as a top-level conjunct is what lets the planner pick the partial index; the
 * disjunction stays as the owner's rule (a channel without a quota hides nothing, a starred
 * article is never hidden). The `NoQuota` variant drops the clause altogether and is what the
 * bypass path runs — the archive, the reading list, "show hidden articles".
 *
 * `quota = true` means the quota is applied.
 */

internal fun ArticlesByStatusQueries.quotaListNewestFirst(
    quota: Boolean,
    read: Boolean?,
    starred: Boolean?,
    limit: Long,
    offset: Long,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    query: String?,
    wholeHistory: Boolean,
    priorities: List<String>,
) = if (quota) {
    allNewestFirst(
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        query = query,
        wholeHistory = wholeHistory,
        priorities = priorities,
        mapper = ::listMapper,
    )
} else {
    allNewestFirstNoQuota(
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        query = query,
        wholeHistory = wholeHistory,
        priorities = priorities,
        mapper = ::listMapper,
    )
}

internal fun ArticlesByStatusQueries.quotaListOldestFirst(
    quota: Boolean,
    read: Boolean?,
    starred: Boolean?,
    limit: Long,
    offset: Long,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    query: String?,
    wholeHistory: Boolean,
    priorities: List<String>,
) = if (quota) {
    allOldestFirst(
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        query = query,
        wholeHistory = wholeHistory,
        priorities = priorities,
        mapper = ::listMapper,
    )
} else {
    allOldestFirstNoQuota(
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        query = query,
        wholeHistory = wholeHistory,
        priorities = priorities,
        mapper = ::listMapper,
    )
}

internal fun ArticlesByStatusQueries.quotaCountAll(
    quota: Boolean,
    read: Boolean?,
    starred: Boolean?,
    query: String?,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    wholeHistory: Boolean,
    priorities: List<String>,
) = if (quota) {
    countAll(
        read = read,
        starred = starred,
        query = query,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        wholeHistory = wholeHistory,
        priorities = priorities,
    )
} else {
    countAllNoQuota(
        read = read,
        starred = starred,
        query = query,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        wholeHistory = wholeHistory,
        priorities = priorities,
    )
}

internal fun ArticlesByStatusQueries.quotaFindArticleIDs(
    quota: Boolean,
    starred: Boolean?,
    afterArticleID: String?,
    beforeArticleID: String?,
    publishedSince: Long?,
    newestFirst: Boolean,
    query: String?,
    wholeHistory: Boolean,
    priorities: List<String>,
) = if (quota) {
    findArticleIDs(
        starred = starred,
        afterArticleID = afterArticleID,
        beforeArticleID = beforeArticleID,
        publishedSince = publishedSince,
        newestFirst = newestFirst,
        query = query,
        wholeHistory = wholeHistory,
        priorities = priorities,
    )
} else {
    findArticleIDsNoQuota(
        starred = starred,
        afterArticleID = afterArticleID,
        beforeArticleID = beforeArticleID,
        publishedSince = publishedSince,
        newestFirst = newestFirst,
        query = query,
        wholeHistory = wholeHistory,
        priorities = priorities,
    )
}

internal fun ArticlesByStatusQueries.quotaArticleBefore(
    quota: Boolean,
    newestFirst: Boolean,
    articleID: String,
    read: Boolean?,
    lastReadAt: Long?,
    wholeHistory: Boolean,
    starred: Boolean?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    query: String?,
    priorities: List<String>,
) = if (newestFirst) {
    if (quota) {
        articleBeforeNewestFirst(
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        )
    } else {
        articleBeforeNewestFirstNoQuota(
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        )
    }
} else {
    if (quota) {
        articleBeforeOldestFirst(
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        )
    } else {
        articleBeforeOldestFirstNoQuota(
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        )
    }
}

internal fun ArticlesByStatusQueries.quotaArticleAfter(
    quota: Boolean,
    newestFirst: Boolean,
    articleID: String,
    read: Boolean?,
    lastReadAt: Long?,
    wholeHistory: Boolean,
    starred: Boolean?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    query: String?,
    priorities: List<String>,
) = if (newestFirst) {
    if (quota) {
        articleAfterNewestFirst(
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        )
    } else {
        articleAfterNewestFirstNoQuota(
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        )
    }
} else {
    if (quota) {
        articleAfterOldestFirst(
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        )
    } else {
        articleAfterOldestFirstNoQuota(
            articleID = articleID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
            priorities = priorities,
        )
    }
}

internal fun ArticlesByFeedQueries.quotaListNewestFirst(
    quota: Boolean,
    feedIDs: List<String>,
    query: String?,
    read: Boolean?,
    starred: Boolean?,
    limit: Long,
    offset: Long,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    priorities: List<String>,
    wholeHistory: Boolean,
) = if (quota) {
    allNewestFirst(
        feedIDs = feedIDs,
        query = query,
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        priorities = priorities,
        wholeHistory = wholeHistory,
        mapper = ::listMapper,
    )
} else {
    allNewestFirstNoQuota(
        feedIDs = feedIDs,
        query = query,
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        priorities = priorities,
        wholeHistory = wholeHistory,
        mapper = ::listMapper,
    )
}

internal fun ArticlesByFeedQueries.quotaListOldestFirst(
    quota: Boolean,
    feedIDs: List<String>,
    query: String?,
    read: Boolean?,
    starred: Boolean?,
    limit: Long,
    offset: Long,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    priorities: List<String>,
    wholeHistory: Boolean,
) = if (quota) {
    allOldestFirst(
        feedIDs = feedIDs,
        query = query,
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        priorities = priorities,
        wholeHistory = wholeHistory,
        mapper = ::listMapper,
    )
} else {
    allOldestFirstNoQuota(
        feedIDs = feedIDs,
        query = query,
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        priorities = priorities,
        wholeHistory = wholeHistory,
        mapper = ::listMapper,
    )
}

internal fun ArticlesByFeedQueries.quotaCountAll(
    quota: Boolean,
    feedIDs: List<String>,
    query: String?,
    read: Boolean?,
    starred: Boolean?,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    priorities: List<String>,
    wholeHistory: Boolean,
) = if (quota) {
    countAll(
        feedIDs = feedIDs,
        query = query,
        read = read,
        starred = starred,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        priorities = priorities,
        wholeHistory = wholeHistory,
    )
} else {
    countAllNoQuota(
        feedIDs = feedIDs,
        query = query,
        read = read,
        starred = starred,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        priorities = priorities,
        wholeHistory = wholeHistory,
    )
}

internal fun ArticlesByFeedQueries.quotaFindArticleIDs(
    quota: Boolean,
    feedIDs: List<String>,
    starred: Boolean?,
    afterArticleID: String?,
    beforeArticleID: String?,
    publishedSince: Long?,
    newestFirst: Boolean,
    query: String?,
    priorities: List<String>,
    wholeHistory: Boolean,
) = if (quota) {
    findArticleIDs(
        feedIDs = feedIDs,
        starred = starred,
        afterArticleID = afterArticleID,
        beforeArticleID = beforeArticleID,
        publishedSince = publishedSince,
        newestFirst = newestFirst,
        query = query,
        priorities = priorities,
        wholeHistory = wholeHistory,
    )
} else {
    findArticleIDsNoQuota(
        feedIDs = feedIDs,
        starred = starred,
        afterArticleID = afterArticleID,
        beforeArticleID = beforeArticleID,
        publishedSince = publishedSince,
        newestFirst = newestFirst,
        query = query,
        priorities = priorities,
        wholeHistory = wholeHistory,
    )
}

internal fun ArticlesByFeedQueries.quotaArticleBefore(
    quota: Boolean,
    newestFirst: Boolean,
    articleID: String,
    feedIDs: List<String>,
    read: Boolean?,
    lastReadAt: Long?,
    wholeHistory: Boolean,
    starred: Boolean?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    priorities: List<String>,
    query: String?,
) = if (newestFirst) {
    if (quota) {
        articleBeforeNewestFirst(
            articleID = articleID,
            feedIDs = feedIDs,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            priorities = priorities,
            query = query,
        )
    } else {
        articleBeforeNewestFirstNoQuota(
            articleID = articleID,
            feedIDs = feedIDs,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            priorities = priorities,
            query = query,
        )
    }
} else {
    if (quota) {
        articleBeforeOldestFirst(
            articleID = articleID,
            feedIDs = feedIDs,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            priorities = priorities,
            query = query,
        )
    } else {
        articleBeforeOldestFirstNoQuota(
            articleID = articleID,
            feedIDs = feedIDs,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            priorities = priorities,
            query = query,
        )
    }
}

internal fun ArticlesByFeedQueries.quotaArticleAfter(
    quota: Boolean,
    newestFirst: Boolean,
    articleID: String,
    feedIDs: List<String>,
    read: Boolean?,
    lastReadAt: Long?,
    wholeHistory: Boolean,
    starred: Boolean?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    priorities: List<String>,
    query: String?,
) = if (newestFirst) {
    if (quota) {
        articleAfterNewestFirst(
            articleID = articleID,
            feedIDs = feedIDs,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            priorities = priorities,
            query = query,
        )
    } else {
        articleAfterNewestFirstNoQuota(
            articleID = articleID,
            feedIDs = feedIDs,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            priorities = priorities,
            query = query,
        )
    }
} else {
    if (quota) {
        articleAfterOldestFirst(
            articleID = articleID,
            feedIDs = feedIDs,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            priorities = priorities,
            query = query,
        )
    } else {
        articleAfterOldestFirstNoQuota(
            articleID = articleID,
            feedIDs = feedIDs,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            priorities = priorities,
            query = query,
        )
    }
}

internal fun ArticlesBySavedSearchQueries.quotaListNewestFirst(
    quota: Boolean,
    savedSearchID: String,
    query: String?,
    read: Boolean?,
    starred: Boolean?,
    limit: Long,
    offset: Long,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    wholeHistory: Boolean,
) = if (quota) {
    allNewestFirst(
        savedSearchID = savedSearchID,
        query = query,
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        wholeHistory = wholeHistory,
        mapper = ::listMapper,
    )
} else {
    allNewestFirstNoQuota(
        savedSearchID = savedSearchID,
        query = query,
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        wholeHistory = wholeHistory,
        mapper = ::listMapper,
    )
}

internal fun ArticlesBySavedSearchQueries.quotaListOldestFirst(
    quota: Boolean,
    savedSearchID: String,
    query: String?,
    read: Boolean?,
    starred: Boolean?,
    limit: Long,
    offset: Long,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    wholeHistory: Boolean,
) = if (quota) {
    allOldestFirst(
        savedSearchID = savedSearchID,
        query = query,
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        wholeHistory = wholeHistory,
        mapper = ::listMapper,
    )
} else {
    allOldestFirstNoQuota(
        savedSearchID = savedSearchID,
        query = query,
        read = read,
        starred = starred,
        limit = limit,
        offset = offset,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        wholeHistory = wholeHistory,
        mapper = ::listMapper,
    )
}

internal fun ArticlesBySavedSearchQueries.quotaCountAll(
    quota: Boolean,
    savedSearchID: String,
    query: String?,
    read: Boolean?,
    starred: Boolean?,
    lastReadAt: Long?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    wholeHistory: Boolean,
) = if (quota) {
    countAll(
        savedSearchID = savedSearchID,
        query = query,
        read = read,
        starred = starred,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        wholeHistory = wholeHistory,
    )
} else {
    countAllNoQuota(
        savedSearchID = savedSearchID,
        query = query,
        read = read,
        starred = starred,
        lastReadAt = lastReadAt,
        lastUnstarredAt = lastUnstarredAt,
        publishedSince = publishedSince,
        wholeHistory = wholeHistory,
    )
}

internal fun ArticlesBySavedSearchQueries.quotaFindArticleIDs(
    quota: Boolean,
    savedSearchID: String,
    starred: Boolean?,
    afterArticleID: String?,
    beforeArticleID: String?,
    publishedSince: Long?,
    newestFirst: Boolean,
    query: String?,
    wholeHistory: Boolean,
) = if (quota) {
    findArticleIDs(
        savedSearchID = savedSearchID,
        starred = starred,
        afterArticleID = afterArticleID,
        beforeArticleID = beforeArticleID,
        publishedSince = publishedSince,
        newestFirst = newestFirst,
        query = query,
        wholeHistory = wholeHistory,
    )
} else {
    findArticleIDsNoQuota(
        savedSearchID = savedSearchID,
        starred = starred,
        afterArticleID = afterArticleID,
        beforeArticleID = beforeArticleID,
        publishedSince = publishedSince,
        newestFirst = newestFirst,
        query = query,
        wholeHistory = wholeHistory,
    )
}

internal fun ArticlesBySavedSearchQueries.quotaArticleBefore(
    quota: Boolean,
    newestFirst: Boolean,
    articleID: String,
    savedSearchID: String,
    read: Boolean?,
    lastReadAt: Long?,
    wholeHistory: Boolean,
    starred: Boolean?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    query: String?,
) = if (newestFirst) {
    if (quota) {
        articleBeforeNewestFirst(
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
        )
    } else {
        articleBeforeNewestFirstNoQuota(
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
        )
    }
} else {
    if (quota) {
        articleBeforeOldestFirst(
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
        )
    } else {
        articleBeforeOldestFirstNoQuota(
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
        )
    }
}

internal fun ArticlesBySavedSearchQueries.quotaArticleAfter(
    quota: Boolean,
    newestFirst: Boolean,
    articleID: String,
    savedSearchID: String,
    read: Boolean?,
    lastReadAt: Long?,
    wholeHistory: Boolean,
    starred: Boolean?,
    lastUnstarredAt: Long?,
    publishedSince: Long?,
    query: String?,
) = if (newestFirst) {
    if (quota) {
        articleAfterNewestFirst(
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
        )
    } else {
        articleAfterNewestFirstNoQuota(
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
        )
    }
} else {
    if (quota) {
        articleAfterOldestFirst(
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
        )
    } else {
        articleAfterOldestFirstNoQuota(
            articleID = articleID,
            savedSearchID = savedSearchID,
            read = read,
            lastReadAt = lastReadAt,
            wholeHistory = wholeHistory,
            starred = starred,
            lastUnstarredAt = lastUnstarredAt,
            publishedSince = publishedSince,
            query = query,
        )
    }
}

/**
 * The per-feed badge map. The two queries return two generated row types (`CountAll` and
 * `CountAllNoQuota`), so the mapper is passed in and both sides answer with the caller's own type.
 */
internal fun <T : Any> ArticlesQueries.quotaCountAll(
    quota: Boolean,
    read: Boolean?,
    starred: Boolean?,
    publishedSince: Long?,
    query: String?,
    wholeHistory: Boolean,
    priorities: List<String>,
    mapper: (String?, Long) -> T,
): Query<T> = if (quota) {
    countAll(
        read = read,
        starred = starred,
        publishedSince = publishedSince,
        query = query,
        wholeHistory = wholeHistory,
        priorities = priorities,
        mapper = mapper,
    )
} else {
    countAllNoQuota(
        read = read,
        starred = starred,
        publishedSince = publishedSince,
        query = query,
        wholeHistory = wholeHistory,
        priorities = priorities,
        mapper = mapper,
    )
}
