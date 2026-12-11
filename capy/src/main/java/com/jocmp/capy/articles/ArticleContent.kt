package com.jocmp.capy.articles

import com.jocmp.capy.BrowserHeadersInterceptor
import com.jocmp.capy.common.await
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URL

class ArticleContent(
    client: OkHttpClient,
    userAgent: () -> String,
    acceptLanguage: String,
) {
    private val httpClient =
        client.newBuilder().addInterceptor(BrowserHeadersInterceptor(userAgent, acceptLanguage)).build()

    internal suspend fun fetch(url: URL?): Result<String> {
        url ?: return Result.failure(MissingURLError())

        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        return try {
            val response = httpClient.newCall(request).await()
            val cloudflare = response.header("cf-mitigated") != null

            // B: a site that closed its door is not a broken download. A `403`, and a Cloudflare
            // challenge, both mean "the app is not welcome here"; the reader says so in the body of
            // the article instead of a toast that leaves the truncated excerpt unexplained.
            if (response.code == 403 || cloudflare) {
                return Result.failure(BlockedBySite(url = url, cloudflare = cloudflare))
            }

            if (!response.isSuccessful) {
                return Result.failure(HttpError(code = response.code))
            }

            val body = getBodyOrNull(response)

            if (body == null) {
                Result.failure(MissingBodyError(message = response.code.toString()))
            } else {
                Result.success(body)
            }
        } catch (e: IOException) {
            Result.failure(e)
        }
    }

    // Passes charset from Content-Type header if available, otherwise lets Jsoup
    // auto-detect from HTML <meta> tags (e.g., <meta charset="ISO-8859-1">)
    private fun getBodyOrNull(response: Response): String? {
        val body = response.body
        val contentType = body.contentType()

        if (contentType?.subtype != "html") {
            return null
        }

        val bytes = body.bytes()

        if (bytes.isEmpty()) {
            return null
        }

        val charset = contentType.charset()?.name()
        val baseUri = response.request.url.toString()
        val document = Jsoup.parse(bytes.inputStream(), charset, baseUri)

        return document.html()
    }

    class MissingBodyError(override val message: String?) : Throwable(message = message)

    class MissingURLError : Throwable()

    class HttpError(val code: Int) : Throwable()

    /**
     * B: the site itself refused the page — `403`, or a `cf-mitigated` answer from Cloudflare's
     * challenge. [url] is the page that was asked for, [cloudflare] says whether the answer carried
     * the challenge header, so the reader names Cloudflare only when it really was Cloudflare and
     * not a paywall, a geo-block or another wall.
     */
    class BlockedBySite(val url: URL, val cloudflare: Boolean) : Throwable()
}
