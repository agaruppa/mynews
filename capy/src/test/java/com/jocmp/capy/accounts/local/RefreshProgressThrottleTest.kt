package com.jocmp.capy.accounts.local

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 0.5.50: the throttle on the progress callback of a refresh pass. A pass over 56 channels that
 * answer in four seconds used to notify 56 times; the list re-reads itself on a notification, so
 * the first channel notifies at once and the rest only when the interval has passed.
 */
class RefreshProgressThrottleTest {
    @Test
    fun firstCallAlwaysNotifies() {
        val throttle = RefreshProgressThrottle(intervalMillis = 1_500, clock = { 1_000 })

        assertTrue(throttle.shouldNotify())
    }

    @Test
    fun callsInsideTheIntervalAreDropped() {
        var now = 1_000L
        val throttle = RefreshProgressThrottle(intervalMillis = 1_500, clock = { now })

        assertTrue(throttle.shouldNotify())

        now = 1_200
        assertFalse(throttle.shouldNotify())

        now = 2_499
        assertFalse(throttle.shouldNotify())
    }

    @Test
    fun callAfterTheIntervalNotifiesAgain() {
        var now = 1_000L
        val throttle = RefreshProgressThrottle(intervalMillis = 1_500, clock = { now })

        assertTrue(throttle.shouldNotify())

        now = 2_500
        assertTrue(throttle.shouldNotify())

        now = 2_600
        assertFalse(throttle.shouldNotify())

        now = 4_000
        assertTrue(throttle.shouldNotify())
    }

    @Test
    fun aPassOverFiftySixInstantChannelsNotifiesOnce() {
        var now = 0L
        val throttle = RefreshProgressThrottle(intervalMillis = 1_500, clock = { now })
        var notified = 0

        repeat(56) {
            now += 10
            if (throttle.shouldNotify()) notified++
        }

        assertEquals(1, notified)
    }
}
