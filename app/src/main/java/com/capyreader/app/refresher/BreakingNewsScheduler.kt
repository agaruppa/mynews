package com.capyreader.app.refresher

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.capyreader.app.preferences.AppPreferences
import com.jocmp.capy.logging.CapyLog
import java.util.concurrent.TimeUnit

class BreakingNewsScheduler(
    private val context: Context,
    private val appPreferences: AppPreferences,
) {
    fun initialize() {
        if (!appPreferences.breakingNewsEnabled.get()) {
            cancel()
            return
        }

        schedule(ExistingPeriodicWorkPolicy.KEEP)
    }

    fun update(enabled: Boolean) {
        if (enabled == appPreferences.breakingNewsEnabled.get()) {
            return
        }

        appPreferences.breakingNewsEnabled.set(enabled)

        if (enabled) {
            schedule(ExistingPeriodicWorkPolicy.UPDATE)
        } else {
            CapyLog.info("breaking_news_cancel")
            cancel()
        }
    }

    fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    private fun schedule(policy: ExistingPeriodicWorkPolicy) {
        if (!appPreferences.breakingNewsEnabled.get()) {
            cancel()
            return
        }

        val request = PeriodicWorkRequestBuilder<BreakingNewsWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        CapyLog.info("breaking_news_schedule", mapOf("policy" to policy.name))

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, policy, request)
    }

    companion object {
        const val WORK_NAME = "breaking_news"

        private const val INTERVAL_MINUTES = 15L
    }
}
