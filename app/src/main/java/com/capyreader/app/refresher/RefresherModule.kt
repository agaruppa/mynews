package com.capyreader.app.refresher

import android.content.Context
import coil3.SingletonImageLoader
import com.capyreader.app.common.isOnWifi
import com.capyreader.app.preferences.AppPreferences
import org.koin.androidx.workmanager.dsl.worker
import org.koin.dsl.module

val refresherModule = module {
    single { FeedRefresher(account = get(), get(), get(), get(), get()) }
    single {
        BreakingNewsRefresher(
            appPreferences = get(),
            breakingNews = get(),
            translator = get(),
            aiKeyStore = get(),
            titlePass = get(),
        )
    }
    single { BreakingNewsScheduler(get(), get()) }
    single<ThumbnailPrefetch> {
        val context: Context = get()

        ThumbnailPrefetcher(
            source = AccountThumbnailSource(account = get()),
            cache = CoilThumbnailCache(
                context = context,
                imageLoader = SingletonImageLoader.get(context),
            ),
            canPrefetch = {
                val wifiOnly = get<AppPreferences>().refreshOnWiFiOnly.get()

                !wifiOnly || context.isOnWifi()
            },
        )
    }
    worker { RefreshFeedsWorker(get(), get()) }
    worker { BackgroundTranslationWorker(get(), get()) }
    worker { BreakingNewsWorker(get(), get()) }
}
