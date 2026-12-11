package com.capyreader.app.maintenance

/**
 * What My News keeps on the device, in bytes, plus the two numbers that tell the user whether the
 * database is mostly article text or mostly translation cache.
 *
 * [totalBytes] is what the storage limit applies to: the database with its WAL files, the Coil image
 * cache and the OkHttp/audio caches.
 */
data class StorageUsage(
    val databaseBytes: Long = 0,
    val imagesBytes: Long = 0,
    val httpCacheBytes: Long = 0,
    val otherCacheBytes: Long = 0,
    val articlesCount: Long = 0,
    val translationBytes: Long = 0,
) {
    val totalBytes: Long
        get() = databaseBytes + imagesBytes + httpCacheBytes + otherCacheBytes
}
