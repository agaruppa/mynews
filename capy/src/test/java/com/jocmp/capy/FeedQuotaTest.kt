package com.jocmp.capy

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedQuotaTest {
    @Test
    fun quotaPresets_areTheOnesTheFormOffers() {
        assertEquals(listOf(5, 10, 20, 30), QuotaPresets)
    }

    @Test
    fun quotaPresets_neverRepeatAndStayInRange() {
        assertEquals(QuotaPresets.size, QuotaPresets.distinct().size)
        assertEquals(QuotaPresets.sorted(), QuotaPresets)
        assertTrue(QuotaPresets.all { it in 1..MaxDailyQuota })
    }

    @Test
    fun parseQuota_acceptsAnyNumberInRange() {
        assertEquals(0, parseQuota("0"))
        assertEquals(7, parseQuota("7"))
        assertEquals(25, parseQuota("25"))
        assertEquals(999, parseQuota("999"))
        assertEquals(10, parseQuota(" 10 "))
    }

    @Test
    fun parseQuota_rejectsEverythingElse() {
        assertNull(parseQuota(""))
        assertNull(parseQuota("   "))
        assertNull(parseQuota("1000"))
        assertNull(parseQuota("abc"))
        assertNull(parseQuota("-5"))
        assertNull(parseQuota("2.5"))
        assertNull(parseQuota("1 0"))
    }

    @Test
    fun maxDailyQuota_isThreeDigits() {
        assertEquals(999, MaxDailyQuota)
        assertNull(parseQuota("${MaxDailyQuota + 1}"))
    }
}
