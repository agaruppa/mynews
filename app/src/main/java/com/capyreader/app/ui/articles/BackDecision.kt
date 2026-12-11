package com.capyreader.app.ui.articles

import com.capyreader.app.preferences.BackAction
import com.jocmp.capy.ArticleFilter

/**
 * What a back press does in the article list. One decision, taken in one place: the list used to
 * register three `BackHandler`s at once and none of them was enabled at the root, so a back press
 * fell through to the system and threw the owner out of the app.
 */
enum class BackDecision {
    /** The sidebar is open: close it and stay where we are. */
    CLOSE_DRAWER,

    /** A filter that has a parent and the owner asked for "navigate to parent". */
    NAVIGATE_TO_PARENT,

    /** Reveal the sidebar — the next step of the chain, never a way out of the app. */
    OPEN_DRAWER,

    /** Nothing left to close. First press shows the hint, a repeat within [EXIT_WINDOW_MILLIS] leaves. */
    CONFIRM_EXIT,
}

/** Two presses within this window leave the app; a slower one only shows the hint again. */
const val EXIT_WINDOW_MILLIS = 2_000L

/**
 * The whole back chain as a pure function:
 *
 * 1. the sidebar is open → close it (search is cleared higher up, a detail is popped by `NavDisplay`);
 * 2. a non-root filter with the "navigate to parent" preference → its parent;
 * 3. the root, once the sidebar has already come back once → confirm leaving;
 * 4. anything else → open the sidebar.
 *
 * [drawerAlreadyShown] says the previous back press opened the sidebar, so the root knows it has
 * shown the owner where they are and the next press is asking to leave. A back press therefore
 * never leaves the app on its first hit, whatever [BackAction] the owner picked.
 */
fun backDecision(
    filter: ArticleFilter,
    isDrawerOpen: Boolean,
    backAction: BackAction,
    drawerAlreadyShown: Boolean = false,
): BackDecision = when {
    isDrawerOpen -> BackDecision.CLOSE_DRAWER
    filter !is ArticleFilter.Articles && backAction == BackAction.NAVIGATE_TO_PARENT ->
        BackDecision.NAVIGATE_TO_PARENT
    filter is ArticleFilter.Articles && drawerAlreadyShown -> BackDecision.CONFIRM_EXIT
    else -> BackDecision.OPEN_DRAWER
}
