package com.jocmp.capy.translation

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Before
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LlmClientTest {
    private val server = FakeServer()
    private val apiKey = "sk-test-1234567890"

    private val client: OkHttpClient
        get() = OkHttpClient.Builder().addInterceptor(server).build()

    private val config = LlmConfig(
        endpoint = "https://api.example.com/v1",
        model = "test-model",
    )

    private val modelsWithTestModel =
        """{"data":[{"id":"other-model"},{"id":"test-model"}]}"""

    private val modelsWithoutTestModel =
        """{"data":[{"id":"other-model"}]}"""

    private val completion =
        """{"choices":[{"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}"""

    @Before
    fun setup() {
        server.reset()
    }

    @Test
    fun normalizeEndpoint_plainBaseURL() {
        assertEquals(
            expected = "https://api.openai.com/v1",
            actual = normalizeEndpoint("https://api.openai.com/v1"),
        )
    }

    @Test
    fun normalizeEndpoint_trailingSlash() {
        assertEquals(
            expected = "https://api.openai.com/v1",
            actual = normalizeEndpoint("https://api.openai.com/v1/"),
        )
    }

    @Test
    fun normalizeEndpoint_chatCompletionsSuffix() {
        assertEquals(
            expected = "https://api.openai.com/v1",
            actual = normalizeEndpoint("https://api.openai.com/v1/chat/completions"),
        )
    }

    @Test
    fun normalizeEndpoint_spacesAndSuffixAndSlash() {
        assertEquals(
            expected = "http://192.168.1.10:1234/v1",
            actual = normalizeEndpoint("  http://192.168.1.10:1234/v1/chat/completions/  "),
        )
    }

    @Test
    fun normalizeEndpoint_addsSchemeAndVersionToABareHost() {
        assertEquals(
            expected = "https://DeepSeek.com/v1",
            actual = normalizeEndpoint("DeepSeek.com"),
        )
    }

    @Test
    fun normalizeEndpoint_addsVersionToAHostWithScheme() {
        assertEquals(
            expected = "https://DeepSeek.com/v1",
            actual = normalizeEndpoint("https://DeepSeek.com"),
        )
    }

    @Test
    fun normalizeEndpoint_addsVersionToADeepSeekHost() {
        assertEquals(
            expected = "https://api.deepseek.com/v1",
            actual = normalizeEndpoint("https://api.deepseek.com"),
        )
    }

    @Test
    fun normalizeEndpoint_keepsVersionedDeepSeekEndpoint() {
        assertEquals(
            expected = "https://api.deepseek.com/v1",
            actual = normalizeEndpoint("https://api.deepseek.com/v1/"),
        )
    }

    @Test
    fun normalizeEndpoint_addsVersionToALocalPort() {
        assertEquals(
            expected = "http://127.0.0.1:11434/v1",
            actual = normalizeEndpoint("http://127.0.0.1:11434"),
        )
    }

    @Test
    fun normalizeEndpoint_keepsTheOpenRouterPath() {
        assertEquals(
            expected = "https://openrouter.ai/api/v1",
            actual = normalizeEndpoint("https://openrouter.ai/api/v1"),
        )
    }

    @Test
    fun normalizeEndpoint_keepsTheGroqPath() {
        assertEquals(
            expected = "https://api.groq.com/openai/v1",
            actual = normalizeEndpoint("https://api.groq.com/openai/v1"),
        )
    }

    @Test
    fun normalizeEndpoint_emptyStaysEmpty() {
        assertEquals(expected = "", actual = normalizeEndpoint("   "))
    }

    @Test
    fun listModels_returnsTheIDs() = runTest {
        server.respond { _, _ -> code(200, modelsWithTestModel) }

        val models = LlmClient(client, { apiKey }).listModels("https://api.example.com")

        assertEquals(expected = listOf("other-model", "test-model"), actual = models)
        assertTrue(server.requests.first().url.encodedPath.endsWith("/v1/models"))
    }

    @Test
    fun listModels_unauthorizedIsNull() = runTest {
        server.respond { _, _ -> code(401, """{"error":"invalid api key"}""") }

        val models = LlmClient(client, { apiKey }).listModels("https://api.example.com/v1")

        assertEquals(expected = null, actual = models)
    }

    @Test
    fun listModels_ioErrorIsNull() = runTest {
        server.respond { _, _ -> throw IOException("timeout") }

        val models = LlmClient(client, { apiKey }).listModels("https://api.example.com/v1")

        assertEquals(expected = null, actual = models)
    }

    @Test
    fun check_modelListedIsWorking() = runTest {
        server.respond { _, _ -> code(200, modelsWithTestModel) }

        val status = LlmClient(client, { apiKey }).check(config)

        assertEquals(expected = ConnectionStatus.Working, actual = status)
        assertEquals(expected = "Bearer $apiKey", actual = server.requests.first().header("Authorization"))
        assertTrue(server.requests.first().url.encodedPath.endsWith("/models"))
    }

    @Test
    fun check_modelMissingFallsBackToChat() = runTest {
        server.respond { request, _ ->
            if (request.url.encodedPath.endsWith("/models")) {
                code(200, modelsWithoutTestModel)
            } else {
                code(200, completion)
            }
        }

        val status = LlmClient(client, { apiKey }).check(config)

        assertEquals(expected = ConnectionStatus.Working, actual = status)
        assertEquals(expected = 2, actual = server.requests.size)
        assertTrue(server.requests.last().url.encodedPath.endsWith("/chat/completions"))
    }

    @Test
    fun check_missingModelsEndpointFallsBackToChat() = runTest {
        server.respond { request, _ ->
            if (request.url.encodedPath.endsWith("/models")) {
                code(404, """{"error":"not found"}""")
            } else {
                code(200, completion)
            }
        }

        val status = LlmClient(client, { apiKey }).check(config)

        assertEquals(expected = ConnectionStatus.Working, actual = status)
    }

    @Test
    fun check_unauthorized() = runTest {
        server.respond { _, _ -> code(401, """{"error":"invalid api key"}""") }

        val status = LlmClient(client, { apiKey }).check(config)

        assertEquals(
            expected = ConnectionStatus.Failure(LlmErrorKind.UNAUTHORIZED, 401),
            actual = status,
        )
        assertEquals(expected = 1, actual = server.requests.size)
    }

    @Test
    fun check_modelNotFound() = runTest {
        server.respond { request, _ ->
            if (request.url.encodedPath.endsWith("/models")) {
                code(404, "{}")
            } else {
                code(404, """{"error":{"message":"The model `test-model` does not exist"}}""")
            }
        }

        val status = LlmClient(client, { apiKey }).check(config)

        assertEquals(
            expected = ConnectionStatus.Failure(LlmErrorKind.MODEL_NOT_FOUND, 404),
            actual = status,
        )
    }

    @Test
    fun check_providerLimit() = runTest {
        server.respond { _, _ -> code(429, """{"error":"rate limit"}""") }

        val status = LlmClient(client, { apiKey }).check(config)

        assertEquals(
            expected = ConnectionStatus.Failure(LlmErrorKind.PROVIDER_LIMIT, 429),
            actual = status,
        )
    }

    @Test
    fun check_unreachable() = runTest {
        server.respond { _, _ -> throw IOException("timeout") }

        val status = LlmClient(client, { apiKey }).check(config)

        assertEquals(
            expected = ConnectionStatus.Failure(LlmErrorKind.UNREACHABLE),
            actual = status,
        )
    }

    @Test
    fun chat_parsesContentAndFinishReason() = runTest {
        server.respond { _, _ -> code(200, completion) }

        val result = LlmClient(client, { apiKey }).chat(
            config = config,
            messages = listOf(LlmMessage("user", "hi")),
        )

        assertEquals(expected = "ok", actual = result.content)
        assertEquals(expected = "stop", actual = result.finishReason)
    }

    @Test
    fun chat_setsAuthorizationHeaderAndKeepsKeyOutOfErrors() = runTest {
        server.respond { _, _ -> code(401, """{"error":"invalid api key $apiKey"}""") }

        val error = runCatching {
            LlmClient(client, { apiKey }).chat(
                config = config,
                messages = listOf(LlmMessage("user", "hi")),
            )
        }.exceptionOrNull()

        val llmError = error as? LlmException

        assertEquals(expected = LlmErrorKind.UNAUTHORIZED, actual = llmError?.kind)
        assertEquals(expected = "Bearer $apiKey", actual = server.requests.first().header("Authorization"))
        assertFalse(error?.message.orEmpty().contains(apiKey))
    }

    @Test
    fun chat_sendsNoMaxTokenCeilingUnlessAsked() = runTest {
        // 0.5.37: 0.5.36 sent a fixed 4096 on every request, and a provider that spends tokens on
        // something other than the answer (a reasoning model) cut the answer at that ceiling —
        // which is what broke the headline pass. Nothing is sent unless the caller asks.
        server.respond { _, _ -> code(200, completion) }

        LlmClient(client, { apiKey }).chat(
            config = config,
            messages = listOf(LlmMessage("user", "hi")),
        )

        val body = server.bodies().first()

        assertTrue(!body.contains("\"max_tokens\""), "no ceiling unasked: $body")

        LlmClient(client, { apiKey }).chat(
            config = config,
            messages = listOf(LlmMessage("user", "hi")),
            maxTokens = 300,
        )

        val asked = server.bodies().last()

        assertTrue(asked.contains("\"max_tokens\":300"), "a named ceiling is sent: $asked")
    }

    @Test
    fun chat_aTruncatedAnswerIsLengthError() = runTest {
        val truncated = """{"choices":[{"message":{"role":"assistant","content":"[{\"i\":0,\"h\":\"обр"},"finish_reason":"length"}]}"""

        server.respond { _, _ -> code(200, truncated) }

        val error = runCatching {
            LlmClient(client, { apiKey }).chat(
                config = config,
                messages = listOf(LlmMessage("user", "hi")),
            )
        }.exceptionOrNull() as? LlmException

        assertEquals(expected = LlmErrorKind.LENGTH, actual = error?.kind)
    }

    @Test
    fun chat_contentAsAnArrayOfPartsIsJoined() = runTest {
        val parts = """{"choices":[{"message":{"role":"assistant","content":[{"type":"text","text":"от"}]},"finish_reason":"stop"}]}"""

        server.respond { _, _ -> code(200, parts) }

        val result = LlmClient(client, { apiKey }).chat(
            config = config,
            messages = listOf(LlmMessage("user", "hi")),
        )

        assertEquals(expected = "от", actual = result.content)
    }

    @Test
    fun chat_contentThatIsNotAStringIsNoAnswerRatherThanAnException() = runTest {
        val odd = """{"choices":[{"message":{"role":"assistant","content":42},"finish_reason":"stop"}]}"""

        server.respond { _, _ -> code(200, odd) }

        val result = LlmClient(client, { apiKey }).chat(
            config = config,
            messages = listOf(LlmMessage("user", "hi")),
        )

        assertEquals(expected = "", actual = result.content)
    }

    private fun code(status: Int, body: String): Pair<Int, String> = status to body

    private class FakeServer : Interceptor {
        val requests = mutableListOf<Request>()
        private val bodies = mutableListOf<String>()

        private var handler: (Request, String) -> Pair<Int, String> = { _, _ -> 500 to "" }

        fun reset() {
            requests.clear()
            bodies.clear()
            handler = { _, _ -> 500 to "" }
        }

        fun bodies(): List<String> = bodies.toList()

        fun respond(block: (Request, String) -> Pair<Int, String>) {
            handler = block
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            requests.add(request)
            bodies.add(okio.Buffer().also { request.body?.writeTo(it) }.readUtf8())

            val (status, body) = handler(request, chain.request().url.toString())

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
