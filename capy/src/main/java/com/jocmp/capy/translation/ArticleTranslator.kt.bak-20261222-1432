package com.jocmp.capy.translation

import com.jocmp.capy.articles.AdStrip.stripAds
import com.jocmp.capy.db.Database
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.NewSegment
import com.jocmp.capy.persistence.TranslationRecords
import kotlinx.coroutines.delay
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.Locale

/**
 * A language tag as the app compares them: ISO 639-1, exactly two letters, lowercase — `en-CA` and
 * `en` are one language, `und` and a blank tag are no language at all (null).
 */
fun normalizeLanguageTag(tag: String?): String? {
    if (tag.isNullOrBlank()) return null

    val language = Locale.forLanguageTag(tag.trim()).language.lowercase(Locale.ROOT)

    return language.takeIf { it.length == 2 && it.all { letter -> letter in 'a'..'z' } }
}

/**
 * Compares normalized two-letter codes, so a regional variant is not re-translated and a tag the
 * app cannot name matches nothing and is translated.
 */
fun languagesMatch(detected: String?, target: String): Boolean {
    val left = normalizeLanguageTag(detected) ?: return false
    val right = normalizeLanguageTag(target) ?: return false

    return left == right
}

enum class TranslationError {
    NETWORK,
    UNAUTHORIZED,
    MODEL_NOT_FOUND,
    PROVIDER_LIMIT,
    SERVER,
    BUDGET,

    /** On-device translation: the local model is missing, not downloaded, or ML Kit failed. */
    LOCAL_MODEL,

    /**
     * P8a: the engine answered, but not one piece of the body came back translated — a title alone
     * is not a translated article, and the reader says so instead of offering "show original".
     */
    EMPTY_ANSWER,
}

data class TranslationRequest(
    val articleID: String,
    val title: String,
    val html: String,
    val targetLanguage: String,
    val detectedLanguage: String? = null,
    /**
     * P10: segments the caller settled by the alphabet rule before the detector ran — the journal
     * says how much of the pass was decided for free.
     */
    val skippedByAlphabet: Int = 0,
)

data class TranslationResult(
    val html: String,
    val title: String,
    val translated: Int,
    val total: Int,
    val error: TranslationError? = null,
    val requests: Int = 0,
    /**
     * P8a: the body's own count, the title left out. A translated title over an untouched body used
     * to read as a translated article; the reader needs the two numbers apart to say otherwise.
     */
    val bodyTranslated: Int = 0,
    val bodyTotal: Int = 0,
    /** P9: blocks the cache settled without a request — already in the target language, or
     * a block this engine cannot translate. Neither is counted as a translation. */
    val cachedSame: Int = 0,
    val cachedUnsupported: Int = 0,
)

/**
 * Translates an article block by block through the user's model, caching every finished block so a
 * repeat translation costs nothing and an interrupted one resumes where it stopped.
 *
 * The model and the endpoint come from [configProvider]: the engine is built once, the settings
 * panel may change them between two translations.
 */
class ArticleTranslator(
    database: Database,
    private val llmClient: LlmClient,
    private val budget: TranslationBudget,
    private val configProvider: () -> LlmConfig,
    private val now: () -> Long = { System.currentTimeMillis() },
) : TranslationEngine {
    private val records = TranslationRecords(database)

    override val engineTag: String
        get() = TAG

    override suspend fun translate(request: TranslationRequest): TranslationResult {
        val segments = HtmlSegments.parse(html = request.html.stripAds(), title = request.title)

        if (languagesMatch(request.detectedLanguage, request.targetLanguage)) {
            // P9: the blocks are already in the target language, and that is a fact about this
            // engine's cache too: every block of the article is written down as SAME_LANGUAGE with
            // its own text, in one transaction, so a later pass reads the answer instead of running
            // the check again. Nothing is translated here and nothing is spent.
            records.upsertAll(
                targetLanguage = request.targetLanguage,
                articleID = request.articleID,
                engine = TAG,
                segments = segments.segments.map { segment ->
                    NewSegment(
                        sourceHash = fragmentHash(segment.html),
                        translatedHTML = segment.html,
                        status = TranslationSegmentStatus.SAME_LANGUAGE,
                    )
                },
                createdAt = now(),
            )

            return TranslationResult(
                html = request.html,
                title = request.title,
                translated = 0,
                total = segments.segments.size,
                requests = 0,
            )
        }

        val session = Session(
            request = request,
            records = records,
            budget = budget,
            now = now,
            client = llmClient.withReadTimeout(READ_TIMEOUT_SECONDS),
            config = configProvider(),
        )

        return session.run(segments)
    }

    private class Session(
        private val request: TranslationRequest,
        private val records: TranslationRecords,
        private val budget: TranslationBudget,
        private val now: () -> Long,
        private val client: LlmClient,
        private val config: LlmConfig,
    ) {
        private val translations = mutableMapOf<Int, String>()
        private var requests = 0
        private var batches = 0
        private var error: TranslationError? = null

        /** P9: blocks the cache closed — no detector, no request, nothing spent. */
        private var cachedSame = 0
        private var cachedUnsupported = 0

        /** The cache key's engine part: one row per engine, never one engine's answer over another. */
        private val engine = TAG

        suspend fun run(segments: HtmlSegments): TranslationResult {
            val missing = fillFromCache(segments)

            if (missing.isNotEmpty()) {
                translateMissing(missing)
            }

            val merged = segments.merge(translations)

            CapyLog.info(
                "article_translation",
                mapOf(
                    "article_id" to request.articleID,
                    "translated" to translations.size,
                    "total" to segments.segments.size,
                    "requests" to requests,
                    "cached_same" to cachedSame,
                    "cached_unsupported" to cachedUnsupported,
                    "skipped_by_alphabet" to request.skippedByAlphabet,
                    // P10: no language could be named for this text, so it was sent anyway and the
                    // model's answer decides — the chat model returns a segment already in the
                    // target language untouched.
                    "sent_undetected" to (request.detectedLanguage == null),
                    "error" to error?.name,
                )
            )

            return TranslationResult(
                html = merged.html,
                title = merged.title,
                translated = translations.size,
                total = segments.segments.size,
                error = error,
                requests = requests,
                bodyTranslated = translations.keys.count { it != HtmlSegments.TITLE_INDEX },
                bodyTotal = segments.segments.count { it.index != HtmlSegments.TITLE_INDEX },
                cachedSame = cachedSame,
                cachedUnsupported = cachedUnsupported,
            )
        }

        private suspend fun fillFromCache(segments: HtmlSegments): List<TranslationSegment> {
            val segmentsToTranslate = segments.segments
            val hashes = segmentsToTranslate.associateWith { fragmentHash(it.html) }
            val cached = records.findSegments(
                sourceHashes = hashes.values.distinct(),
                targetLanguage = request.targetLanguage,
                engine = TAG,
            )

            val missing = mutableListOf<TranslationSegment>()

            segmentsToTranslate.forEach { segment ->
                val hit = hashes[segment]?.let(cached::get)

                when (hit?.status) {
                    // P9: the cache has already settled this block without translating it — it is
                    // in the target language, or this engine cannot translate it. Either way the
                    // block is answered here, the engine is not asked, and the block keeps its own
                    // words in the article.
                    TranslationSegmentStatus.SAME_LANGUAGE -> cachedSame++
                    TranslationSegmentStatus.UNSUPPORTED -> cachedUnsupported++
                    TranslationSegmentStatus.OK -> translations[segment.index] = hit.translatedHTML
                    null -> missing.add(segment)
                }
            }

            return missing
        }

        private suspend fun translateMissing(missing: List<TranslationSegment>) {
            val queue = ArrayDeque(
                batches(missing).map { Work(batch = it, allowSplit = true) }
            )

            while (queue.isNotEmpty() && error == null) {
                val work = queue.removeFirst()

                if (work.allowSplit) {
                    if (batches >= MAX_BATCHES) {
                        CapyLog.warn("article_translation_capped", mapOf("batches" to "$MAX_BATCHES"))
                        return
                    }

                    batches++
                }

                var outcome = send(work.batch)

                if (outcome is Outcome.Retry) {
                    delay(RETRY_DELAY_MS)
                    outcome = send(work.batch)
                }

                when (outcome) {
                    is Outcome.Fatal -> error = outcome.error
                    is Outcome.Retry -> error = TranslationError.SERVER
                    is Outcome.Success -> store(work.batch, outcome.values)
                    is Outcome.Split -> {
                        store(work.batch, outcome.values)

                        if (!work.allowSplit) {
                            return
                        }

                        split(outcome.missing).forEach { part ->
                            queue.addLast(Work(batch = part, allowSplit = false))
                        }
                    }
                }
            }
        }

        private suspend fun send(batch: List<TranslationSegment>): Outcome {
            // 3B: the allowance is counted in characters, and it is spent per request that really
            // leaves the phone — on the blocks of this batch, which are the ones the cache did not
            // already answer. Nothing is handed back when the batch fails: it was sent.
            if (!budget.tryConsume(chars = batch.sumOf { segment -> segment.html.length })) {
                return Outcome.Fatal(TranslationError.BUDGET)
            }

            requests++

            val completion = try {
                client.chat(
                    config = config,
                    messages = listOf(
                        LlmMessage(role = "system", content = systemPrompt()),
                        LlmMessage(role = "user", content = userPrompt(batch)),
                    ),
                )
            } catch (e: LlmException) {
                return when (e.kind) {
                    LlmErrorKind.UNAUTHORIZED -> Outcome.Fatal(TranslationError.UNAUTHORIZED)
                    LlmErrorKind.MODEL_NOT_FOUND -> Outcome.Fatal(TranslationError.MODEL_NOT_FOUND)
                    LlmErrorKind.PROVIDER_LIMIT -> Outcome.Fatal(TranslationError.PROVIDER_LIMIT)
                    LlmErrorKind.UNREACHABLE -> Outcome.Fatal(TranslationError.NETWORK)
                    LlmErrorKind.SERVER_ERROR, LlmErrorKind.LENGTH -> Outcome.Retry
                }
            }

            return classify(completion.content, batch)
        }

        private fun classify(content: String, batch: List<TranslationSegment>): Outcome {
            val parsed = TranslationResponseParser.parse(content)

            if (parsed.isEmpty()) {
                return Outcome.Retry
            }

            val byIndex = parsed.associateBy { it.index }
            val values = mutableMapOf<Int, String>()

            batch.forEach { segment ->
                val candidate = byIndex[segment.index] ?: return@forEach

                values[segment.index] = HtmlSegments.sanitize(
                    sourceHtml = segment.html,
                    translatedHtml = candidate.html,
                )
            }

            val missing = batch.filterNot { values.containsKey(it.index) }

            return if (missing.isEmpty()) {
                Outcome.Success(values)
            } else {
                Outcome.Split(values = values, missing = missing)
            }
        }

        private suspend fun store(
            batch: List<TranslationSegment>,
            values: Map<Int, String>,
        ) {
            val written = mutableListOf<NewSegment>()

            batch.forEach { segment ->
                val translated = values[segment.index] ?: return@forEach

                translations[segment.index] = translated

                written.add(
                    NewSegment(
                        sourceHash = fragmentHash(segment.html),
                        translatedHTML = translated,
                    )
                )
            }

            // P9: one transaction per batch — a pass never leaves half a batch in the cache.
            records.upsertAll(
                targetLanguage = request.targetLanguage,
                articleID = request.articleID,
                engine = engine,
                segments = written,
                createdAt = now(),
            )
        }

        private fun systemPrompt(): String {
            val language = languageName(request.targetLanguage)

            // P8a: a segment is the text of one text node, so the answer is words, not markup.
            // P10: a segment already in the target language comes back as it went in — a name, a
            // brand, an abbreviation is not a word to translate, and the next pass learns the
            // language of the text from an answer that changed nothing.
            return "Translate each `h` into $language. Output language MUST be $language. " +
                "If a segment is already in $language, return it unchanged: do not translate " +
                "names, brands or abbreviations. " +
                "`h` is plain text: answer with plain text, no HTML tags and no attributes. " +
                "Reply with JSON array `[{\"i\":0,\"h\":\"…\"}]` only."
        }

        private fun userPrompt(batch: List<TranslationSegment>): String = buildJsonObject {
            put("target", request.targetLanguage)
            putJsonArray("segments") {
                batch.forEach { segment ->
                    add(
                        buildJsonObject {
                            put("i", segment.index)
                            put("h", segment.html)
                        }
                    )
                }
            }
        }.toString()

        private fun languageName(language: String): String {
            val locale = Locale.forLanguageTag(language)

            val name = locale.getDisplayName(Locale.ENGLISH)

            return if (name.isBlank()) language else "$name ($language)"
        }
    }

    private sealed class Outcome {
        data class Success(val values: Map<Int, String>) : Outcome()

        data class Split(
            val values: Map<Int, String>,
            val missing: List<TranslationSegment>,
        ) : Outcome()

        data object Retry : Outcome()

        data class Fatal(val error: TranslationError) : Outcome()
    }

    private data class Work(
        val batch: List<TranslationSegment>,
        val allowSplit: Boolean,
    )

    companion object {
        /** Written into the cache, so a block translated by the model is never served as on-device. */
        const val TAG = "llm"

        internal const val MAX_CHARS_PER_BATCH = 6000
        internal const val MAX_SEGMENTS_PER_BATCH = 40
        internal const val MAX_BATCHES = 15
        internal const val READ_TIMEOUT_SECONDS = 90L
        private const val RETRY_DELAY_MS = 2000L

        /**
         * Packs blocks into requests of at most [MAX_SEGMENTS_PER_BATCH] blocks and
         * [MAX_CHARS_PER_BATCH] source characters.
         */
        internal fun batches(segments: List<TranslationSegment>): List<List<TranslationSegment>> {
            val result = mutableListOf<List<TranslationSegment>>()
            val current = mutableListOf<TranslationSegment>()
            var characters = 0

            segments.forEach { segment ->
                val length = segment.html.length

                val isFull = current.size >= MAX_SEGMENTS_PER_BATCH ||
                    characters + length > MAX_CHARS_PER_BATCH

                if (current.isNotEmpty() && isFull) {
                    result.add(current.toList())
                    current.clear()
                    characters = 0
                }

                current.add(segment)
                characters += length
            }

            if (current.isNotEmpty()) {
                result.add(current.toList())
            }

            return result
        }

        internal fun split(segments: List<TranslationSegment>): List<List<TranslationSegment>> {
            if (segments.size < 2) {
                return listOf(segments)
            }

            val middle = (segments.size + 1) / 2

            return listOf(segments.take(middle), segments.drop(middle))
        }
    }
}
