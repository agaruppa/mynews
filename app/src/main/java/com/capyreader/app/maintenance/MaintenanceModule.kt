package com.capyreader.app.maintenance

import android.content.Context
import coil3.SingletonImageLoader
import com.capyreader.app.common.AndroidDatabaseProvider
import com.jocmp.capy.Account
import com.jocmp.capy.logging.CapyLog
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.worker
import org.koin.dsl.module
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Wiring for the storage maintenance of M9. Everything that needs the account is resolved lazily:
 * the module is loaded before an account exists, and a maintenance run only happens after.
 */
val maintenanceModule = module {
    single<MaintenancePreferences> { AppMaintenancePreferences(get()) }
    single { MaintenanceScheduler(context = androidContext()) }
    worker { MaintenanceWorker(get(), get()) }

    single {
        val context = androidContext()

        MaintenanceRun(
            preferences = get(),
            storageUsage = { readStorageUsage(context = context) { get() } },
            clearImages = { clearImageCache(context) },
            deleteOldTranslations = { before ->
                get<Account>().deleteOldTranslations(before = before)
            },
            deleteOldArticles = { beforeSeconds ->
                get<Account>().deleteOldReadArticles(before = toDateTime(beforeSeconds))
            },
            deleteOldestReadArticles = { beforeSeconds, batchSize ->
                get<Account>().deleteOldestReadArticles(
                    before = toDateTime(beforeSeconds),
                    batchSize = batchSize,
                )
            },
            pragmaOptimize = {
                get<AndroidDatabaseProvider>().optimize(accountID = get<Account>().id)
            },
            vacuum = {
                get<AndroidDatabaseProvider>().vacuum(accountID = get<Account>().id)
            },
        )
    }
}

private suspend fun readStorageUsage(
    context: Context,
    account: () -> Account,
): StorageUsage {
    val currentAccount = account()
    val databaseFile = context.getDatabasePath("articles_${currentAccount.id}")

    val locations = StorageLocations(
        databaseFiles = listOf(
            databaseFile,
            File("${databaseFile.path}-wal"),
            File("${databaseFile.path}-shm"),
        ),
        imagesDirectory = imageCacheDirectory(context),
        httpCacheDirectory = context.cacheDir,
        otherCacheDirectory = context.cacheDir,
    )

    return StorageUsageReader(
        locations = locations,
        articlesCount = { currentAccount.articleCount() },
        translationBytes = { currentAccount.translationBytes() },
    ).read()
}

/** Coil builds its disk cache lazily; its real directory is the only reliable source for the size. */
private fun imageCacheDirectory(context: Context): File? {
    val diskCache = SingletonImageLoader.get(context).diskCache ?: return null

    return diskCache.directory.toFile()
}

/**
 * Coil 3.6.3 gives no way to walk the disk cache: `DiskCache` has `openSnapshot(key)` and
 * `remove(key)` but no key iteration, so the documented fallback applies — clear it whole.
 */
private fun clearImageCache(context: Context) {
    val diskCache = SingletonImageLoader.get(context).diskCache

    if (diskCache == null) {
        return
    }

    diskCache.clear()
    CapyLog.info("maintenance_coil_clear")
}

private fun toDateTime(epochSeconds: Long): ZonedDateTime =
    Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault())
