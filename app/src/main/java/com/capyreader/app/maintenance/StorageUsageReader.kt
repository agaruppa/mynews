package com.capyreader.app.maintenance

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Measures the app's footprint. File sizes come from [File.length], the row counts from the
 * database; nothing here deletes anything.
 */
class StorageUsageReader(
    private val locations: StorageLocations,
    private val articlesCount: suspend () -> Long = { 0 },
    private val translationBytes: suspend () -> Long = { 0 },
) {
    suspend fun read(): StorageUsage = withContext(Dispatchers.IO) {
        val cacheTotal = sizeOf(directory = locations.otherCacheDirectory, recursive = true)
        val httpCache = httpCacheSize()

        StorageUsage(
            databaseBytes = locations.databaseFiles.sumOf { it.length() },
            imagesBytes = sizeOf(directory = locations.imagesDirectory, recursive = true),
            httpCacheBytes = httpCache,
            otherCacheBytes = (cacheTotal - httpCache).coerceAtLeast(0),
            articlesCount = articlesCount(),
            translationBytes = translationBytes(),
        )
    }

    /**
     * OkHttp's disk cache lives directly inside `cacheDir` as `http_cache(.*)` entries (a journal
     * plus one file per key); those are the `http_cache` bytes, everything else in `cacheDir` is
     * "other".
     */
    private fun httpCacheSize(): Long {
        val directory = locations.httpCacheDirectory ?: return 0

        return (directory.listFiles() ?: emptyArray())
            .filter { it.isFile && it.name.startsWith(HTTP_CACHE_PREFIX) }
            .sumOf { it.length() }
    }

    private fun sizeOf(directory: File?, recursive: Boolean): Long {
        if (directory == null || !directory.isDirectory) {
            return 0
        }

        val files = if (recursive) {
            directory.walk().filter { it.isFile }
        } else {
            (directory.listFiles() ?: emptyArray()).asSequence().filter { it.isFile }
        }

        return files.sumOf { it.length() }
    }

    companion object {
        const val HTTP_CACHE_PREFIX = "http_cache"
    }
}
