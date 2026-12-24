package com.jocmp.capy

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
