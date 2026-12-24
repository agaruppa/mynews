package com.capyreader.app.maintenance

/** What a maintenance pass did, for the panel and the log. */
data class MaintenanceResult(
    val ran: Boolean = false,
    val imagesCleared: Boolean = false,
    val translationsDeleted: Long = 0,
    val articlesDeleted: Long = 0,
    val trimmedArticles: Long = 0,
    val freedBytes: Long = 0,
    val vacuumed: Boolean = false,
) {
    companion object {
        val Skipped = MaintenanceResult(ran = false)
    }
}
