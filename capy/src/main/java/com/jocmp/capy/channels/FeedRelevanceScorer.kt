package com.jocmp.capy.channels

import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.LlmMessage
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One feed the reader could add: what the account found for a domain. */
data class FeedCandidate(
    val title: String,
    val feedURL: String,
    val siteURL: String? = null,
)

/**
 * A candidate with the model's one-word reading of it. [relevant] is false both for "the model says
 * no" and for "nobody asked": a build without a key, a failed call and a broken reply all keep the
 * original order and leave [topic] null, so the caller shows the list it already had.
 */
data class RankedCandidate(
    val candidate: FeedCandidate,
    val topic: String? = null,
    val relevant: Boolean = false,
)

/**
 * M12: asks the owner's own chat model which of the found feeds are about what was asked for. One
 * call, `maxTokens` capped, and a gate on the BYOK key: without a key there is not a single request.
 *
 * A failure is not an error the reader sees — [rank] hands back the list in the order it came in,
 * as the spec requires ("the scorer silently returns the original order").
 */
class FeedRelevanceScorer(
    private val llmClient: LlmClient,
    private val configProvider: () -> LlmConfig,
    private val hasKey: () -> Boolean,
) {
    /** False when there is no key: the caller then hides the hint and never calls [rank]. */
    fun isEnabled(): Boolean = hasKey()

    suspend fun rank(query: String, candidates: List<FeedCandidate>): List<RankedCandidate> {
        val unchanged = candidates.map { RankedCandidate(candidate = it) }

        if (candidates.isEmpty() || !isEnabled()) return unchanged

        val config = configProvider()

        if (!config.isConfigured) return unchanged

        val reply = try {
            llmClient.chat(
                config = config,
                messages = listOf(LlmMessage(role = "user", content = prompt(query, candidates))),
                maxTokens = MAX_TOKENS,
            )
        } catch (e: CancellationException) {
            // A cancelled search is not a failed call: the caller cancels the coroutine when it
            // starts a new one, and it must stop here instead of writing the old list back.
            throw e
        } catch (e: Throwable) {
            CapyLog.warn("feed_relevance", mapOf("error_type" to e::class.simpleName))

            return unchanged
        }

        return merge(unchanged, parse(reply.content))
    }

    private fun prompt(query: String, candidates: List<FeedCandidate>): String {
        val lines = candidates.mapIndexed { index, candidate ->
            val site = candidate.siteURL?.takeIf { it.isNotBlank() }?.let { " (site: $it)" }.orEmpty()

            "$index. ${candidate.title} — ${candidate.feedURL}$site"
        }

        return """
            The reader asked for: "$query".
            Decide which of these RSS feeds are about that request.
            Answer with a JSON array only, one object per feed, no prose:
            [{"i":0,"topic":"two words","relevant":true}]
            ${lines.joinToString(separator = "\n")}
        """.trimIndent()
    }

    /** Keeps every candidate, puts the relevant ones first and leaves the rest in their own order. */
    private fun merge(
        candidates: List<RankedCandidate>,
        ranked: Map<Int, RawRank>,
    ): List<RankedCandidate> {
        if (ranked.isEmpty()) return candidates

        return candidates
            .mapIndexed { index, candidate ->
                val rank = ranked[index] ?: return@mapIndexed candidate

                candidate.copy(
                    topic = rank.topic?.trim()?.takeIf { it.isNotEmpty() },
                    relevant = rank.relevant ?: false,
                )
            }
            .sortedWith(compareByDescending<RankedCandidate> { it.relevant })
    }

    private fun parse(content: String): Map<Int, RawRank> {
        val array = extractArray(content) ?: return emptyMap()

        return try {
            json
                .decodeFromString<List<RawRank>>(array)
                .filter { it.i != Int.MIN_VALUE }
                .associateBy { it.i }
        } catch (e: Throwable) {
            emptyMap()
        }
    }

    private fun extractArray(content: String): String? {
        val start = content.indexOf('[')
        val end = content.lastIndexOf(']')

        if (start == -1 || end <= start) return null

        return content.substring(start, end + 1)
    }

    @Serializable
    private class RawRank(
        val i: Int = Int.MIN_VALUE,
        val topic: String? = null,
        val relevant: Boolean? = null,
    )

    private companion object {
        const val MAX_TOKENS = 300

        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }
}
