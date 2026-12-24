package com.capyreader.app.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.capyreader.app.BuildConfig
import com.capyreader.app.ai.AiKeyStorage
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Collects the settings and the secrets into a [BackupPayload] and writes one back.
 *
 * What goes in: every value of the default preferences file, minus [EXCLUDED_KEYS], and the AI
 * provider key read out of [AiKeyStorage] (the Android Keystore copy stays on the device and is
 * written again on restore).
 *
 * What does not go in, and why:
 *  * `account_id` — the account (its folder and its article database) is not in the backup, and an
 *    account id pointing at files that are not there makes the app fail on start;
 *  * the caches and the daily counters — they describe this device and this day, not a choice of
 *    the owner;
 *  * the SAF grants (`markdown_export_tree`, `markdown_export_queue`) — a grant does not survive a
 *    reinstall, and a queued article list without the folder is only noise.
 */
class SettingsBackup(
    private val context: Context,
    private val aiKeyStorage: AiKeyStorage,
    private val appVersion: String = BuildConfig.VERSION_NAME,
) {
    private val preferences: SharedPreferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)

    fun exportPayload(now: Instant = Instant.now()): BackupPayload {
        val values = preferences.all
            .filterKeys { it !in EXCLUDED_KEYS }
            .mapNotNull { (key, value) -> value?.let { key to toBackupValue(it) } }
            .toMap()

        val secrets = aiKeyStorage.read()
            ?.takeIf { it.isNotBlank() }
            ?.let { mapOf(SECRET_AI_KEY to it) }
            ?: emptyMap()

        return BackupPayload(
            appVersion = appVersion,
            createdAt = now.truncatedTo(ChronoUnit.SECONDS).toString(),
            preferences = values,
            secrets = secrets,
        )
    }

    /**
     * Writes the payload back: every setting of the backup is stored, every setting that is neither
     * in the backup nor in [EXCLUDED_KEYS] is dropped, so the app ends up in the state the file
     * describes. Committed, not applied — the activity is recreated right after.
     */
    fun restore(payload: BackupPayload) {
        val editor = preferences.edit()

        preferences.all.keys
            .filter { it !in EXCLUDED_KEYS && it !in payload.preferences }
            .forEach { editor.remove(it) }

        payload.preferences
            .filterKeys { it !in EXCLUDED_KEYS }
            .forEach { (key, value) -> write(editor, key, value) }

        editor.commit()

        payload.secrets[SECRET_AI_KEY]?.takeIf { it.isNotBlank() }?.let { aiKeyStorage.save(it) }
    }

    companion object {
        /** The only secret the app keeps outside the preferences file. */
        const val SECRET_AI_KEY = "ai_api_key"

        const val DEFAULT_FILE_PREFIX = "mynews-backup-"

        const val MIN_PASSWORD_LENGTH = 8

        val EXCLUDED_KEYS: Set<String> = setOf(
            // the account and its files are not backed up
            "account_id",
            // caches, reports and counters of this device and this day
            "breaking_news_cache",
            "breaking_news_fetched_at",
            "title_pass_report",
            "title_queue_report",
            "maintenance_last_run_at",
            "maintenance_last_freed_bytes",
            "translation_characters_today",
            "translation_characters_day",
            "translation_requests_today",
            "translation_requests_day",
            "quota_computed_day",
            "translation_model_pending",
            "translation_model_downloaded",
            // a SAF grant does not survive a reinstall
            "markdown_export_tree",
            "markdown_export_queue",
        )

        fun toBackupValue(value: Any): BackupValue = when (value) {
            is Boolean -> BackupValue(BackupValue.BOOLEAN, value.toString())
            is Int -> BackupValue(BackupValue.INT, value.toString())
            is Long -> BackupValue(BackupValue.LONG, value.toString())
            is Float -> BackupValue(BackupValue.FLOAT, value.toString())
            is Set<*> -> BackupValue(
                type = BackupValue.STRING_SET,
                items = value.filterNotNull().map { it.toString() }.sorted(),
            )

            else -> BackupValue(BackupValue.STRING, value.toString())
        }

        private fun write(editor: SharedPreferences.Editor, key: String, value: BackupValue) {
            when (value.type) {
                BackupValue.BOOLEAN -> value.value.toBooleanStrictOrNull()
                    ?.let { editor.putBoolean(key, it) }

                BackupValue.INT -> value.value.toIntOrNull()?.let { editor.putInt(key, it) }
                BackupValue.LONG -> value.value.toLongOrNull()?.let { editor.putLong(key, it) }
                BackupValue.FLOAT -> value.value.toFloatOrNull()?.let { editor.putFloat(key, it) }
                BackupValue.STRING_SET -> editor.putStringSet(key, value.items.toSet())
                else -> editor.putString(key, value.value)
            }
        }
    }
}
