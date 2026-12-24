package com.jocmp.capy.translation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Reads the model's reply. Providers wrap JSON in prose or code fences, so the array between the
 * first `[` and the last `]` is good enough; anything unparseable yields an empty list and the
 * caller treats the batch as garbage.
 */
object TranslationResponseParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(content: String): List<TranslationSegment> {
        val array = extractArray(content) ?: return emptyList()

        return try {
            json
                .decodeFromString<List<RawSegment>>(array)
                .mapNotNull { raw ->
                    val html = raw.h ?: return@mapNotNull null

                    TranslationSegment(index = raw.i, html = html)
                }
        } catch (e: Throwable) {
            emptyList()
        }
    }

    private fun extractArray(content: String): String? {
        val start = content.indexOf('[')
        val end = content.lastIndexOf(']')

        if (start == -1 || end <= start) {
            return null
        }

        return content.substring(start, end + 1)
    }

    @Serializable
    private class RawSegment(
        val i: Int = Int.MIN_VALUE,
        val h: String? = null,
    )
}
