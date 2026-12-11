package com.capyreader.app.ui.articles

import com.capyreader.app.preferences.BackAction
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * M12: the whole back chain in one table. The article list used to register three `BackHandler`s
 * at once and left the root unhandled, so a back press there left the app; every branch below is
 * now decided by one pure function.
 */
class ArticleListBackHandlerTest {
    private val root = ArticleFilter.Articles(ArticleStatus.UNREAD)
    private val feed = ArticleFilter.Feeds(feedID = "feed-1", folderTitle = null, feedStatus = ArticleStatus.UNREAD)
    private val folderFeed = ArticleFilter.Feeds(
        feedID = "feed-1",
        folderTitle = "News",
        feedStatus = ArticleStatus.UNREAD,
    )
    private val folder = ArticleFilter.Folders(folderTitle = "News", folderStatus = ArticleStatus.UNREAD)

    @Test
    fun `an open drawer is closed first, whatever else is going on`() {
        assertEquals(
            BackDecision.CLOSE_DRAWER,
            backDecision(filter = root, isDrawerOpen = true, backAction = BackAction.SYSTEM_BACK),
        )
        assertEquals(
            BackDecision.CLOSE_DRAWER,
            backDecision(
                filter = feed,
                isDrawerOpen = true,
                backAction = BackAction.NAVIGATE_TO_PARENT,
                drawerAlreadyShown = true,
            ),
        )
    }

    @Test
    fun `a feed with the parent preference goes to its parent`() {
        assertEquals(
            BackDecision.NAVIGATE_TO_PARENT,
            backDecision(filter = feed, isDrawerOpen = false, backAction = BackAction.NAVIGATE_TO_PARENT),
        )
        assertEquals(
            BackDecision.NAVIGATE_TO_PARENT,
            backDecision(filter = folder, isDrawerOpen = false, backAction = BackAction.NAVIGATE_TO_PARENT),
        )
        assertEquals(
            BackDecision.NAVIGATE_TO_PARENT,
            backDecision(
                filter = folderFeed,
                isDrawerOpen = false,
                backAction = BackAction.NAVIGATE_TO_PARENT,
            ),
        )
    }

    @Test
    fun `the root never takes the parent branch even when asked`() {
        assertEquals(
            BackDecision.OPEN_DRAWER,
            backDecision(filter = root, isDrawerOpen = false, backAction = BackAction.NAVIGATE_TO_PARENT),
        )
    }

    @Test
    fun `the root opens the drawer on the first press`() {
        assertEquals(
            BackDecision.OPEN_DRAWER,
            backDecision(filter = root, isDrawerOpen = false, backAction = BackAction.SYSTEM_BACK),
        )
        assertEquals(
            BackDecision.OPEN_DRAWER,
            backDecision(filter = root, isDrawerOpen = false, backAction = BackAction.OPEN_DRAWER),
        )
    }

    @Test
    fun `a non-root filter without the parent preference opens the drawer`() {
        assertEquals(
            BackDecision.OPEN_DRAWER,
            backDecision(filter = feed, isDrawerOpen = false, backAction = BackAction.SYSTEM_BACK),
        )
    }

    @Test
    fun `the root asks for a second press once the drawer has been shown`() {
        assertEquals(
            BackDecision.CONFIRM_EXIT,
            backDecision(
                filter = root,
                isDrawerOpen = false,
                backAction = BackAction.SYSTEM_BACK,
                drawerAlreadyShown = true,
            ),
        )
    }

    @Test
    fun `a non-root filter still opens the drawer after it was shown`() {
        assertEquals(
            BackDecision.OPEN_DRAWER,
            backDecision(
                filter = feed,
                isDrawerOpen = false,
                backAction = BackAction.SYSTEM_BACK,
                drawerAlreadyShown = true,
            ),
        )
    }

    @Test
    fun `the exit window is two seconds`() {
        assertEquals(2_000L, EXIT_WINDOW_MILLIS)
    }
}
