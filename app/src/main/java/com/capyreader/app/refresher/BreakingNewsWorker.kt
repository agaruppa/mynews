package com.capyreader.app.refresher

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.capyreader.app.preferences.AppPreferences
import com.jocmp.capy.logging.CapyLog
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class BreakingNewsWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    private val appPreferences by inject<AppPreferences>()
    private val refresher by inject<BreakingNewsRefresher>()

    override suspend fun doWork(): Result {
        if (!appPreferences.breakingNewsEnabled.get()) {
            CapyLog.info("breaking_news_worker:disabled")
            return Result.success()
        }

        CapyLog.info("breaking_news_worker:start")

        return try {
            refresher.refresh()
            CapyLog.info("breaking_news_worker:success")
            Result.success()
        } catch (e: Exception) {
            CapyLog.error("breaking_news_worker", e)
            Result.failure()
        }
    }
}
