package com.jocmp.capy

import com.jocmp.capy.accounts.AutoDelete
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.common.TimeHelpers
import com.jocmp.capy.preferences.Preference
import com.jocmp.capy.preferences.PreferenceStore
import com.jocmp.capy.preferences.getEnum
import java.time.ZonedDateTime

class AccountPreferences(
    private val store: PreferenceStore,
) {
    val source: Preference<Source>
        get() = store.getEnum("source", Source.LOCAL)

    val username: Preference<String>
        get() = store.getString("username", "")

    val url: Preference<String>
        get() = store.getString("api_url", "")

    val clientCertAlias: Preference<String>
        get() = store.getString("client_cert_alias", "")

    val password: Preference<String>
        get() = store.getString("password", "")

    val autoDelete: Preference<AutoDelete>
        get() = store.getEnum("auto_delete_articles", AutoDelete.default)

    val filterKeywords: Preference<Set<String>>
        get() = store.getStringSet("keyword_blocklist")

    val cleanerEnabled: Preference<Boolean>
        get() = store.getBoolean("cleaner_enabled", true)

    val cleanerMaxAgeDays: Preference<Int>
        get() = store.getInt("cleaner_max_age_days", 30)

    val cleanerMaxPerSync: Preference<Int>
        get() = store.getInt("cleaner_max_per_sync", 20)

    val cleanerTitleMaxLength: Preference<Int>
        get() = store.getInt("cleaner_title_max_length", 160)

    val cleanerDefaultKeywords: Preference<Boolean>
        get() = store.getBoolean("cleaner_default_keywords", true)

    val canSaveArticleExternally: Preference<Boolean>
        get() = store.getBoolean("can_save_article_externally", false)

    val lastRefreshedAt: Preference<Long>
        get() = store.getLong("last_refreshed_at", 0L)

    /**
     * 0.5.51: the time zone the stored quota days were derived in, as `zone id|utc offset`. The
     * quota days only have to be re-derived when this changes, which is what makes a full
     * re-derivation a rare event rather than a nightly one.
     */
    val quotaZone: Preference<String>
        get() = store.getString("quota_zone", "")

    suspend fun touchLastRefreshedAt(at: ZonedDateTime = TimeHelpers.nowUTC()) {
        lastRefreshedAt.set(at.toEpochSecond())
    }
}
