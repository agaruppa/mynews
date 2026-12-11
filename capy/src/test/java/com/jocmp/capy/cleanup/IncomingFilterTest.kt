package com.jocmp.capy.cleanup

import kotlin.test.Test
import kotlin.test.assertEquals

class IncomingFilterTest {
    private data class Item(val title: String, val publishedAt: Long = 0L)

    private val now = 1_700_000_000L

    @Test
    fun dedupeByTitle_dropsSameHeadlineTwice() {
        val known = mutableSetOf<String>()
        val items = listOf(
            Item("Apple представила iPhone"),
            Item(" apple представила  IPHONE "),
            Item("… новый iPhone"),
        )

        val result = IncomingFilter.dedupeByTitle(items, known) { it.title }

        assertEquals(listOf("Apple представила iPhone", "… новый iPhone"), result.map { it.title })
    }

    @Test
    fun dedupeByTitle_extendsKnownTitles() {
        val known = mutableSetOf("apple")
        val items = listOf(Item("Apple"), Item("Banana"))

        val result = IncomingFilter.dedupeByTitle(items, known) { it.title }

        assertEquals(listOf("Banana"), result.map { it.title })
        assertEquals(setOf("apple", "banana"), known)
    }

    @Test
    fun dropOlderThan_removesItemsBeforeCutoff() {
        val cutoff = now - 30 * 86_400L
        val items = listOf(
            Item("fresh", publishedAt = now),
            Item("stale", publishedAt = now - 40 * 86_400L),
        )

        val result = IncomingFilter.dropOlderThan(items, cutoff) { it.publishedAt }

        assertEquals(listOf("fresh"), result.map { it.title })
    }

    @Test
    fun dropOlderThan_zeroCutoffKeepsEverything() {
        val items = listOf(Item("ancient", publishedAt = 0L), Item("fresh", publishedAt = now))

        val result = IncomingFilter.dropOlderThan(items, 0L) { it.publishedAt }

        assertEquals(2, result.size)
    }

    @Test
    fun truncateTitle_cutsAtWordBoundary() {
        val title = "a".repeat(159) + " bb ccc"

        val result = IncomingFilter.truncateTitle(title, 160)

        assertEquals("a".repeat(159) + "…", result)
    }

    @Test
    fun truncateTitle_cutsHardWhenThereIsNoSpace() {
        val result = IncomingFilter.truncateTitle("b".repeat(400), 160)

        assertEquals("b".repeat(160) + "…", result)
    }

    @Test
    fun truncateTitle_leavesShortTitlesAlone() {
        assertEquals("short", IncomingFilter.truncateTitle("short", 160))
    }

    @Test
    fun truncateTitle_zeroMaxKeepsTitle() {
        val title = "c".repeat(400)

        assertEquals(title, IncomingFilter.truncateTitle(title, 0))
    }

    @Test
    fun capPerSync_limitsItems() {
        val items = (1..30).map { Item("title $it") }

        assertEquals(20, IncomingFilter.capPerSync(items, 20).size)
        assertEquals(30, IncomingFilter.capPerSync(items, 0).size)
    }
}
