package com.capyreader.app.maintenance

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jocmp.capy.logging.CapyLog
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

class MaintenanceWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    private val maintenanceRun by inject<MaintenanceRun>()

    override suspend fun doWork(): Result {
        CapyLog.info("maintenance_worker:start")

        return try {
            maintenanceRun.run(force = inputData.getBoolean(MaintenanceScheduler.KEY_FORCE, false))
            Result.success()
        } catch (e: Throwable) {
            CapyLog.error("maintenance_worker", e)
            Result.failure()
        }
    }
}

class MaintenanceScheduler(private val context: Context) {
    fun initialize() {
        val request = PeriodicWorkRequestBuilder<MaintenanceWorker>(
            INTERVAL_HOURS,
            TimeUnit.HOURS,
        )
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    /** The panel's "clear now": one immediate pass that may also VACUUM. */
    fun enqueueNow(force: Boolean = true) {
        val request = OneTimeWorkRequestBuilder<MaintenanceWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(KEY_FORCE to force))
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            if (force) FORCE_WORK_NAME else WORK_NAME + "-now",
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    private val constraints
        get() = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .build()

    companion object {
        const val WORK_NAME = "maintenance"
        const val FORCE_WORK_NAME = "maintenance-force"
        const val INTERVAL_HOURS = 1L
        const val KEY_FORCE = "force"
    }
}
