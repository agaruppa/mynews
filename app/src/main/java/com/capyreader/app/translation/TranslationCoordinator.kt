package com.capyreader.app.translation

import com.capyreader.app.preferences.TranslationEngineOption
import com.jocmp.capy.articles.AdStrip.stripAds
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.translation.HtmlSegments
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Why the engine the owner picked did not translate, and what the reader is told instead.
 */
enum class FallbackReason {
    /** The network, a timeout, a 429/403 refusal, or the fuse of the online engine is open. */
    UNAVAILABLE,

    /** The daily character allowance is spent. */
    BUDGET,

    /** The chat model has no key, or the provider would not take it. */
    CONFIGURATION,

    /** The on-device model is not downloaded. */
    LOCAL_MODEL,

    /** The engine answered, but not with a translation. */
    OTHER,
    ;

    companion object {
        fun of(error: TranslationError?): FallbackReason = when (error) {
            TranslationError.BUDGET -> BUDGET
            TranslationError.UNAUTHORIZED, TranslationError.MODEL_NOT_FOUND -> CONFIGURATION
            TranslationError.LOCAL_MODEL -> LOCAL_MODEL
            TranslationError.EMPTY_ANSWER -> OTHER
            TranslationError.NETWORK, TranslationError.PROVIDER_LIMIT, TranslationError.SERVER, null ->
                UNAVAILABLE
        }
    }
}

/**
 * What one translation pass came to: the article as it should be shown, which engine produced it,
 * and why a stand-in engine had to.
 */
data class TranslationOutcome(
    val result: TranslationResult,
    /** The engine that translated the text now on screen; null when the article stayed original. */
    val engineTag: String? = null,
    /** Why the engine the owner picked did not do the work. Null when it did. */
    val reason: FallbackReason? = null,
) {
    /** True when a stand-in engine translated the article because the picked one refused. */
    val standsIn: Boolean
        get() = reason != null && engineTag != null && result.translated > 0
}

/**
 * The one door every article translation goes through, so a translation can never simply vanish.
 *
 * The chain, first engine that answers stops the rest:
 * 1. the engine the owner picked (read through [TranslationEngines.resolve]);
 * 2. the other online engine of the Google/LLM pair;
 * 3. the on-device engine, when this build has one;
 * 4. the original: the source text comes back with "no translation" and no error.
 *
 * A refusal is a network failure, a timeout, 429/403, an open fuse, a 5xx, a chat model with no key
 * or with a rejected one, a spent daily allowance, an answer that carries no translation, and an
 * on-device model that is not downloaded. An empty body and a text already in the target language
 * are not refusals: there is nothing to translate.
 *
 * Two promises make the chain worth having:
 * - a refused engine is not asked again while this coordinator lives (`refused`), so the second pass
 *   over the same article goes straight to the stand-in instead of waiting for the fuse to expire;
 * - the work is not thrown away: an engine that answered only part of the article keeps what it
 *   translated, and the next engine fills in the rest ([merge]).
 *
 * Every engine writes its own rows into `translation_segments` under its own tag, so a block
 * translated by the stand-in is never later served as Google's.
 */
class TranslationCoordinator(
    private val engines: TranslationEngines,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val passMillis: Long = PASS_LIMIT_MILLIS,
    private val refusalTtlMillis: Long = REFUSAL_TTL_MILLIS,
) {
    /**
     * Refusals of this session: an engine that said no is not asked again until the refusal expires
     * ([REFUSAL_TTL_MILLIS]) or is forgotten. 0.5.36: a refusal used to stand for the life of the
     * coordinator, and the coordinator lives as long as the article screen does — one 429 or one
     * timeout on the chat model sent every later passage of the session to the next engine, and a
     * stand-in engine stayed in its place with no way back but leaving the screen.
     */
    private val refused = ConcurrentHashMap<String, Refusal>()

    /**
     * Why [option] stands refused right now, or null while it is trusted. An expired refusal is
     * dropped as it is read ([forgetExpired]).
     */
    fun refusal(option: TranslationEngineOption): FallbackReason? {
        val refusal = refused[option.id] ?: return null

        if (clock() < refusal.expiresAt) return refusal.reason

        refused.remove(option.id, refusal)

        return null
    }

    /** Forgets every refusal — a fresh start, and the only way back to the picked engine. */
    fun forgetRefusals() {
        refused.clear()
    }

    /** Forgets the refusals whose time is up; called before a pass so the map never grows stale. */
    fun forgetExpired() {
        val now = clock()

        refused.entries.removeIf { (_, refusal) -> now >= refusal.expiresAt }
    }

    /** Writes a refusal down, with its own deadline. */
    private fun refuse(option: TranslationEngineOption, reason: FallbackReason) {
        refused[option.id] = Refusal(reason = reason, expiresAt = clock() + refusalTtlMillis)
    }

    /** One engine's refusal and the moment it stops counting. */
    private data class Refusal(val reason: FallbackReason, val expiresAt: Long)

    /**
     * Translates [request] through the chain, never longer than [passMillis] in total.
     *
     * [ready] answers whether an engine can be asked at all — the chat model without a key is not.
     */
    suspend fun translate(
        requested: TranslationEngineOption,
        request: TranslationRequest,
        ready: (TranslationEngineOption) -> Boolean = { true },
    ): TranslationOutcome {
        val chain = engines.chain(requested)

        if (chain.isEmpty()) {
            return original(request = request, reason = null)
        }

        forgetExpired()

        val deadline = clock() + passMillis
        val source = HtmlSegments.parse(html = request.html.stripAds(request.cleanup), title = request.title)
        val merged = LinkedHashMap<Int, String>()

        var reason: FallbackReason? = null
        var producer: String? = null
        var requests = 0

        for ((option, engine) in chain) {
            refusal(option)?.let { known ->
                reason = reason ?: known
                continue
            }

            if (!ready(option)) {
                refuse(option, FallbackReason.CONFIGURATION)
                reason = reason ?: FallbackReason.CONFIGURATION
                continue
            }

            val remaining = deadline - clock()

            if (remaining <= 0) {
                reason = reason ?: FallbackReason.UNAVAILABLE
                break
            }

            val answer = withTimeoutOrNull(remaining) {
                try {
                    engine.translate(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CapyLog.warn(
                        "translation_chain",
                        mapOf(
                            "stage" to "engine",
                            "engine" to engine.engineTag,
                            "error_type" to e::class.simpleName.orEmpty(),
                        )
                    )

                    null
                }
            }

            if (answer == null) {
                // The engine hung or threw: the pass goes on without it, and this session knows not
                // to wait for it again.
                refuse(option, FallbackReason.UNAVAILABLE)
                reason = reason ?: FallbackReason.UNAVAILABLE
                continue
            }

            requests += answer.requests

            if (answer.error == null && answer.translated == 0) {
                // Nothing to translate: the blocks are already in the target language, or the body
                // is empty. Not a refusal — the article is simply what it is.
                return TranslationOutcome(
                    result = answer,
                    engineTag = engine.engineTag,
                    reason = null,
                )
            }

            val translated = merge(source = source, answer = answer)

            if (translated.isEmpty()) {
                val why = FallbackReason.of(answer.error)
                refuse(option, why)
                reason = reason ?: why
                continue
            }

            producer = engine.engineTag
            translated.forEach { (index, html) -> merged.putIfAbsent(index, html) }

            if (answer.error == null) {
                return TranslationOutcome(
                    result = mergedResult(
                        source = source,
                        merged = merged,
                        requests = requests,
                        error = null,
                    ),
                    engineTag = producer,
                    reason = reason,
                )
            }

            // A part of the article went through and the rest did not: the refusal stands, and the
            // next engine of the chain fills in the blocks that are still missing.
            val why = FallbackReason.of(answer.error)
            refuse(option, why)
            reason = reason ?: why
        }

        if (merged.isEmpty()) {
            return original(request = request, reason = reason, total = source.segments.size)
        }

        CapyLog.info(
            "translation_chain",
            mapOf(
                "article_id" to request.articleID,
                "requested" to requested.id,
                "engine" to producer.orEmpty(),
                "translated" to merged.count { it.value.isNotEmpty() }.toString(),
                "total" to source.segments.size.toString(),
                // 0.5.42: blocks the engine called "not part of the article" and the chain left out.
                "dropped" to merged.count { it.value.isEmpty() }.toString(),
                "reason" to reason?.name,
            )
        )

        return TranslationOutcome(
            result = mergedResult(source = source, merged = merged, requests = requests, error = null),
            engineTag = producer,
            reason = reason,
        )
    }

    private fun original(
        request: TranslationRequest,
        reason: FallbackReason?,
        total: Int = 0,
    ) = TranslationOutcome(
        result = TranslationResult(
            html = request.html,
            title = request.title,
            translated = 0,
            total = total,
            error = null,
            requests = 0,
        ),
        engineTag = null,
        reason = reason,
    )

    /**
     * What one engine's answer really translated, block by block. Both engines of the chain lay the
     * text out through the same [HtmlSegments], so a block that comes back with new words is a block
     * that was translated; a block that comes back as it went is not counted twice.
     *
     * 0.5.42: the chat model may leave blocks out of the article altogether — an advert, a
     * "subscribe" box — and says which in [TranslationResult.dropped]. The answer's html no longer
     * holds them, so the answer is paired with the source in the order of the article instead of by
     * index: the blocks the engine kept against the blocks it was given, one for one. Each block it
     * dropped is handed back here as an empty answer, which is what [HtmlSegments.merge] takes a
     * block out for.
     */
    private fun merge(source: HtmlSegments, answer: TranslationResult): Map<Int, String> {
        if (answer.translated == 0) return emptyMap()

        val translated = HtmlSegments.parse(html = answer.html, title = answer.title)

        val sourceBody = source.segments.filter { it.index != HtmlSegments.TITLE_INDEX }
        val dropped = answer.dropped
            .filter { index -> index != HtmlSegments.TITLE_INDEX && sourceBody.any { it.index == index } }
            .toSet()

        val kept = sourceBody.filterNot { it.index in dropped }
        val answerBody = translated.segments.filter { it.index != HtmlSegments.TITLE_INDEX }

        // A block left out of the answer's html is one fewer block of the body; anything else than
        // that is not an answer this chain can lay over the source — the same check the whole-answer
        // comparison used to make.
        if (answerBody.size != kept.size) return emptyMap()

        val result = LinkedHashMap<Int, String>()

        val sourceTitle = source.segments.firstOrNull { it.index == HtmlSegments.TITLE_INDEX }
        val answerTitle = translated.segments.firstOrNull { it.index == HtmlSegments.TITLE_INDEX }

        if (sourceTitle != null && answerTitle != null && answerTitle.html != sourceTitle.html) {
            result[HtmlSegments.TITLE_INDEX] = answerTitle.html
        }

        kept.forEachIndexed { position, segment ->
            val text = answerBody.getOrNull(position)?.html ?: return@forEachIndexed

            if (text != segment.html) result[segment.index] = text
        }

        dropped.forEach { index -> result[index] = "" }

        return result
    }

    private fun mergedResult(
        source: HtmlSegments,
        merged: Map<Int, String>,
        requests: Int,
        error: TranslationError?,
    ): TranslationResult {
        val segments = source.merge(merged)

        return TranslationResult(
            html = segments.html,
            title = segments.title,
            // 0.5.42: a block the model left out is not a translated block — it is counted in
            // `dropped`, and the html above no longer holds it.
            translated = merged.count { it.value.isNotEmpty() },
            total = source.segments.size,
            error = error,
            requests = requests,
            bodyTranslated = merged.count {
                it.key != HtmlSegments.TITLE_INDEX && it.value.isNotEmpty()
            },
            bodyTotal = source.segments.count { it.index != HtmlSegments.TITLE_INDEX },
            dropped = merged.filterValues { it.isEmpty() }.keys.toSet(),
        )
    }

    companion object {
        /**
         * The whole pass — every engine of the chain together — may not take longer than this.
         *
         * 0.5.37: three minutes, not one. The article pass keeps four requests in flight at a time
         * over batches of two thousand characters, and a long article of ten or more batches needs
         * more than a minute of the model's own seconds; the old limit cut such a pass mid-way and
         * sent the rest of the article to the next engine of the chain. The per-request bound is
         * inside the engines themselves (the chat model reads one request with a thirty-second
         * timeout since 0.5.37, Google with its own twelve seconds), so the pass is still bounded —
         * at the pass level, and at the level of every request it makes.
         */
        const val PASS_LIMIT_MILLIS = 180_000L

        /** How long an engine's refusal counts before the engine is asked again: ten minutes. */
        const val REFUSAL_TTL_MILLIS = 10 * 60_000L
    }
}
