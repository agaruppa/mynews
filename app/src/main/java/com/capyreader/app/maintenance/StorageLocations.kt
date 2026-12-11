package com.capyreader.app.maintenance

import java.io.File

/**
 * Where the app keeps its bytes. Plain [File]s so the reader can be tested without an Android
 * context.
 */
data class StorageLocations(
    /** The SQLite database plus its `-wal` and `-shm` siblings. */
    val databaseFiles: List<File> = emptyList(),
    /** Coil's disk cache. */
    val imagesDirectory: File? = null,
    /** `http_cache_*` files inside the cache dir. */
    val httpCacheDirectory: File? = null,
    /** Everything else inside the cache dir (audio downloads and friends). */
    val otherCacheDirectory: File? = null,
)
