package com.jocmp.capy.translation

/**
 * One way of turning an article into the owner's language. The engine keeps its own settings — the
 * model and the endpoint for a chat model, the downloaded model for an on-device one — so the
 * caller only names the target language.
 *
 * [ArticleTranslator] is the chat-model engine; an on-device engine can be bound in its place
 * without the reader, the cache or the budget noticing.
 */
interface TranslationEngine {
    /**
     * Short, stable name of the engine. It is written into the translation cache
     * (`translation_segments.engine`, as `tag` or `tag:model`), so two engines never share a row
     * by accident.
     */
    val engineTag: String

    suspend fun translate(request: TranslationRequest): TranslationResult
}
