package com.capyreader.app.preferences

import androidx.annotation.StringRes
import com.capyreader.app.R

/**
 * P14: how long the archive keeps an article before the retention removes it for good.
 *
 * One value for the whole application: it lives under one key, is set only from the archive screen's
 * "⋮" menu, and the feed settings do not repeat it. [days] of zero means "never" — nothing is
 * removed at all.
 */
enum class ArchiveRetention(@StringRes val labelKey: Int, val days: Int) {
    WEEK(R.string.archive_keep_7_days, 7),
    MONTH(R.string.archive_keep_30_days, 30),
    QUARTER(R.string.archive_keep_90_days, 90),
    HALF_YEAR(R.string.archive_keep_180_days, 180),
    YEAR(R.string.archive_keep_year, 365),
    NEVER(R.string.archive_keep_never, 0);

    /** "Никогда": the retention takes no part, nothing is deleted. */
    val isForever: Boolean
        get() = days <= 0

    companion object {
        /** The brief's default: 30 days. */
        val default = MONTH
    }
}
