package com.capyreader.app.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DailySnapshotTest {
    private val snapshot = DailySnapshot(
        takenAt = "2026-11-22T10:41:03Z",
        version = "0.5.6",
        versionCode = 14,
        feeds = listOf(
            SnapshotFeed(
                id = "waterloo",
                title = "waterloo.ca",
                quota = 5,
                visible = 5,
                total = 41,
                hiddenByQuota = 36,
                unread = 4,
                visibleTitles = listOf(
                    "Waterloo council approves the 2027 budget",
                    "Region opens the new transit terminal",
                ),
                firstHiddenTitle = "Waterloo transit strike enters its second week",
                articleCount = 41,
            )
        ),
        translation = SnapshotTranslation(
            engine = "mlkit",
            whenTranslation = "background",
            target = "ru",
            cachedSegments = 120,
            cachedArticles = 7,
            requestsToday = 0,
        ),
        quotaDayServer = "2026-11-22",
        quotaDayLocal = "2026-11-22",
        lastRefreshAt = "2026-11-22T10:39:11Z",
        work = mapOf(
            "daily_snapshot" to "ENQUEUED",
            "refresher" to "SUCCEEDED",
        ),
        recentEvents = listOf(
            "2026-11-22T10:39:11Z event=app_start version=0.5.6",
            "2026-11-22T10:39:12Z event=background_translation articles=5 failed=0",
        ),
        quotaTotals = mapOf("waterloo" to 5L),
    )

    @Test
    fun `encodes every field the report reads`() {
        val json = DailySnapshot.encode(snapshot)

        listOf(
            "\"takenAt\": \"2026-11-22T10:41:03Z\"",
            "\"version\": \"0.5.6\"",
            "\"versionCode\": 14",
            "\"id\": \"waterloo\"",
            "\"title\": \"waterloo.ca\"",
            "\"quota\": 5",
            "\"visible\": 5",
            "\"total\": 41",
            "\"hiddenByQuota\": 36",
            "\"unread\": 4",
            "\"engine\": \"mlkit\"",
            "\"when\": \"background\"",
            "\"target\": \"ru\"",
            "\"cachedSegments\": 120",
            "\"cachedArticles\": 7",
            "\"requestsToday\": 0",
            "\"quotaDayServer\": \"2026-11-22\"",
            "\"quotaDayLocal\": \"2026-11-22\"",
            "\"lastRefreshAt\": \"2026-11-22T10:39:11Z\"",
        ).forEach { fragment ->
            assertTrue("missing $fragment in $json", json.contains(fragment))
        }
    }

    @Test
    fun `encodes the work states, the journal tail and the visible titles`() {
        val json = DailySnapshot.encode(snapshot)

        listOf(
            "\"work\":",
            "\"daily_snapshot\": \"ENQUEUED\"",
            "\"refresher\": \"SUCCEEDED\"",
            "\"recentEvents\":",
            "event=app_start version=0.5.6",
            "\"quotaTotals\":",
            "\"waterloo\": 5",
            "\"visibleTitles\":",
            "\"Waterloo council approves the 2027 budget\"",
            "\"firstHiddenTitle\":",
            "\"Waterloo transit strike enters its second week\"",
            "\"articleCount\": 41",
        ).forEach { fragment ->
            assertTrue("missing $fragment in $json", json.contains(fragment))
        }
    }

    @Test
    fun `reads a snapshot written before the new fields existed`() {
        val older = """
            {
                "takenAt": "2026-11-20T09:00:00Z",
                "version": "0.5.5",
                "versionCode": 13,
                "feeds": [
                    {
                        "id": "waterloo",
                        "title": "waterloo.ca",
                        "quota": 5,
                        "visible": 5,
                        "total": 41,
                        "hiddenByQuota": 36,
                        "unread": 4
                    }
                ],
                "translation": {
                    "engine": "mlkit",
                    "when": "background",
                    "target": "ru",
                    "cachedSegments": 120,
                    "cachedArticles": 7,
                    "requestsToday": 0
                },
                "quotaDayServer": "2026-11-20",
                "quotaDayLocal": "2026-11-20",
                "lastRefreshAt": "2026-11-20T08:59:00Z"
            }
        """.trimIndent()

        val decoded = DailySnapshot.decode(older)
        val feed = decoded.feeds.single()

        assertEquals("2026-11-20T09:00:00Z", decoded.takenAt)
        assertEquals("0.5.5", decoded.version)
        assertEquals(13, decoded.versionCode)
        assertEquals(5, feed.quota)
        assertEquals(41L, feed.total)
        assertEquals(emptyMap<String, String>(), decoded.work)
        assertEquals(emptyList<String>(), decoded.recentEvents)
        assertEquals(emptyMap<String, Long>(), decoded.quotaTotals)
        assertEquals(emptyList<String>(), feed.visibleTitles)
        assertNull(feed.firstHiddenTitle)
        assertEquals(0L, feed.articleCount)
    }

    @Test
    fun `names the file by the local day`() {
        assertEquals(
            "snapshot-20261122.json",
            DailySnapshotWorker.snapshotFileName(LocalDate.of(2026, 11, 22)),
        )
        assertEquals("latest.json", DailySnapshotWorker.LATEST_FILE_NAME)
    }
}
