package com.jocmp.capy.news

import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.TranslationBudget
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import kotlin.test.assertEquals

class HeadlineTranslatorTest {
    private val titles = listOf(
        "Volcano erupts on the island of Java",
        "Tornado hits Toronto, two dead",
    )

    private val config = LlmConfig(endpoint = "https://llm.example/v1", model = "test-model")

    private val server = FakeServer()

    private val client = LlmClient(OkHttpClient.Builder().addInterceptor(server).build()) { "key" }

    @Test
    fun `no api key keeps the originals and never calls the model`() = runTest {
        val translator = HeadlineTranslator(client = client, budget = Budget(), hasKey = { false })

        val translated = translator.translate(titles, config, "ru")

        assertEquals(titles, translated)
        assertEquals(0, server.requests.size)
    }

    @Test
    fun `the same language is not translated`() = runTest {
        val translator = HeadlineTranslator(
            client = client,
            budget = Budget(),
            detectLanguage = { "en-GB" },
        )

        val translated = translator.translate(titles, config, "en")

        assertEquals(titles, translated)
        assertEquals(0, server.requests.size)
    }

    @Test
    fun `an exhausted budget keeps the originals`() = runTest {
        val translator = HeadlineTranslator(
            client = client,
            budget = Budget(allowed = false),
            detectLanguage = { "en" },
        )

        val translated = translator.translate(titles, config, "ru")

        assertEquals(titles, translated)
        assertEquals(0, server.requests.size)
    }

    @Test
    fun `a provider error keeps the originals`() = runTest {
        server.respond { _, _ -> 500 to "" }

        val translator = HeadlineTranslator(
            client = client,
            budget = Budget(),
            detectLanguage = { "en" },
        )

        val translated = translator.translate(titles, config, "ru")

        assertEquals(titles, translated)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `one request translates every headline`() = runTest {
        server.respond { _, _ ->
            200 to """
                {"id":"1","choices":[{"message":{"role":"assistant","content":"1. На Яве произошло извержение вулкана\n2. Торнадо обрушилось на Торонто, двое погибших"},"finish_reason":"stop"}]}
            """.trimIndent()
        }

        val translator = HeadlineTranslator(
            client = client,
            budget = Budget(),
            detectLanguage = { "en" },
        )

        val translated = translator.translate(titles, config, "ru")

        assertEquals(
            listOf(
                "На Яве произошло извержение вулкана",
                "Торнадо обрушилось на Торонто, двое погибших",
            ),
            translated,
        )
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `a malformed answer keeps the originals`() = runTest {
        server.respond { _, _ -> 200 to """{"choices":[{"message":{"content":"Sure! Here you go."}}]}""" }

        val translator = HeadlineTranslator(
            client = client,
            budget = Budget(),
            detectLanguage = { "en" },
        )

        assertEquals(titles, translator.translate(titles, config, "ru"))
    }

    @Test
    fun `an unconfigured provider keeps the originals`() = runTest {
        val translator = HeadlineTranslator(client = client, budget = Budget())

        val translated = translator.translate(titles, LlmConfig(endpoint = "", model = ""), "ru")

        assertEquals(titles, translated)
        assertEquals(0, server.requests.size)
    }

    private class Budget(private val allowed: Boolean = true) : TranslationBudget {
        var consumed = 0
            private set

        override fun limit(): Int = 200

        override fun consumed(): Int = consumed

        override fun tryConsume(chars: Int): Boolean {
            if (!allowed) {
                return false
            }

            consumed += 1

            return true
        }
    }

    private class FakeServer : Interceptor {
        val requests = mutableListOf<Request>()

        private var handler: (Request, String) -> Pair<Int, String> = { _, _ -> 500 to "" }

        fun respond(block: (Request, String) -> Pair<Int, String>) {
            handler = block
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            requests.add(request)

            val (status, body) = handler(request, request.url.toString())

            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }
}
