package com.capyreader.app

import android.content.Context
import android.webkit.WebSettings
import com.capyreader.app.common.AndroidDatabaseProvider
import com.capyreader.app.common.AndroidClientCertManager
import com.capyreader.app.common.AppFaviconPolicy
import com.capyreader.app.common.isOnWifi
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.ai.AiKeyStore
import com.capyreader.app.common.SharedPreferenceStoreProvider
import com.capyreader.app.translation.LanguageDetector
import com.jocmp.capy.news.BreakingNews
import com.jocmp.capy.news.ExternalNewsSearch
import com.jocmp.capy.news.HeadlineTranslator
import com.capyreader.app.translation.ExternalTranslator
import com.capyreader.app.translation.GoogleGtxEngine
import com.capyreader.app.translation.OkHttpGoogleTransport
import com.capyreader.app.translation.PreferencesTranslationBudget
import com.capyreader.app.translation.TranslationCoordinator
import com.capyreader.app.translation.TranslateIntentFallback
import com.capyreader.app.translation.MlKitTranslationEngine
import com.capyreader.app.translation.TranslationEngines
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.refresher.RefreshScheduler
import com.capyreader.app.refresher.TitleTranslationQueue
import com.capyreader.app.translation.TitlePassRunner
import com.capyreader.app.translation.TitleTranslationWorker
import com.jocmp.capy.Account
import com.jocmp.capy.AccountManager
import com.jocmp.capy.ClientCertManager
import com.jocmp.capy.DatabaseProvider
import com.jocmp.capy.PreferenceStoreProvider
import com.jocmp.capy.accounts.httpClientBuilder
import com.jocmp.capy.channels.FeedRelevanceScorer
import com.jocmp.capy.translation.ArticleTranslator
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationEngine
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.worker
import org.koin.dsl.module
import java.util.Locale

internal val common = module {
    single<OkHttpClient> {
        httpClientBuilder(cachePath = androidContext().cacheDir.toURI()).build()
    }
    single<PreferenceStoreProvider> { SharedPreferenceStoreProvider(get()) }
    single { AndroidDatabaseProvider(context = get()) }
    single<DatabaseProvider> { get<AndroidDatabaseProvider>() }
    single<ClientCertManager> { AndroidClientCertManager(context = get()) }
    single {
        val userAgent = lazy { WebSettings.getDefaultUserAgent(androidContext()) }
        AccountManager(
            rootFolder = androidContext().filesDir.toURI(),
            databaseProvider = get(),
            cacheDirectory = androidContext().cacheDir.toURI(),
            preferenceStoreProvider = get(),
            faviconPolicy = AppFaviconPolicy(get()),
            clientCertManager = get(),
            userAgent = { userAgent.value },
            acceptLanguage = Locale.getDefault().toAcceptLanguageTag(),
            junkKeywords = androidContext()
                .resources
                .getStringArray(R.array.article_junk_keywords)
                .toList(),
        )
    }
    single { AppPreferences(get()) }
    single { AiKeyStore(get()) }
    single<AiKeyStorage> { get<AiKeyStore>() }
    single { LlmClient(client = get(), apiKey = { get<AiKeyStore>().read() }) }
    single<TranslationBudget> { PreferencesTranslationBudget(get()) }
    single<TranslationEngine> {
        val appPreferences: AppPreferences = get()

        ArticleTranslator(
            database = get<Account>().database,
            llmClient = get(),
            budget = get(),
            configProvider = {
                LlmConfig(
                    endpoint = appPreferences.aiEndpoint.get(),
                    model = appPreferences.aiModel.get(),
                )
            },
        )
    }
    single {
        val appPreferences: AppPreferences = get()

        FeedRelevanceScorer(
            llmClient = get(),
            configProvider = {
                LlmConfig(
                    endpoint = appPreferences.aiEndpoint.get(),
                    model = appPreferences.aiModel.get(),
                )
            },
            hasKey = { get<AiKeyStore>().hasKey },
        )
    }
    single { LanguageDetector(androidContext()) }
    single { ExternalNewsSearch(client = get()) }
    single { BreakingNews(client = get()) }
    single {
        HeadlineTranslator(
            client = get(),
            budget = get(),
            detectLanguage = { text -> get<LanguageDetector>().detect(text) },
            hasKey = { get<AiKeyStore>().hasKey },
        )
    }
    // Personal build only: the second engine. Both are named explicitly, so nothing has to
    // resolve an ambiguous `TranslationEngine` and a build without ML Kit keeps one engine.
    single {
        MlKitTranslationEngine(
            database = get<Account>().database,
            languageDetector = get(),
        )
    }
    // The owner's main online engine. No key to read, no model to download: the endpoint takes
    // the text and the browser user agent and nothing else.
    single {
        GoogleGtxEngine(
            database = get<Account>().database,
            transport = OkHttpGoogleTransport(get()),
            budget = get(),
        )
    }
    single {
        TranslationEngines(
            engines = listOf(
                get<GoogleGtxEngine>(),
                get<TranslationEngine>(),
                get<MlKitTranslationEngine>(),
            ),
        )
    }
    // 3B: one door every article translation goes through — the picked engine, the other online
    // engine, the on-device one, then the original. One instance for the app, so a refusal is
    // remembered for the whole session instead of being retried on every open.
    single { TranslationCoordinator(get()) }
    single<ExternalTranslator> { TranslateIntentFallback(androidContext()) }
    // 0.5.39: one pass over the headlines, shared by the worker and the "translate now" button.
    single {
        val context: Context = androidContext()

        TitlePassRunner(
            appPreferences = get(),
            account = get(),
            engines = get(),
            aiKeyStore = get(),
            languageDetector = get(),
            isOnWifi = { context.isOnWifi() },
        )
    }
    // 0.5.39: the worker is registered with Koin as every other worker of the app is. WorkManager
    // here is built by Koin (the default initializer is removed from the manifest), so a worker
    // its factory cannot name falls through to reflection alone; naming it removes the doubt.
    worker { TitleTranslationWorker(get(), get()) }
    single { RefreshScheduler(get(), get()) }
    // P7: one rule for every refresh path — planned, manual, "important news".
    single {
        val context: Context = androidContext()

        TitleTranslationQueue(
            appPreferences = get(),
            engines = get(),
            aiKeyStore = get(),
            isOnWifi = { context.isOnWifi() },
            enqueue = { TitleTranslationWorker.enqueue(context) },
        )
    }
}

private fun Locale.toAcceptLanguageTag(): String {
    val primary = toLanguageTag()
    val language = language
    return if (primary != language) {
        "$primary,$language;q=0.9"
    } else {
        primary
    }
}
