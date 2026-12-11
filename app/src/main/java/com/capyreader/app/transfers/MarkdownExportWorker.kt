package com.capyreader.app.transfers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.capyreader.app.R
import com.capyreader.app.common.notificationManager
import com.jocmp.capy.logging.CapyLog
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Drains the Markdown queue (M3) outside the screen: after "Save to folder" and after the folder
 * was picked again. The queue lives in the preferences, so a revoked permission is not data loss —
 * the worker fails, the queue stays, the next run finishes the job.
 */
class MarkdownExportWorker(
    context: Context,
    parameters: WorkerParameters
) : CoroutineWorker(context, parameters), KoinComponent {
    private val queue by inject<MarkdownExportQueue>()

    override suspend fun doWork(): Result {
        val outcome = try {
            queue.exportPending()
        } catch (e: Exception) {
            CapyLog.error("markdown_export_worker", e)
            return Result.failure()
        }

        if (outcome.missingFolder || outcome.permissionLost) {
            return Result.failure()
        }

        notify(outcome)

        return Result.success()
    }

    private fun notify(outcome: MarkdownExportOutcome) {
        if (outcome.total == 0) {
            return
        }

        val manager: NotificationManager = applicationContext.notificationManager

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                applicationContext.getString(R.string.article_save_to_folder),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )

        val message = applicationContext.resources.getQuantityString(
            R.plurals.markdown_saved_count,
            outcome.written,
            outcome.written,
            outcome.total,
        )

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(applicationContext.getString(R.string.article_save_to_folder))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setSmallIcon(R.drawable.mynews_small)
            .setAutoCancel(true)
            .build()

        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        private const val WORK_NAME = "markdown_export"

        private const val CHANNEL_ID = "markdown_export"

        private const val NOTIFICATION_ID = 6_170_200

        fun performAsync(context: Context) {
            val request = OneTimeWorkRequestBuilder<MarkdownExportWorker>().build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
