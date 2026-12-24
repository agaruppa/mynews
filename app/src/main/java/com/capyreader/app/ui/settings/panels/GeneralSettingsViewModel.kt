package com.capyreader.app.ui.settings.panels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capyreader.app.preferences.AfterReadAllBehavior
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.refresher.BreakingNewsScheduler
import com.capyreader.app.refresher.RefreshInterval
import com.capyreader.app.refresher.RefreshScheduler
import com.capyreader.app.ui.articles.MarkReadPosition
import com.jocmp.capy.Account
import com.jocmp.capy.Feed
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.accounts.AutoDelete
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.preferences.getAndSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.capyreader.app.ui.articles.MarkReadOnOpen

class GeneralSettingsViewModel(
    private val refreshScheduler: RefreshScheduler,
    private val breakingNewsScheduler: BreakingNewsScheduler,
    val account: Account,
    private val appPreferences: AppPreferences
) : ViewModel() {
    val source = account.source

    var refreshInterval by mutableStateOf(refreshScheduler.refreshInterval)
        private set

    var autoDelete by mutableStateOf(account.preferences.autoDelete.get())
        private set

    var canOpenLinksInternally by mutableStateOf(appPreferences.openLinksInternally.get())
        private set

    var sortOrders by mutableStateOf(
        ArticleStatus.entries.associateWith { status ->
            appPreferences.articleListOptions.getSortOrder(status).get()
        }
    )
        private set

    var confirmMarkAllRead by mutableStateOf(appPreferences.articleListOptions.confirmMarkAllRead.get())
        private set

    var afterReadAll by mutableStateOf(appPreferences.articleListOptions.afterReadAllBehavior.get())
        private set

    var markReadButtonPosition by mutableStateOf(appPreferences.articleListOptions.markReadButtonPosition.get())
        private set

    var enableStickyFullContent by mutableStateOf(appPreferences.enableStickyFullContent.get())
        private set

    var markReadOnScroll by mutableStateOf(appPreferences.articleListOptions.markReadOnScroll.get())
        private set

    var markReadOnOpen by mutableStateOf(appPreferences.articleListOptions.markReadOnOpen.get())
        private set

    var refreshOnWiFiOnly by mutableStateOf(appPreferences.refreshOnWiFiOnly.get())
        private set

    fun updateRefreshOnWiFiOnly(enabled: Boolean) {
        appPreferences.refreshOnWiFiOnly.set(enabled)
        refreshOnWiFiOnly = enabled
    }

    /** 0.5.36: refresh the feeds when the app is opened. Off by default. */
    var refreshOnOpen by mutableStateOf(appPreferences.refreshOnOpen.get())
        private set

    fun updateRefreshOnOpen(enabled: Boolean) {
        appPreferences.refreshOnOpen.set(enabled)
        refreshOnOpen = enabled
    }

    var breakingNewsEnabled by mutableStateOf(appPreferences.breakingNewsEnabled.get())
        private set

    fun updateBreakingNewsEnabled(enabled: Boolean) {
        breakingNewsScheduler.update(enabled)
        breakingNewsEnabled = enabled
    }

    /** P15: the feeds the pinned strip reads, by feed URL; the five built-in ones by default. */
    var breakingNewsSources by mutableStateOf(appPreferences.breakingNewsSources.get())
        private set

    /** P15: how many headlines the strip keeps; three by default. */
    var breakingNewsLimit by mutableStateOf(appPreferences.breakingNewsLimit.get())
        private set

    /** P15: the owner's own subscriptions, offered next to the built-in feeds of the strip. */
    val feeds: Flow<List<Feed>> = account.allFeeds

    fun updateBreakingNewsSource(url: String, selected: Boolean) {
        val sources = breakingNewsSources.toMutableSet()

        if (selected) {
            sources.add(url)
        } else {
            sources.remove(url)
        }

        appPreferences.breakingNewsSources.set(sources)
        breakingNewsSources = sources
    }

    fun updateBreakingNewsLimit(limit: Int) {
        appPreferences.breakingNewsLimit.set(limit)
        breakingNewsLimit = limit
    }

    val filterKeywords = account
        .preferences
        .filterKeywords
        .stateIn(viewModelScope)

    var cleanerEnabled by mutableStateOf(account.preferences.cleanerEnabled.get())
        private set

    var cleanerDefaultKeywords by mutableStateOf(account.preferences.cleanerDefaultKeywords.get())
        private set

    var cleanerMaxAgeDays by mutableStateOf(account.preferences.cleanerMaxAgeDays.get())
        private set

    var cleanerMaxPerSync by mutableStateOf(account.preferences.cleanerMaxPerSync.get())
        private set

    var cleanerTitleMaxLength by mutableStateOf(account.preferences.cleanerTitleMaxLength.get())
        private set

    fun updateCleanerEnabled(enabled: Boolean) {
        account.preferences.cleanerEnabled.set(enabled)
        cleanerEnabled = enabled
    }

    fun updateCleanerDefaultKeywords(enabled: Boolean) {
        account.preferences.cleanerDefaultKeywords.set(enabled)
        cleanerDefaultKeywords = enabled
    }

    fun updateCleanerMaxAgeDays(days: Int) {
        account.preferences.cleanerMaxAgeDays.set(days)
        cleanerMaxAgeDays = days
    }

    fun updateCleanerMaxPerSync(max: Int) {
        account.preferences.cleanerMaxPerSync.set(max)
        cleanerMaxPerSync = max
    }

    fun updateCleanerTitleMaxLength(length: Int) {
        account.preferences.cleanerTitleMaxLength.set(length)
        cleanerTitleMaxLength = length
    }

    fun updateRefreshInterval(interval: RefreshInterval) {
        refreshScheduler.update(interval)

        this.refreshInterval = interval
    }

    fun updateSortOrder(status: ArticleStatus, sort: SortOrder) {
        appPreferences.articleListOptions.getSortOrder(status).set(sort)

        this.sortOrders += status to sort
    }

    fun updateAutoDelete(autoDelete: AutoDelete) {
        account.preferences.autoDelete.set(autoDelete)

        this.autoDelete = autoDelete
    }

    fun updateOpenLinksInternally(openLinksInternally: Boolean) {
        appPreferences.openLinksInternally.set(openLinksInternally)

        this.canOpenLinksInternally = openLinksInternally
    }

    fun updateConfirmMarkAllRead(confirm: Boolean) {
        appPreferences.articleListOptions.confirmMarkAllRead.set(confirm)

        confirmMarkAllRead = confirm
    }

    fun updateAfterReadAll(behavior: AfterReadAllBehavior) {
        appPreferences.articleListOptions.afterReadAllBehavior.set(behavior)

        afterReadAll = behavior
    }

    fun updateMarkReadButtonPosition(position: MarkReadPosition) {
        appPreferences.articleListOptions.markReadButtonPosition.set(position)

        markReadButtonPosition = position
    }

    fun updateMarkReadOnScroll(enabled: Boolean) {
        appPreferences.articleListOptions.markReadOnScroll.set(enabled)

        markReadOnScroll = enabled
    }

    fun updateMarkReadOnOpen(mode: MarkReadOnOpen) {
        appPreferences.articleListOptions.markReadOnOpen.set(mode)

        markReadOnOpen = mode
    }

    fun updateStickyFullContent(enable: Boolean) {
        appPreferences.enableStickyFullContent.set(enable)

        enableStickyFullContent = enable

        if (!enable) {
            viewModelScope.launch(Dispatchers.IO) {
                account.clearStickyFullContent()
            }
        }
    }

    fun clearAllArticles() {
        viewModelScope.launch {
            account.clearAllArticles()
        }
    }

    fun addFilterKeyword(keyword: String) {
        account.preferences.filterKeywords.getAndSet { list ->
            list.toMutableSet().apply { add(keyword) }
        }
    }

    fun removeFilterKeyword(keyword: String) {
        account.preferences.filterKeywords.getAndSet { list ->
            list.toMutableSet().apply { remove(keyword) }
        }
    }

}
