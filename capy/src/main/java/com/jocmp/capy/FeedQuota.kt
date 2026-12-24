package com.jocmp.capy

import java.time.Instant
import java.time.ZoneId

/**
 * Highest daily quota a feed may have. A quota of any number from 0 to [MaxDailyQuota] is allowed;
 * 0 means "no limit".
 */
const val MaxDailyQuota: Int = 999

/**
 * Shortcuts offered next to the quota field. They only fill the field in — the owner may type any
 * number instead.
 */
val QuotaPresets: List<Int> = listOf(5, 10, 20, 30)

/**
 * Reads the quota field. Accepts digits only, in `0..`[MaxDailyQuota]; anything else (`""`, `"abc"`,
 * `"1000"`, a sign, a decimal) is `null`, which keeps the save button disabled.
 */
fun parseQuota(input: String): Int? {
    val trimmed = input.trim()

    if (trimmed.isEmpty() || trimmed.length > MaxDailyQuota.toString().length) return null
    if (!trimmed.all { it in '0'..'9' }) return null

    val value = trimmed.toIntOrNull() ?: return null

    return value.takeIf { it <= MaxDailyQuota }
}

/**
 * 0.5.51: the quota's day bucket — the local calendar day an article belongs to, as an epoch day
 * (days since 1970-01-01 in the user's own zone).
 *
 * The day is derived from the article's own publication date, with the zone's real rules, so an
 * article keeps its bucket for good: no later pass, no change of the clock and no daylight saving
 * change moves it. One offset for the whole history is what this replaces — it put every article on
 * the wrong side of a daylight saving change in the same bucket.
 *
 * An article with no date ([publishedAt] is null) is given the day it is stored on, not the day
 * some later pass happens to run: `quota_day` is written once at insert and never touched again.
 *
 * @param publishedAt publication date, epoch seconds, or null when the channel gave none.
 * @param now epoch seconds to fall back on for an undated article.
 * @param zone the user's zone; the device's own unless a test says otherwise.
 */
fun quotaDayFor(
    publishedAt: Long?,
    now: Long = Instant.now().epochSecond,
    zone: ZoneId = ZoneId.systemDefault(),
): Long {
    val at = publishedAt ?: now

    return Instant.ofEpochSecond(at).atZone(zone).toLocalDate().toEpochDay()
}

/**
 * The stamp of the zone the stored quota days were derived in: the zone's id and its current UTC
 * offset, e.g. `Europe/Moscow|10800`. The quota days are only wrong when this changes — the device
 * moved to another time zone — and that is the rare case a full re-derivation is for.
 */
fun quotaZoneStamp(
    zone: ZoneId = ZoneId.systemDefault(),
    now: Long = Instant.now().epochSecond,
): String {
    val offset = zone.rules.getOffset(Instant.ofEpochSecond(now)).totalSeconds

    return "${zone.id}|$offset"
}
