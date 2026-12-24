package com.capyreader.app.ui.articles

import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * 0.5.50: a manual refresh less than a minute after the previous pass says "everything is fresh"
 * instead of starting the whole pass again (the double tap and the pull right after a pass).
 */
class RefreshFreshnessTest {
    private val now = 1_766_500_000_000L

    @Test
    fun neverRefreshedIsNotFresh() {
        assertFalse(isRefreshFresh(lastRefreshedAtSeconds = 0L, nowMillis = now))
    }

    @Test
    fun aPassJustFinishedIsFresh() {
        assertTrue(isRefreshFresh(lastRefreshedAtSeconds = now / 1000, nowMillis = now))
    }

    @Test
    fun aPassFiftyNineSecondsAgoIsFresh() {
        assertTrue(
            isRefreshFresh(
                lastRefreshedAtSeconds = now / 1000 - 59,
                nowMillis = now,
            )
        )
    }

    @Test
    fun aPassSixtySecondsAgoIsNotFresh() {
        assertFalse(
            isRefreshFresh(
                lastRefreshedAtSeconds = now / 1000 - 60,
                nowMillis = now,
            )
        )
    }

    @Test
    fun aPassFromTheFutureIsFresh() {
        // A clock that went back must not turn into a reason to run a pass on every tap.
        assertTrue(
            isRefreshFresh(
                lastRefreshedAtSeconds = now / 1000 + 300,
                nowMillis = now,
            )
        )
    }
}
