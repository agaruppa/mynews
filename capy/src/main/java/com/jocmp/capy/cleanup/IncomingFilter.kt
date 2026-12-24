package com.jocmp.capy.cleanup

/**
 * Rules applied to the incoming items of one feed before they are written to the database.
 *
 * Every function here is pure: no database, no Android, no clock. The caller supplies the
 * cutoff and the set of titles the feed already has.
 */
object IncomingFilter {

    /**
     * Drops items published before [cutoffEpochSec]. A cutoff of 0 or less disables the rule.
     */
    fun <T> dropOlderThan(
        items: List<T>,
        cutoffEpochSec: Long,
        publishedAt: (T) -> Long,
    ): List<T> {
        if (cutoffEpochSec <= 0L) {
            return items
        }

        return items.filter { publishedAt(it) >= cutoffEpochSec }
    }

    /**
     * Drops items whose normalised title is already known for this feed or was accepted earlier
     * in the same run. [knownTitles] is extended with every accepted title, so it can be reused
     * for the next batch.
     */
    fun <T> dedupeByTitle(
        items: List<T>,
        knownTitles: MutableSet<String>,
        title: (T) -> String,
    ): List<T> {
        val accepted = mutableListOf<T>()

        items.forEach { item ->
            val key = TitleNormalizer.normalize(title(item))

            if (key.isEmpty()) {
                accepted.add(item)
                return@forEach
            }

            if (knownTitles.add(key)) {
                accepted.add(item)
            }
        }

        return accepted
    }

    /**
     * Shortens [title] to at most [max] characters plus an ellipsis, cutting at the last space
     * inside the limit when there is one. A [max] of 0 or less leaves the title untouched.
     */
    fun truncateTitle(title: String, max: Int): String {
        if (max <= 0 || title.length <= max) {
            return title
        }

        val head = title.substring(0, max)
        val lastSpace = head.lastIndexOf(' ')
        val trimmed = if (lastSpace > 0) head.substring(0, lastSpace) else head

        return trimmed.trimEnd() + ELLIPSIS
    }

    /**
     * Keeps at most [max] items, in feed order. A [max] of 0 or less disables the limit.
     */
    fun <T> capPerSync(items: List<T>, max: Int): List<T> {
        if (max <= 0) {
            return items
        }

        return items.take(max)
    }

    private const val ELLIPSIS = "…"
}
