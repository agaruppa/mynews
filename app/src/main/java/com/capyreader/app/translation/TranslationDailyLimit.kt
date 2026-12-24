package com.capyreader.app.translation

/**
 * The ladder the daily limit is picked from, in characters of source text. Seven rungs, and the
 * panel offers exactly these: a number that is not on the ladder is not a choice the screen can
 * show.
 *
 * Zero is the "no limit" rung the worker and the usage line already understand. The top rung is a
 * million characters — far more than one reader sends in a day, and there for the owner who does not
 * want to think about it.
 */
object TranslationDailyLimit {
    val steps: List<Int> = listOf(0, 20_000, 50_000, 100_000, 250_000, 500_000, 1_000_000)

    /** What a fresh install allows a day: a hundred thousand characters. */
    const val DEFAULT = 100_000

    /**
     * A stored number that is not on the ladder is read as the nearest higher rung — a limit typed
     * in an older build (37, say) shows and counts as 20 000. Zero stays zero, and a number above
     * the top rung reads as the top rung: there is nothing above it to round up to.
     *
     * Called from the one place the setting is read (see `AppPreferences.translationDailyLimit`), so
     * the settings screen and the budget can never disagree about the limit.
     */
    fun normalize(value: Int): Int {
        if (value <= 0) return 0

        return steps.firstOrNull { step -> step >= value } ?: steps.last()
    }
}
