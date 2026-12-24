package com.capyreader.app.ui.articles

import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.transfers.AndroidMarkdownFileWriter
import com.capyreader.app.transfers.MarkdownExportQueue
import com.capyreader.app.transfers.MarkdownExportWorker
import com.capyreader.app.transfers.MarkdownExporter
import com.capyreader.app.transfers.MarkdownFileWriter
import com.capyreader.app.ui.addintent.AddLinkViewModel
import com.capyreader.app.ui.archive.ArchiveViewModel
import com.capyreader.app.ui.articles.audio.AudioPlayerController
import com.capyreader.app.ui.articles.feeds.edit.EditFeedViewModel
import com.capyreader.app.ui.articles.reader.VideoAspectRatios
import com.capyreader.app.ui.articles.reader.VideoPlayerViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.worker
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

internal val articlesModule = module {
    single { ArticleSessionCutoff() }
    single<MarkdownFileWriter> { AndroidMarkdownFileWriter(androidContext()) }
    single { MarkdownExporter(get()) }
    single {
        ArticleMarkdownProvider(
            account = get(),
            database = get(),
            languageDetector = get(),
        )
    }
    single {
        MarkdownExportQueue(
            preferences = get(),
            account = get(),
            documents = get(),
            exporter = get(),
        )
    }
    worker { MarkdownExportWorker(get(), get()) }
    factory {
        AddFeedViewModel(
            account = get(),
            feedRelevanceScorer = get(),
        )
    }
    factory {
        AddLinkViewModel(
            account = get(),
        )
    }
    single {
        VideoAspectRatios(
            context = get()
        )
    }
    single {
        AudioPlayerController(
            context = get()
        )
    }
    viewModel {
        val appPreferences = get<AppPreferences>()


        ArticleScreenViewModel(
            account = get(),
            appPreferences = appPreferences,
            notificationHelper = get(),
            application = get(),
            articleCutoff = get(),
            externalNewsSearch = get(),
            feedRelevanceScorer = get(),
            breakingNews = get(),
            thumbnailPrefetch = get(),
            translationRecords = get(),
            translationEngines = get(),
            titleQueue = get(),
        )
    }
    viewModel {
        ArchiveViewModel(
            account = get(),
            appPreferences = get(),
            translationRecords = get(),
        )
    }
    viewModel {
        // 0.5.37: opening an article asks for a pass over the headlines too (see ArticleViewModel).
        val titleQueue = get<com.capyreader.app.refresher.TitleTranslationQueue>()

        ArticleViewModel(
            account = get(),
            appPreferences = get(),
            application = get(),
            notificationHelper = get(),
            articleCutoff = get(),
            aiKeyStore = get(),
            languageDetector = get(),
            translationEngines = get(),
            translationBudget = get(),
            translationRecords = get(),
            requestTitlePass = { titleQueue.afterRefresh() },
        )
    }
    viewModel {
        VideoPlayerViewModel(
            application = get(),
        )
    }
    viewModel {
        EditFeedViewModel(
            account = get(),
        )
    }
    viewModel {
        EditFolderViewModel(
            account = get(),
            appPreferences = get(),
        )
    }
}
