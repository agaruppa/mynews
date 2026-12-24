package com.capyreader.app.refresher

import com.jocmp.capy.Article
import java.net.URL
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailPrefetcherTest {
    private val now = ZonedDateTime.parse("2024-05-01T12:00:00Z")

    @Test
    fun `loads the images of fresh articles, newest first`() = runTest {
        val cache = RecordingCache()
        val prefetcher = buildPrefetcher(
            articles = listOf(
                article(id = "1", feedID = "a", hoursAgo = 1, imageURL = "https://img/1.jpg"),
                article(id = "2", feedID = "b", hoursAgo = 2, imageURL = "https://img/2.jpg"),
            ),
            cache = cache,
        )

        prefetcher.prefetch()

        assertEquals(listOf("https://img/1.jpg", "https://img/2.jpg"), cache.urls)
    }

    @Test
    fun `skips articles without an image`() = runTest {
        val cache = RecordingCache()
        val prefetcher = buildPrefetcher(
            articles = listOf(
                article(id = "1", feedID = "a", hoursAgo = 1, imageURL = null),
                article(id = "2", feedID = "a", hoursAgo = 1, imageURL = "   "),
                article(id = "3", feedID = "a", hoursAgo = 1, imageURL = "https://img/3.jpg"),
            ),
            cache = cache,
        )

        prefetcher.prefetch()

        assertEquals(listOf("https://img/3.jpg"), cache.urls)
    }

    @Test
    fun `skips articles older than three days`() = runTest {
        val cache = RecordingCache()
        val prefetcher = buildPrefetcher(
            articles = listOf(
                article(id = "old", feedID = "a", hoursAgo = 73, imageURL = "https://img/old.jpg"),
                article(id = "fresh", feedID = "a", hoursAgo = 71, imageURL = "https://img/fresh.jpg"),
            ),
            cache = cache,
        )

        prefetcher.prefetch()

        assertEquals(listOf("https://img/fresh.jpg"), cache.urls)
    }

    @Test
    fun `counts a late arrival as fresh even when it was published long ago`() = runTest {
        val cache = RecordingCache()
        val prefetcher = buildPrefetcher(
            articles = listOf(
                article(
                    id = "late",
                    feedID = "a",
                    hoursAgo = 200,
                    imageURL = "https://img/late.jpg",
                    updatedHoursAgo = 2,
                ),
            ),
            cache = cache,
        )

        prefetcher.prefetch()

        assertEquals(listOf("https://img/late.jpg"), cache.urls)
    }

    @Test
    fun `caps the images of a single feed`() = runTest {
        val cache = RecordingCache()
        val articles = (1..ThumbnailPrefetcher.MAX_PER_FEED + 5).map { index ->
            article(id = "$index", feedID = "a", hoursAgo = 1, imageURL = "https://img/$index.jpg")
        }
        val prefetcher = buildPrefetcher(articles = articles, cache = cache)

        prefetcher.prefetch()

        assertEquals(ThumbnailPrefetcher.MAX_PER_FEED, cache.urls.size)
        assertEquals("https://img/1.jpg", cache.urls.first())
    }

    @Test
    fun `caps a whole run`() = runTest {
        val cache = RecordingCache()
        val articles = (0..ThumbnailPrefetcher.MAX_TOTAL).map { index ->
            article(
                id = "$index",
                feedID = "feed-$index",
                hoursAgo = 1,
                imageURL = "https://img/$index.jpg",
            )
        }
        val prefetcher = buildPrefetcher(articles = articles, cache = cache)

        prefetcher.prefetch()

        assertEquals(ThumbnailPrefetcher.MAX_TOTAL, cache.urls.size)
    }

    @Test
    fun `loads an image once even when two articles share it`() = runTest {
        val cache = RecordingCache()
        val prefetcher = buildPrefetcher(
            articles = listOf(
                article(id = "1", feedID = "a", hoursAgo = 1, imageURL = "https://img/same.jpg"),
                article(id = "2", feedID = "b", hoursAgo = 2, imageURL = "https://img/same.jpg"),
            ),
            cache = cache,
        )

        prefetcher.prefetch()

        assertEquals(listOf("https://img/same.jpg"), cache.urls)
    }

    @Test
    fun `does nothing while the phone is on mobile data`() = runTest {
        val cache = RecordingCache()
        val prefetcher = buildPrefetcher(
            articles = listOf(article(id = "1", feedID = "a", hoursAgo = 1, imageURL = "https://img/1.jpg")),
            cache = cache,
            canPrefetch = false,
        )

        prefetcher.prefetch()

        assertTrue(cache.urls.isEmpty())
    }

    @Test
    fun `keeps going when one image fails`() = runTest {
        val cache = RecordingCache(failingURL = "https://img/bad.jpg")
        val prefetcher = buildPrefetcher(
            articles = listOf(
                article(id = "1", feedID = "a", hoursAgo = 1, imageURL = "https://img/bad.jpg"),
                article(id = "2", feedID = "a", hoursAgo = 2, imageURL = "https://img/good.jpg"),
            ),
            cache = cache,
        )

        prefetcher.prefetch()

        assertEquals(listOf("https://img/bad.jpg", "https://img/good.jpg"), cache.urls)
    }

    private fun buildPrefetcher(
        articles: List<Article>,
        cache: ThumbnailCache,
        canPrefetch: Boolean = true,
    ) = ThumbnailPrefetcher(
        source = ThumbnailSource { articles },
        cache = cache,
        canPrefetch = { canPrefetch },
        now = { now },
    )

    private fun article(
        id: String,
        feedID: String,
        hoursAgo: Long,
        imageURL: String?,
        updatedHoursAgo: Long = hoursAgo,
    ) = Article(
        id = id,
        feedID = feedID,
        title = "Article $id",
        author = null,
        contentHTML = "",
        url = URL("https://example.com/$id"),
        summary = "",
        imageURL = imageURL,
        updatedAt = now.minusHours(updatedHoursAgo),
        publishedAt = now.minusHours(hoursAgo),
        read = false,
        starred = false,
    )

    private class RecordingCache(private val failingURL: String? = null) : ThumbnailCache {
        val urls = mutableListOf<String>()

        override suspend fun load(url: String) {
            urls += url

            if (url == failingURL) {
                throw IllegalStateException("boom")
            }
        }
    }
}
