package com.capyreader.app.ui.articles.list

import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.capyreader.app.R
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.ui.articles.FeedActionMenuItems
import com.capyreader.app.ui.articles.RemoveFeedDialog
import com.capyreader.app.ui.articles.feeds.LocalFeedActions
import com.capyreader.app.ui.articles.feeds.edit.EditFeedDialog
import com.capyreader.app.ui.components.localSnackbarDisplay
import com.jocmp.capy.Feed
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.common.launchUI
import org.koin.compose.koinInject

@Composable
fun FeedActionMenu(
    onDismissMenuRequest: () -> Unit,
    feed: Feed,
    expanded: Boolean,
    onMarkAllRead: () -> Unit = {},
    showMarkAllRead: Boolean = true,
    source: Source = Source.LOCAL,
) {
    val actions = LocalFeedActions.current
    val appPreferences: AppPreferences = koinInject()
    val scope = rememberCoroutineScope()
    // 0.5.36: "не переводить этот канал" — the feed's id lives in the set the three translation
    // passes read, so the menu writes exactly what they read.
    var translationDisabled by remember(feed.id) {
        mutableStateOf(feed.id in appPreferences.translationDisabledFeeds.get())
    }
    val removeErrorMessage = stringResource(R.string.feed_action_unsubscribe_error)
    val showSnackbar = localSnackbarDisplay()

    val (isEditDialogOpen, setEditDialogOpen) = rememberSaveable { mutableStateOf(false) }
    val (isRemoveDialogOpen, setRemoveDialogOpen) = remember { mutableStateOf(false) }

    fun onToggleOpenInBrowser() {
        onDismissMenuRequest()
        scope.launchUI {
            actions.updateOpenInBrowser(feed.id, !feed.openArticlesInBrowser)
        }
    }

    fun onToggleUnreadBadge() {
        onDismissMenuRequest()
        scope.launchUI {
            actions.toggleUnreadBadge(feed.id, !feed.showUnreadBadge)
        }
    }

    fun onToggleTranslation() {
        onDismissMenuRequest()

        val disabled = !translationDisabled
        val feeds = appPreferences.translationDisabledFeeds.get().toMutableSet()

        if (disabled) feeds.add(feed.id) else feeds.remove(feed.id)

        appPreferences.translationDisabledFeeds.set(feeds)
        translationDisabled = disabled
    }

    fun onReloadIcon() {
        onDismissMenuRequest()
        scope.launchUI {
            actions.reloadIcon(feed.id)
        }
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissMenuRequest,
    ) {
        FeedActionMenuItems(
            feed = feed,
            onEdit = { setEditDialogOpen(true) },
            onReloadIcon = { onReloadIcon() },
            onRemoveRequest = { setRemoveDialogOpen(true) },
            onMenuClose = onDismissMenuRequest,
            onToggleOpenInBrowser = {
                onToggleOpenInBrowser()
            },
            onToggleUnreadBadge = {
                onToggleUnreadBadge()
            },
            onMarkAllRead = onMarkAllRead,
            showMarkAllRead = showMarkAllRead,
            showReloadIcon = source == Source.LOCAL,
            translationDisabled = translationDisabled,
            onToggleTranslation = { onToggleTranslation() },
        )
    }

    if (isRemoveDialogOpen) {
        RemoveFeedDialog(
            feed = feed,
            onConfirm = {
                setRemoveDialogOpen(false)
                actions.removeFeed(feed.id) { result ->
                    if (result.isFailure) {
                        showSnackbar(removeErrorMessage)
                    }
                }
            },
            onDismissRequest = { setRemoveDialogOpen(false) }
        )
    }

    if (isEditDialogOpen) {
        EditFeedDialog(
            feed = feed,
            onDismiss = {
                setEditDialogOpen(false)
            },
        )
    }
}
