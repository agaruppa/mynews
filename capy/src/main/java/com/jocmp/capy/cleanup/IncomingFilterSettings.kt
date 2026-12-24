package com.jocmp.capy.cleanup

import com.jocmp.capy.AccountPreferences

/**
 * Snapshot of the incoming-cleanup settings, read once per refresh.
 */
data class IncomingFilterSettings(
    val enabled: Boolean = true,
    val maxAgeDays: Int = 30,
    val maxPerSync: Int = 20,
    val titleMaxLength: Int = 160,
    val defaultKeywords: Boolean = true,
) {
    companion object {
        const val DEFAULT_LOOKBACK_DAYS = 60L

        fun from(preferences: AccountPreferences) = IncomingFilterSettings(
            enabled = preferences.cleanerEnabled.get(),
            maxAgeDays = preferences.cleanerMaxAgeDays.get(),
            maxPerSync = preferences.cleanerMaxPerSync.get(),
            titleMaxLength = preferences.cleanerTitleMaxLength.get(),
            defaultKeywords = preferences.cleanerDefaultKeywords.get(),
        )
    }
}
