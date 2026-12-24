package com.capyreader.app.refresher

import android.content.Context
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import com.jocmp.capy.Account
import com.jocmp.capy.Article
import com.jocmp.capy.recentArticles
import com.jocmp.capy.logging.CapyLog

/** Reads the newest articles of the local account, newest first. */
class AccountThumbnailSource(
    private val account: Account,
    private val limit: Long = ThumbnailPrefetcher.RECENT_ARTICLE_LIMIT,
) : ThumbnailSource {
    override suspend fun fetch(): List<Article> = account.recentArticles(limit)
}

/**
 * Prefetches through the app's single [ImageLoader] (configured in `MainApplication`), so the bytes
 * land in the same disk cache the article list reads from. The memory cache is left alone: the point
 * is a warm disk, and a decoded cover per article would only push the list's own entries out.
 */
class CoilThumbnailCache(
    private val context: Context,
    private val imageLoader: ImageLoader,
) : ThumbnailCache {
    override suspend fun load(url: String) {
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(PREFETCH_SIZE, PREFETCH_SIZE)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()

        val result = imageLoader.execute(request)

        if (result is ErrorResult) {
            // The address itself stays out of the log: only the kind of failure is useful here.
            CapyLog.info(
                "thumbnail_prefetch:error",
                mapOf("error" to result.throwable.javaClass.simpleName)
            )
        }
    }

    companion object {
        /** Roughly a list thumbnail at 3x, enough to keep the stored file small. */
        private const val PREFETCH_SIZE = 480
    }
}
