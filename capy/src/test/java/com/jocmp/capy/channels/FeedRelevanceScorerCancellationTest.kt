package com.jocmp.capy.channels

import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A search that is replaced by a newer one is cancelled mid-call. The scorer must let that
 * cancellation through: swallowing it hands the old list back to a caller that has already moved on
 * (the "find channels" panel then shows the previous query's publishers).
 */
class FeedRelevanceScorerCancellationTest {
    private val candidates = listOf(
        FeedCandidate(title = "Android news", feedURL = "https://android.example.com/feed"),
        FeedCandidate(title = "Roofing weekly", feedURL = "https://roofs.example.com/rss"),
    )

    @Test
    fun cancellationReachesTheCallerInsteadOfTheOriginalOrder() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)

        val client = OkHttpClient.Builder()
            .addInterceptor(BlockingInterceptor(started = started, release = release))
            .build()

        val scorer = FeedRelevanceScorer(
            llmClient = LlmClient(client, { "sk-test" }),
            configProvider = {
                LlmConfig(endpoint = "https://api.example.com/v1", model = "test-model")
            },
            hasKey = { true },
        )

        runBlocking {
            var cancelled: Throwable? = null
            var returnedInstead = false

            val job = launch(Dispatchers.Default) {
                try {
                    scorer.rank(query = "roofing", candidates = candidates)
                    returnedInstead = true
                } catch (e: CancellationException) {
                    cancelled = e
                    throw e
                }
            }

            try {
                assertTrue(
                    actual = started.await(10, TimeUnit.SECONDS),
                    message = "the scoring request never reached the network",
                )

                job.cancelAndJoin()
            } finally {
                release.countDown()
            }

            assertNotNull(actual = cancelled, message = "the cancellation was swallowed")
            assertFalse(actual = returnedInstead, message = "the original order was returned anyway")
        }
    }

    private class BlockingInterceptor(
        private val started: CountDownLatch,
        private val release: CountDownLatch,
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            started.countDown()
            release.await(10, TimeUnit.SECONDS)

            val body = """{"choices":[{"message":{"role":"assistant","content":"[]"}}]}"""

            return Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }
}
