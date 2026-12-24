package com.jocmp.capy.translation

import com.jocmp.capy.common.await
import com.jocmp.capy.logging.CapyLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

data class LlmConfig(
    val endpoint: String,
    val model: String,
) {
    val isConfigured: Boolean
        get() = normalizeEndpoint(endpoint).isNotEmpty() && model.isNotBlank()
}

data class LlmMessage(
    val role: String,
    val content: String,
)

data class ChatCompletion(
    val content: String,
    val finishReason: String? = null,
)

/**
 * Turns whatever the owner typed into a base URL that `GET /models` and `POST /chat/completions`
 * can be appended to: a bare host gets `https://`, a pasted `/chat/completions` and trailing slashes
 * are dropped, and a path without a `v1` segment gets `/v1`. So `DeepSeek.com`,
 * `https://api.deepseek.com/v1/`, `…/v1/chat/completions` and `https://api.deepseek.com/v1` all
 * address the same provider, while `https://api.groq.com/openai/v1` and
 * `https://openrouter.ai/api/v1` are left alone.
 */
fun normalizeEndpoint(raw: String): String {
    var value = raw.trim()

    if (value.isEmpty()) {
        return ""
    }

    if (!value.contains(SCHEME_SEPARATOR)) {
        value = "https://$value"
    }

    while (value.endsWith("/")) {
        value = value.dropLast(1)
    }

    if (value.endsWith(CHAT_COMPLETIONS_PATH)) {
        value = value.removeSuffix(CHAT_COMPLETIONS_PATH)
    }

    while (value.endsWith("/")) {
        value = value.dropLast(1)
    }

    if (!hasVersionSegment(value)) {
        value = "$value$VERSION_PATH"
    }

    return value
}

/**
 * True when the part after the host already carries a `v1` path segment, which means the address is
 * already versioned and must not get a second one.
 */
private fun hasVersionSegment(value: String): Boolean {
    val path = value
        .substringAfter(SCHEME_SEPARATOR, missingDelimiterValue = "")
        .substringAfter("/", missingDelimiterValue = "")

    return path.split("/").any { it == VERSION_PATH.removePrefix("/") }
}

private const val CHAT_COMPLETIONS_PATH = "/chat/completions"
private const val MODELS_PATH = "/models"
private const val VERSION_PATH = "/v1"
private const val SCHEME_SEPARATOR = "://"
private val JSON = "application/json; charset=utf-8".toMediaType()

/**
 * Minimal OpenAI-compatible client: two calls, no Retrofit interface and no response_format, since
 * not every provider supports it.
 */
class LlmClient(
    private val client: OkHttpClient,
    private val apiKey: () -> String?,
) {
    fun withReadTimeout(seconds: Long): LlmClient = LlmClient(
        client = client.newBuilder().readTimeout(seconds, TimeUnit.SECONDS).build(),
        apiKey = apiKey,
    )

    /**
     * Sequential probe: `GET /models` first; if the provider has no model list, a one-token
     * `chat/completions` call decides whether the endpoint, key and model actually work.
     */
    suspend fun check(config: LlmConfig): ConnectionStatus {
        val base = normalizeEndpoint(config.endpoint)

        if (base.isEmpty() || config.model.isBlank()) {
            return ConnectionStatus.Failure(LlmErrorKind.UNREACHABLE)
        }

        return try {
            val response = client.newCall(modelsRequest(base)).await()

            response.use { it ->
                when {
                    it.isSuccessful -> {
                        val ids = parseModelIDs(it.bodyString())

                        if (ids.contains(config.model)) {
                            ConnectionStatus.Working
                        } else {
                            probe(base, config)
                        }
                    }

                    it.code == 401 || it.code == 403 -> failure(LlmErrorKind.UNAUTHORIZED, it.code)
                    it.code == 404 || it.code == 405 || it.code == 400 -> probe(base, config)
                    it.code == 429 -> failure(LlmErrorKind.PROVIDER_LIMIT, it.code)
                    else -> failure(LlmErrorKind.SERVER_ERROR, it.code)
                }
            }
        } catch (e: IOException) {
            CapyLog.warn("llm_check", mapOf("error_type" to e::class.simpleName))
            failure(LlmErrorKind.UNREACHABLE)
        }
    }

    /**
     * Single chat completion. Throws [LlmException] for transport and HTTP failures so the caller can
     * decide between stop, retry and split.
     */
    suspend fun chat(
        config: LlmConfig,
        messages: List<LlmMessage>,
        maxTokens: Int? = null,
    ): ChatCompletion {
        val base = normalizeEndpoint(config.endpoint)

        val payload = buildJsonObject {
            put("model", config.model)
            put("temperature", 0)
            putJsonArray("messages") {
                messages.forEach { message ->
                    add(
                        buildJsonObject {
                            put("role", message.role)
                            put("content", message.content)
                        }
                    )
                }
            }
            maxTokens?.let { put("max_tokens", it) }
        }

        val request = requestBuilder("$base$CHAT_COMPLETIONS_PATH")
            .post(payload.toString().toRequestBody(JSON))
            .build()

        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            throw LlmException(LlmErrorKind.UNREACHABLE, cause = e)
        }

        response.use { it ->
            val body = it.bodyString()

            if (!it.isSuccessful) {
                throw LlmException(kindFor(it.code, body), it.code)
            }

            return parseCompletion(body)
        }
    }

    /**
     * Optional model list for the settings picker: `GET /models` and the ids it returns. Any
     * failure (no such endpoint, a rejected key, no network) is `null` — the picker then keeps the
     * provider's built-in models. The translation protocol does not depend on this call.
     */
    suspend fun listModels(endpoint: String): List<String>? {
        val base = normalizeEndpoint(endpoint)

        if (base.isEmpty()) return null

        return try {
            val response = client.newCall(modelsRequest(base)).await()

            response.use { it ->
                if (!it.isSuccessful) return null

                parseModelIDs(it.bodyString()).takeIf { ids -> ids.isNotEmpty() }
            }
        } catch (e: IOException) {
            CapyLog.warn("llm_list_models", mapOf("error_type" to e::class.simpleName))
            null
        }
    }

    private suspend fun probe(base: String, config: LlmConfig): ConnectionStatus {
        val payload = buildJsonObject {
            put("model", config.model)
            put("temperature", 0)
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", "ping")
                    }
                )
            }
            put("max_tokens", 1)
        }

        val request = requestBuilder("$base$CHAT_COMPLETIONS_PATH")
            .post(payload.toString().toRequestBody(JSON))
            .build()

        return try {
            val response = client.newCall(request).await()

            response.use { it ->
                when {
                    it.isSuccessful -> ConnectionStatus.Working
                    it.code == 401 || it.code == 403 -> failure(LlmErrorKind.UNAUTHORIZED, it.code)
                    it.code == 429 -> failure(LlmErrorKind.PROVIDER_LIMIT, it.code)
                    it.code == 400 || it.code == 404 -> {
                        val body = it.bodyString()

                        if (body.contains("model", ignoreCase = true)) {
                            failure(LlmErrorKind.MODEL_NOT_FOUND, it.code)
                        } else {
                            failure(LlmErrorKind.SERVER_ERROR, it.code)
                        }
                    }

                    else -> failure(LlmErrorKind.SERVER_ERROR, it.code)
                }
            }
        } catch (e: IOException) {
            failure(LlmErrorKind.UNREACHABLE)
        }
    }

    private fun modelsRequest(base: String): Request = requestBuilder("$base$MODELS_PATH")
        .get()
        .build()

    private fun requestBuilder(url: String): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")

        apiKey()?.takeIf { it.isNotBlank() }?.let { key ->
            builder.header("Authorization", "Bearer $key")
        }

        return builder
    }

    private fun failure(kind: LlmErrorKind, code: Int = 0) = ConnectionStatus.Failure(kind, code)

    private fun kindFor(code: Int, body: String): LlmErrorKind = when (code) {
        401, 403 -> LlmErrorKind.UNAUTHORIZED
        429 -> LlmErrorKind.PROVIDER_LIMIT
        400, 404 -> if (body.contains("model", ignoreCase = true)) {
            LlmErrorKind.MODEL_NOT_FOUND
        } else {
            LlmErrorKind.SERVER_ERROR
        }

        else -> LlmErrorKind.SERVER_ERROR
    }

    private fun parseCompletion(body: String): ChatCompletion {
        val choices = try {
            Json
                .parseToJsonElement(body)
                .jsonObject["choices"]
                ?.jsonArray
                ?: return ChatCompletion("", null)
        } catch (e: Throwable) {
            return ChatCompletion("", null)
        }

        val first = choices.firstOrNull()?.jsonObject ?: return ChatCompletion("", null)

        val content = first["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            ?: first["message"]?.jsonObject?.get("content")?.toString().orEmpty()

        val finishReason = first["finish_reason"]?.jsonPrimitive?.contentOrNull

        return ChatCompletion(content = content, finishReason = finishReason)
    }

    private fun parseModelIDs(body: String): List<String> {
        return try {
            Json
                .parseToJsonElement(body)
                .jsonObject["data"]
                ?.jsonArray
                ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
                ?: emptyList()
        } catch (e: Throwable) {
            emptyList()
        }
    }

    private fun Response.bodyString(): String = try {
        body.string()
    } catch (e: IOException) {
        ""
    }
}
