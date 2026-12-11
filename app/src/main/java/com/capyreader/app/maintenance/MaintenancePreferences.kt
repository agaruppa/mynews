package com.capyreader.app.maintenance

import com.capyreader.app.preferences.AppPreferences

/**
 * The knobs the maintenance run reads. Behind an interface so the run can be tested without
 * SharedPreferences.
 */
interface MaintenancePreferences {
    fun storageLimitBytes(): Long
    fun articleRetentionDays(): Int
    fun lastRunAt(): Long
    fun setLastRunAt(at: Long)
    fun lastFreedBytes(): Long
    fun setLastFreedBytes(bytes: Long)
}

class AppMaintenancePreferences(private val appPreferences: AppPreferences) : MaintenancePreferences {
    override fun storageLimitBytes(): Long = appPreferences.storageLimitMB.get() * MEGABYTE

    override fun articleRetentionDays(): Int = appPreferences.articleRetentionDays.get()

    override fun lastRunAt(): Long = appPreferences.maintenanceLastRunAt.get()

    override fun setLastRunAt(at: Long) = appPreferences.maintenanceLastRunAt.set(at)

    override fun lastFreedBytes(): Long = appPreferences.maintenanceLastFreedBytes.get()

    override fun setLastFreedBytes(bytes: Long) = appPreferences.maintenanceLastFreedBytes.set(bytes)

    companion object {
        const val MEGABYTE = 1024L * 1024L
    }
}
