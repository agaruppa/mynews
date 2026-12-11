package com.capyreader.app.maintenance

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageUsageReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun readsDatabaseWithWALAndSHM() = runTest {
        val database = file("articles_777", bytes = 100)
        val wal = file("articles_777-wal", bytes = 20)
        val shm = file("articles_777-shm", bytes = 5)

        val usage = reader(
            databaseFiles = listOf(database, wal, shm),
        ).read()

        assertEquals(125L, usage.databaseBytes)
        assertEquals(125L, usage.totalBytes)
    }

    @Test
    fun readsNestedImageCache() = runTest {
        val images = folder.newFolder("image_cache")
        write(File(images, "one"), bytes = 10)
        val nested = File(images, "nested").also { it.mkdirs() }
        write(File(nested, "two"), bytes = 15)

        val usage = reader(imagesDirectory = images).read()

        assertEquals(25L, usage.imagesBytes)
    }

    @Test
    fun splitsHTTPCacheFromTheRestOfTheCacheDir() = runTest {
        val cacheDir = folder.newFolder("cache")
        write(File(cacheDir, "http_cache_journal"), bytes = 7)
        write(File(cacheDir, "http_cache_1"), bytes = 3)
        val audio = File(cacheDir, "audio_cache").also { it.mkdirs() }
        write(File(audio, "episode.mp3"), bytes = 40)

        val usage = reader(
            httpCacheDirectory = cacheDir,
            otherCacheDirectory = cacheDir,
        ).read()

        assertEquals(10L, usage.httpCacheBytes)
        assertEquals(40L, usage.otherCacheBytes)
    }

    @Test
    fun missingDirectoriesReadAsZero() = runTest {
        val usage = reader(
            imagesDirectory = File(folder.root, "does-not-exist"),
            httpCacheDirectory = null,
            otherCacheDirectory = null,
        ).read()

        assertEquals(0L, usage.imagesBytes)
        assertEquals(0L, usage.httpCacheBytes)
        assertEquals(0L, usage.otherCacheBytes)
        assertEquals(0L, usage.totalBytes)
    }

    @Test
    fun countsComeFromTheDatabase() = runTest {
        val usage = reader(articlesCount = { 42 }, translationBytes = { 900 }).read()

        assertEquals(42L, usage.articlesCount)
        assertEquals(900L, usage.translationBytes)
    }

    private fun reader(
        databaseFiles: List<File> = emptyList(),
        imagesDirectory: File? = null,
        httpCacheDirectory: File? = null,
        otherCacheDirectory: File? = null,
        articlesCount: suspend () -> Long = { 0 },
        translationBytes: suspend () -> Long = { 0 },
    ) = StorageUsageReader(
        locations = StorageLocations(
            databaseFiles = databaseFiles,
            imagesDirectory = imagesDirectory,
            httpCacheDirectory = httpCacheDirectory,
            otherCacheDirectory = otherCacheDirectory,
        ),
        articlesCount = articlesCount,
        translationBytes = translationBytes,
    )

    private fun file(name: String, bytes: Int): File = File(folder.root, name).also { write(it, bytes) }

    private fun write(file: File, bytes: Int) {
        file.outputStream().use { it.write(ByteArray(bytes)) }
    }
}
