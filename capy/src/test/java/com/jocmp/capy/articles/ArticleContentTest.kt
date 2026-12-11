package com.jocmp.capy.articles

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * B: a site that closed its door is told apart from a download that merely broke. The same reader
 * is asked for a page four times; only the answer differs, because the answer is the whole point.
 */
class ArticleContentTest {
    private val url = URL("https://4pda.to/2026/11/25/123456/")

    @Test
    fun `a 403 with the cloudflare challenge is a site that blocked the app`() = runTest {
        val error = fetchError(status = 403, headers = mapOf("cf-mitigated" to "challenge"))

        val blocked = assertIs<ArticleContent.BlockedBySite>(error)

        assertTrue(blocked.cloudflare, "the challenge header was there, and it is named")
        assertEquals(url, blocked.url)
    }

    @Test
    fun `a 403 without the header is still a site that blocked the app, but not cloudflare`() = runTest {
        val error = fetchError(status = 403)

        val blocked = assertIs<ArticleContent.BlockedBySite>(error)

        assertFalse(blocked.cloudflare, "no challenge header, so Cloudflare is not named")
    }

    @Test
    fun `a 500 is the http error it always was`() = runTest {
        val error = fetchError(status = 500)

        val httpError = assertIs<ArticleContent.HttpError>(error)

        assertEquals(500, httpError.code)
    }

    @Test
    fun `a 200 with html is the page itself`() = runTest {
        val content = articleContent(
            status = 200,
            headers = mapOf("Content-Type" to "text/html; charset=utf-8"),
        )

        val result = content.fetch(url)

        assertTrue(result.isSuccess)
        assertTrue(result.getOrNull().orEmpty().contains("Hello"))
    }

    private suspend fun fetchError(status: Int, headers: Map<String, String> = emptyMap()): Throwable? {
        val content = articleContent(status = status, headers = headers)

        return content.fetch(url).exceptionOrNull()
    }

    private fun articleContent(status: Int, headers: Map<String, String>): ArticleContent {
        val client = OkHttpClient.Builder().addInterceptor(answer(status, headers)).build()

        return ArticleContent(
            client = client,
            userAgent = { "MyNews/0.5.16" },
            acceptLanguage = "ru",
        )
    }

    private fun answer(status: Int, headers: Map<String, String>) = Interceptor { chain ->
        val request = chain.request()
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(status)
            .message("")
            .body(BODY.toResponseBody("text/html; charset=utf-8".toMediaType()))

        headers.forEach { (name, value) -> builder.header(name, value) }

        builder.build()
    }

    private companion object {
        const val BODY = "<html><body><p>Hello</p></body></html>"
    }
}
