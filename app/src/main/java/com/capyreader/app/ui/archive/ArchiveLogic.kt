package com.capyreader.app.ui.archive

import com.capyreader.app.preferences.ArchiveRetention
import com.capyreader.app.ui.articles.ArticleItem
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.persistence.ArticleRecords
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * P14fix2: the one query the archive screen makes — the whole history, no window of its own, and the
 * daily quota of a channel ignored.
 *
 * The archive is "every issue before the last one, unread articles included" (P14, requirement г),
 * so the channel's own per-day quota must not cut it: the quota is the list's rule, not the
 * archive's. The badge and the list keep their own queries (the badge counts under the quota, the
 * list shows only the last issue) — this one touches neither.
 *
 * There is no ceiling here on purpose: the archive is the whole history minus the retention, and the
 * retention ([archiveExpired]) is what removes a page. A fixed window would keep older articles in
 * the database while hiding them from the screen, which the ТЗ does not allow.
 */
fun ArticleRecords.archiveCandidates(): List<Article> = byStatus.all(
    status = ArticleStatus.ALL,
    query = null,
    limit = Long.MAX_VALUE,
    offset = 0,
    sortOrder = SortOrder.NEWEST_FIRST,
    wholeHistory = true,
    ignoreQuota = true,
).executeAsList()

/**
 * The owner's rule: the day an article spends between the issue and the archive. A refresh does not
 * empty the list into the archive — the article displaced by a new issue stays where it was and is
 * marked read instead, and only the article that is still not starred and not saved for later after
 * these hours goes to the archive.
 */
const val ARCHIVE_GRACE_HOURS: Long = 24

/**
 * The owner's rule: what belongs to the archive.
 *
 * One way in, and only one: an article is archived when a new issue of its channel has displaced it
 * ([arrivedBeforeItsPass]) and the grace of [ARCHIVE_GRACE_HOURS] since the article itself arrived
 * has run out — and, even then, only when the owner has not marked it as something to keep: a starred
 * article and an article saved to the read-later list stay out of the archive for good ([readLaterURLs]
 * holds the saved addresses, normalized by [normalizeArticleURL]).
 *
 * Reading an article no longer archives it: the owner said "не надо убирать всё сразу в архив,
 * надо отмечать прочитанным" — a read article stays in the common list until its day has passed. The
 * archive stays a view over the rows the list already holds: nothing is copied, nothing is deleted.
 *
 * A channel that was never refreshed in this database has no pass mark: its articles are the current
 * issue rather than archive, so a fresh install does not open on an empty list. [currentBatch] is the
 * set of article ids that arrived at or after their channel's own mark — the same boundary the
 * journal issue is cut by.
 */
fun archiveArticles(
    articles: List<Article>,
    currentBatch: Set<String>,
    passMarks: Map<String, Long>,
    now: Instant = Instant.now(),
    readLaterURLs: Set<String> = emptySet(),
): List<Article> {
    return articles
        .filter { article ->
            archiveMember(
                article = article,
                currentBatch = currentBatch,
                passMarks = passMarks,
                now = now,
                readLaterURLs = readLaterURLs,
            )
        }
        .sortedWith(archiveOrder)
}

/**
 * One article against the rule: displaced by a new issue, its day over, and not something the owner
 * asked to keep. The grace is counted from the article's own arrival stamp, `fetched_at` — never
 * from the channel's pass mark: a refresh every few minutes moves that mark with it, so counting
 * from it would keep every article below its day for ever, leave the archive empty and the list
 * holding the whole history. The count is in whole hours, so twenty-five hours are archive and one
 * hour is not.
 */
private fun archiveMember(
    article: Article,
    currentBatch: Set<String>,
    passMarks: Map<String, Long>,
    now: Instant,
    readLaterURLs: Set<String>,
): Boolean {
    if (!arrivedBeforeItsPass(article, currentBatch, passMarks)) return false
    if (article.starred) return false

    val address = normalizeArticleURL(article.url?.toString())

    if (address != null && address in readLaterURLs) return false

    val hours = ChronoUnit.HOURS.between(Instant.ofEpochMilli(article.fetchedAt), now)

    return hours >= ARCHIVE_GRACE_HOURS
}

/**
 * The owner's rule: an address is compared without its trailing slash, so a saved page and the
 * article it was saved from are one address and not two. Nothing else is touched — the query string
 * and the case are part of the address the feed gave.
 */
fun normalizeArticleURL(url: String?): String? {
    return url?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
}

private fun arrivedBeforeItsPass(
    article: Article,
    currentBatch: Set<String>,
    passMarks: Map<String, Long>,
): Boolean {
    if (article.feedID !in passMarks) return false

    return article.id !in currentBatch
}

/** Newest publication date first, the identifier breaking a tie so two runs draw the same order. */
private val archiveOrder = Comparator<Article> { left, right ->
    val byDate = right.publishedAt.toInstant().compareTo(left.publishedAt.toInstant())

    if (byDate != 0) byDate else right.id.compareTo(left.id)
}

/**
 * P14: the search of the archive — by headline, as the owner types, ignoring case, and over both
 * headlines of an article: the translated one when the translation cache has it and the original
 * one always. Clearing the field returns the whole archive, which is what an empty [query] means
 * here. The search lives only on the archive screen; the article list has its own.
 */
fun archiveSearch(
    archive: List<Article>,
    items: Map<String, ArticleItem>,
    query: String,
): List<Article> {
    val needle = query.trim()

    if (needle.isEmpty()) return archive

    return archive.filter { article ->
        // Both headlines of an article are searched: the one the row would draw (already carrying
        // the translation) and the original the feed wrote.
        val shownTitle = items[article.id]?.displayTitle.orEmpty()

        article.title.contains(needle, ignoreCase = true) ||
            shownTitle.contains(needle, ignoreCase = true)
    }
}

/**
 * P14: the articles the retention has expired — the ones a purge removes for good.
 *
 * Age is the publication date the feed gave the article; an article with no date at all is left
 * alone rather than counted as infinitely old. "Никогда" ([ArchiveRetention.isForever]) expires
 * nothing, and an unread article in the archive falls under the same rule as a read one.
 */
fun archiveExpired(
    archive: List<Article>,
    retention: ArchiveRetention,
    now: Instant,
): List<Article> {
    if (retention.isForever) return emptyList()

    val cutoff = now.minus(retention.days.toLong(), ChronoUnit.DAYS)

    return archive.filter { article ->
        val published = article.publishedAt.toInstant()

        published.isAfter(Instant.EPOCH) && published.isBefore(cutoff)
    }
}

/** One row of the archive screen: the article, and the headline the row shows. */
data class ArchiveRow(
    val article: Article,
    val title: String,
)

/** The rows the screen draws: each article with the headline its row shows. */
fun archiveRows(items: List<ArticleItem>): List<ArchiveRow> {
    return items.map { item ->
        ArchiveRow(
            article = item.article,
            title = item.displayTitle,
        )
    }
}
