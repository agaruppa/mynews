package com.capyreader.app.ui.settings.panels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capyreader.app.maintenance.MaintenanceRun
import com.capyreader.app.maintenance.StorageUsage
import com.capyreader.app.preferences.AppPreferences
import com.jocmp.capy.common.launchIO
import com.jocmp.capy.common.withUIContext

/**
 * Backs the "Maintenance" panel: the numbers the storage limit applies to, the two knobs, and the
 * two actions. "Clear now" runs a forced pass (which may VACUUM), "Compact database" only rewrites
 * the file. No dialogs: both are one tap.
 */
class MaintenanceSettingsViewModel(
    private val appPreferences: AppPreferences,
    private val maintenanceRun: MaintenanceRun,
) : ViewModel() {
    var usage by mutableStateOf(StorageUsage())
        private set

    var storageLimitMB by mutableStateOf(appPreferences.storageLimitMB.get().toString())
        private set

    var articleRetentionDays by mutableStateOf(appPreferences.articleRetentionDays.get().toString())
        private set

    var lastRunAt by mutableStateOf(appPreferences.maintenanceLastRunAt.get())
        private set

    var lastFreedBytes by mutableStateOf(appPreferences.maintenanceLastFreedBytes.get())
        private set

    var freedNow by mutableStateOf<Long?>(null)
        private set

    var isRunning by mutableStateOf(false)
        private set

    fun refresh() {
        viewModelScope.launchIO {
            val current = maintenanceRun.usage()

            withUIContext {
                usage = current
                lastRunAt = appPreferences.maintenanceLastRunAt.get()
                lastFreedBytes = appPreferences.maintenanceLastFreedBytes.get()
            }
        }
    }

    fun onStorageLimitChange(value: String) {
        val digits = value.filter { it.isDigit() }.take(MAX_DIGITS)

        storageLimitMB = digits
        digits.toIntOrNull()?.let { appPreferences.storageLimitMB.set(it) }
    }

    fun onRetentionChange(value: String) {
        val digits = value.filter { it.isDigit() }.take(MAX_DIGITS)

        articleRetentionDays = digits

        val days = digits.toIntOrNull() ?: return

        if (days in 1 until MIN_RETENTION_DAYS) {
            return
        }

        appPreferences.articleRetentionDays.set(days)
    }

    fun clearNow() {
        run { maintenanceRun.run(force = true) }
    }

    fun compact() {
        run { maintenanceRun.compact() }
    }

    private fun run(action: suspend () -> Unit) {
        if (isRunning) {
            return
        }

        isRunning = true
        freedNow = null

        viewModelScope.launchIO {
            action()
            val current = maintenanceRun.usage()

            withUIContext {
                usage = current
                isRunning = false
                lastRunAt = appPreferences.maintenanceLastRunAt.get()
                lastFreedBytes = appPreferences.maintenanceLastFreedBytes.get()
                freedNow = lastFreedBytes
            }
        }
    }

    companion object {
        const val MIN_RETENTION_DAYS = 7
        private const val MAX_DIGITS = 6
    }
}
