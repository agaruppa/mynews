package com.jocmp.capy.news

import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.translation.LlmClient
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.LlmException
import com.jocmp.capy.translation.LlmMessage
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.languagesMatch
import kotlinx.coroutines.CancellationException

/**
 * Puts the three breaking headlines into the user's language with a single chat request.
 *
 * Nothing here throws or blocks the block: no key, no configured provider, the same language, an
 * exhausted daily budget or a provider error all return the titles untouched.
 */
class HeadlineTranslator(
    private val client: LlmClient,
    private val budget: TranslationBudget,
    private val detectLanguage: (String) -> String? = { null },
    private val hasKey: () -> Boolean = { true },
) {
    suspend fun translate(
        titles: List<String>,
        config: LlmConfig,
        target: String,
    ): List<String> {
        if (titles.isEmpty()) {
            return titles
        }

        if (!hasKey() || target.isBlank() || !config.isConfigured) {
            return titles
        }

        if (languagesMatch(detectLanguage(titles.joinToString(" ")), target)) {
            return titles
        }

        // 3B: the daily allowance is counted in characters — the headlines of one request are the
        // characters that leave the phone.
        if (!budget.tryConsume(chars = titles.sumOf { title -> title.length })) {
            CapyLog.warn("headline_translation", mapOf("error" to "budget"))
            return titles
        }

        return try {
            val completion = client.chat(
                config = config,
                messages = messages(titles, target),
                maxTokens = MAX_TOKENS,
            )

            val translated = parse(completion.content)

            if (translated.size == titles.size) {
                translated
            } else {
                CapyLog.warn(
                    "headline_translation",
                    mapOf("error" to "count", "expected" to titles.size.toString()),
                )
                titles
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            CapyLog.warn("headline_translation", mapOf("error" to e.kind.name))
            titles
        } catch (e: Exception) {
            CapyLog.warn("headline_translation", mapOf("error_type" to e::class.simpleName))
            titles
        }
    }

    private fun messages(titles: List<String>, target: String): List<LlmMessage> = listOf(
        LlmMessage(
            role = "system",
            content = "Translate news headlines into $target. " +
                "Answer with one line per headline, numbered 1., 2., 3., in the same order. " +
                "Keep names, numbers and quotes. No commentary.",
        ),
        LlmMessage(
            role = "user",
            content = titles.mapIndexed { index, title -> "${index + 1}. $title" }
                .joinToString("\n"),
        ),
    )

    private fun parse(content: String): List<String> = content
        .lines()
        .map { NUMBERING.replace(it.trim(), "").trim() }
        .filter { it.isNotEmpty() }

    companion object {
        const val MAX_TOKENS = 300

        private val NUMBERING = Regex("""^\d+[.)]\s*""")
    }
}
