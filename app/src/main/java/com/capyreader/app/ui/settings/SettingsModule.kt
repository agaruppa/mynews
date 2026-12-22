package com.capyreader.app.ui.settings

import com.capyreader.app.transfers.OPMLImportWorker
import com.capyreader.app.ui.settings.panels.AccountSettingsViewModel
import com.capyreader.app.ui.settings.panels.AiSettingsViewModel
import com.capyreader.app.ui.settings.panels.DisplaySettingsViewModel
import com.capyreader.app.ui.settings.panels.GeneralSettingsViewModel
import com.capyreader.app.ui.settings.panels.FoldersSettingsViewModel
import com.capyreader.app.ui.settings.panels.GesturesSettingsViewModel
import com.capyreader.app.ui.settings.panels.MaintenanceSettingsViewModel
import com.capyreader.app.ui.settings.panels.SettingsViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.androidx.workmanager.dsl.worker
import org.koin.dsl.module

val settingsModule = module {
    viewModel {
        GeneralSettingsViewModel(
            refreshScheduler = get(),
            breakingNewsScheduler = get(),
            account = get(),
            appPreferences = get()
        )
    }
    viewModel {
        AccountSettingsViewModel(
            account = get(),
            accountManager = get(),
            appPreferences = get(),
            application = get()
        )
    }
    viewModel {
        DisplaySettingsViewModel(
            account = get(),
            appPreferences = get(),
        )
    }
    viewModel {
        GesturesSettingsViewModel(
            appPreferences = get(),
        )
    }
    viewModel {
        FoldersSettingsViewModel(
            account = get(),
        )
    }
    viewModel {
        AiSettingsViewModel(
            appPreferences = get(),
            aiKeyStorage = get(),
            llmClient = get(),
            budget = get(),
            translationEngines = get(),
            titlePassRunner = get(),
            translationRecords = get(),
        )
    }
    viewModel {
        MaintenanceSettingsViewModel(
            appPreferences = get(),
            maintenanceRun = get(),
        )
    }
    viewModel {
       SettingsViewModel(
           account = get(),
       )
    }
    worker { OPMLImportWorker(get(), get()) }
}
