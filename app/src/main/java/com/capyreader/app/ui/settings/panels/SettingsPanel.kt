package com.capyreader.app.ui.settings.panels

import android.os.Parcelable
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.ui.graphics.vector.ImageVector
import com.capyreader.app.R
import kotlinx.parcelize.Parcelize

sealed class SettingsPanel(@StringRes val title: Int) {
    abstract fun icon(): ImageVector

    @Parcelize
    data object Account : SettingsPanel(title = R.string.settings_account_title), Parcelable {
        override fun icon() = Icons.Rounded.AccountCircle
    }

    @Parcelize
    data object Backup : SettingsPanel(title = R.string.settings_panel_backup_title), Parcelable {
        override fun icon() = Icons.Rounded.Backup
    }

    @Parcelize
    data object Language : SettingsPanel(title = R.string.settings_panel_language_title), Parcelable {
        override fun icon() = Icons.Rounded.Language
    }

    /**
     * 0.5.58: Settings → «Очистка статей», next to Language and Backup. What the clean-up of the
     * opened article may take out; nothing here starts a pass over the feeds.
     */
    @Parcelize
    data object Cleanup : SettingsPanel(title = R.string.settings_panel_cleanup_title), Parcelable {
        override fun icon() = Icons.Rounded.CleaningServices
    }

    @Parcelize
    data object ArticleList : SettingsPanel(title = R.string.settings_article_list_title),
        Parcelable {
        override fun icon() = Icons.AutoMirrored.Rounded.ViewList
    }

    @Parcelize
    data object Reader : SettingsPanel(title = R.string.settings_reader_title), Parcelable {
        override fun icon() = Icons.AutoMirrored.Rounded.Article
    }

    @Parcelize
    data object Ai : SettingsPanel(title = R.string.settings_ai_title), Parcelable {
        override fun icon() = Icons.Rounded.Translate
    }

    @Parcelize
    data object Display : SettingsPanel(title = R.string.settings_panel_display_title), Parcelable {
        override fun icon() = Icons.Rounded.Palette
    }

    @Parcelize
    data object Notifications : SettingsPanel(title = R.string.settings_panel_notifications_title), Parcelable {
        override fun icon() = Icons.Rounded.Notifications
    }

    @Parcelize
    data object Maintenance : SettingsPanel(title = R.string.settings_maintenance_title), Parcelable {
        override fun icon() = Icons.Rounded.Refresh
    }

    @Parcelize
    data object Advanced : SettingsPanel(title = R.string.settings_section_advanced), Parcelable {
        override fun icon() = Icons.Rounded.Build
    }

    @Parcelize
    data object Folders : SettingsPanel(title = R.string.settings_folders_title), Parcelable {
        override fun icon() = Icons.Rounded.Folder
    }

    @Parcelize
    data object About : SettingsPanel(title = R.string.settings_about_title), Parcelable {
        override fun icon() = Icons.Rounded.Info
    }

    companion object {
        val items: List<SettingsPanel>
            get() = listOf(
                Account,
                Backup,
                Language,
                Cleanup,
                ArticleList,
                Reader,
                Ai,
                Display,
                Notifications,
                Maintenance,
                Advanced,
                About,
            )
    }
}
