package com.capyreader.app.ui.articles

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.capyreader.app.common.asState
import com.capyreader.app.preferences.AppPreferences
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.Folder
import org.koin.compose.koinInject

/**
 * The one and only back handler for the article list. It registers a single `BackHandler` and asks
 * [backDecision] what to do, so there is never more than one enabled handler at a time — the old
 * version registered three at once and left the root unhandled, which is what threw the owner out
 * of the app.
 *
 * Search and an open article are handled above this: the search clear runs in `ArticleScreen` and
 * an open detail disables this handler so `NavDisplay` pops it.
 */
@Composable
fun ArticleListBackHandler(
    filter: ArticleFilter,
    onRequestFilter: () -> Unit,
    onRequestFolder: (folder: Folder) -> Unit,
    onExitHint: () -> Unit,
    onExit: () -> Unit,
    appPreferences: AppPreferences = koinInject(),
    closeDrawer: () -> Unit,
    openDrawer: () -> Unit,
    enabled: Boolean,
    isDrawerOpen: Boolean,
) {
    val backAction by appPreferences.articleListOptions.backAction.asState()
    // Reset whenever the owner moves to another filter: the chain starts again from "show the
    // sidebar".
    var drawerShownByBack by rememberSaveable(filter) { mutableStateOf(false) }
    var lastExitPressAt by remember { mutableLongStateOf(0L) }

    if (!enabled) {
        return
    }

    BackHandler {
        when (backDecision(filter, isDrawerOpen, backAction, drawerShownByBack)) {
            BackDecision.CLOSE_DRAWER -> closeDrawer()
            BackDecision.OPEN_DRAWER -> {
                drawerShownByBack = true
                openDrawer()
            }
            BackDecision.NAVIGATE_TO_PARENT -> when (filter) {
                is ArticleFilter.Feeds -> {
                    val folderTitle = filter.folderTitle
                    if (folderTitle != null) {
                        onRequestFolder(Folder(folderTitle))
                    } else {
                        onRequestFilter()
                    }
                }
                else -> onRequestFilter()
            }
            BackDecision.CONFIRM_EXIT -> {
                val now = System.currentTimeMillis()

                if (now - lastExitPressAt <= EXIT_WINDOW_MILLIS) {
                    onExit()
                } else {
                    lastExitPressAt = now
                    onExitHint()
                }
            }
        }
    }
}
