package com.capyreader.app.ui.articles.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadThroughPolicyTest {
    @Test fun longArticleRequiresExactEndAndUserProgress() {
        assertFalse(state(900, 1000, user = true))
        assertFalse(state(1000, 1000))
        assertTrue(state(1000, 1000, user = true))
    }

    @Test fun shortArticleRequiresRealLayoutAndReadyContent() {
        assertFalse(state(0, 0, laidOut = false))
        assertFalse(state(0, 0, contentReady = false))
        assertFalse(state(Int.MAX_VALUE, Int.MAX_VALUE))
        assertTrue(state(0, 0))
    }

    @Test fun restorationAndOpenAtEndDoNotCountAsReading() {
        assertFalse(state(0, 0, programmatic = true))
        assertFalse(state(1000, 1000, programmatic = true))
        assertTrue(state(1000, 1000, programmatic = true, user = true))
    }

    private fun state(
        value: Int,
        max: Int,
        laidOut: Boolean = true,
        contentReady: Boolean = true,
        programmatic: Boolean = false,
        user: Boolean = false,
    ) = shouldReportReadThrough(value, max, laidOut, contentReady, programmatic, user)
}
