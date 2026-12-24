package com.capyreader.app.translation

import com.jocmp.capy.articles.AdStrip.stripAds
import com.jocmp.capy.db.Database
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.NewSegment
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.HtmlSegments
import com.jocmp.capy.translation.SentenceChunker
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import com.jocmp.capy.translation.TranslationSegment
import com.jocmp.capy.translation.TranslationSegmentStatus
import com.jocmp.capy.translation.UnlimitedTranslationBudget
import com.jocmp.capy.translation.fragmentHash
import com.jocmp.capy.translation.languagesMatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** One answer of the endpoint: the status it came with and the body it carried. */
data class GoogleAnswer(
    val code: Int,
    val body: String = "",
) {
    val isOk: Boolean
        get() = code in 200..299

    /** Google says "too many requests" (429) or "not for you" (403): back off, then give up. */
    val isRefusal: Boolean
        get() = code == 429 || code == 403
}

/**
 * One round trip to the endpoint, cut out of the engine so that the throttle, the single retry and
 * the breaker can be exercised without a network.
 */
fun interface GoogleTransport {
    suspend fun send(query: String, sourceLanguage: String, targetLanguage: String): GoogleAnswer
}

/**
 * The real request: `POST https://translate.googleapis.com/translate_a/single` with a form body of
 * `client=gtx&dt=t&sl=…&tl=…&q=…`. The endpoint is unauthenticated — there is no key to leak and no
 * account to spend — so the browser user agent is the only thing it is asked for.
 *
 * The client handed in is the app's own, and only a copy of it is used here: the call gets a
 * ceiling of its own ([GoogleGtxEngine.REQUEST_TIMEOUT_MILLIS]) so that a Google pass cannot hang
 * for the thirty seconds a feed fetch is allowed, while feeds keep the client they had.
 */
class OkHttpGoogleTransport(client: OkHttpClient) : GoogleTransport {
    private val callClient = client.newBuilder()
        .callTimeout(GoogleGtxEngine.REQUEST_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .build()

    /** Read by the test that the copy carries the engine's own ceiling, not the client's. */
    internal val callTimeoutMillis: Long
        get() = callClient.callTimeoutMillis.toLong()

    override suspend fun send(
        query: String,
        sourceLanguage: String,
        targetLanguage: String,
    ): GoogleAnswer = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("client", GoogleGtxEngine.CLIENT)
            .add("dt", "t")
            .add("sl", sourceLanguage)
            .add("tl", targetLanguage)
            .add("q", query)
            .build()

        val request = Request.Builder()
            .url(GoogleGtxEngine.ENDPOINT)
            .header("User-Agent", GoogleGtxEngine.USER_AGENT)
            .post(form)
            .build()

        callClient.newCall(request).execute().use { response ->
            GoogleAnswer(code = response.code, body = response.body?.string().orEmpty())
        }
    }
}

/**
 * One request at a time for the whole app, and a pause of [gapMillis] between two of them: the
 * endpoint is not the owner's, and a burst of a hundred blocks is what gets a phone's address
 * refused. [now] and [sleep] are injected so the rule can be checked on a clock a test moves.
 *
 * The lock covers the slot and nothing else: the wait for the pace is worked out and spent under
 * it, the call itself goes out after the lock is released. Holding the lock across the request
 * would let one answer that hangs stop every other article and every headline behind it.
 */
class GoogleThrottle(
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val gapMillis: Long = GoogleGtxEngine.GAP_MILLIS,
) {
    private val lock = Mutex()
    private var lastSentAt: Long? = null

    suspend fun <T> run(block: suspend () -> T): T {
        awaitSlot()

        return block()
    }

    /** The pace, and the stamp of the request about to leave: the only part kept under the lock. */
    private suspend fun awaitSlot() = lock.withLock {
        val last = lastSentAt

        if (last != null) {
            val wait = last + gapMillis - now()

            if (wait > 0) {
                sleep(wait)
            }
        }

        lastSentAt = now()
    }
}

/**
 * The fuse: after a second refusal from Google every request answers "unavailable" without touching
 * the network for [openMillis]. An open fuse is read, never waited on — the coordinator moves on to
 * the next engine instead of hanging on an address that is being throttled.
 *
 * The deadline is an [AtomicLong] because the fuse is opened from one thread (the pass that was
 * refused) and read from another (the headline pass, the next article): a plain `var` lets the
 * reader keep seeing the closed value on a device with weak ordering between its cores.
 */
class GoogleBreaker(
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val openMillis: Long = GoogleGtxEngine.FUSE_MILLIS,
) {
    private val openUntil = AtomicLong(CLOSED)

    fun isOpen(): Boolean = now() < openUntil.get()

    fun open() {
        openUntil.set(now() + openMillis)
    }

    /** Closes the fuse after a request that went through. */
    fun close() {
        openUntil.set(CLOSED)
    }

    private companion object {
        /** No deadline at all: a value no clock of this engine can be below. */
        const val CLOSED = Long.MIN_VALUE
    }
}

/**
 * Google's answer is a nested array: `[[["перевод","оригинал",…],…],…]`. Every piece of the
 * translation is `[0][i][0]` and the pieces, joined in order, are the text. Anything else — an
 * empty body, a shape this build does not know, a JSON syntax error — is no answer at all (`null`),
 * never an exception the caller would have to catch.
 *
 * Pure on purpose: the parse is the part that breaks when the endpoint changes, so it is the part
 * that is tested.
 */
fun parseGoogleTranslation(json: String): String? = try {
    val sentences = Json.parseToJsonElement(json) as? JsonArray

    val pieces = sentences?.getOrNull(0) as? JsonArray

    val builder = StringBuilder()

    pieces?.forEach { entry ->
        val piece = ((entry as? JsonArray)?.getOrNull(0) as? JsonPrimitive)?.contentOrNull

        if (!piece.isNullOrEmpty()) {
            builder.append(piece)
        }
    }

    builder.toString().takeIf { it.isNotBlank() }
} catch (e: Exception) {
    // A body this build cannot read is no answer: the declared type needs the `null` spelled out.
    null
}

/**
 * The parts of a batched answer, or `null` when the endpoint did not give back one part per segment
 * sent. The batch goes out as segments joined by [GoogleGtxEngine.SEGMENT_SEPARATOR]; the answer is
 * one text, so it is cut back on the same separator and only trusted when the count matches.
 */
internal fun splitBatchAnswer(
    translated: String,
    expected: Int,
): List<String>? = translated
    .split(GoogleGtxEngine.SEGMENT_SEPARATOR)
    .takeIf { it.size == expected }

/**
 * Neighbouring segments glued into requests of at most [limit] characters and at most [maxSegments]
 * segments: the endpoint is asked once for a paragraph-long [GoogleGtxEngine.SEGMENT_SEPARATOR]-joined
 * text instead of once per block. A segment that is longer than [limit] on its own travels alone —
 * it is cut on sentence boundaries by [SentenceChunker] instead.
 *
 * The segment ceiling is what keeps a bad answer cheap: a page of one-word `li`/`td` blocks would
 * otherwise fill a single request with a hundred segments, and an answer that comes back in another
 * number of parts is asked for one segment at a time — a hundred requests instead of five.
 */
internal fun googleBatches(
    segments: List<TranslationSegment>,
    limit: Int = SentenceChunker.MAX_CHARS,
    maxSegments: Int = GoogleGtxEngine.MAX_BATCH_SEGMENTS,
): List<List<TranslationSegment>> {
    val batches = mutableListOf<List<TranslationSegment>>()
    var current = mutableListOf<TranslationSegment>()
    var length = 0

    fun flush() {
        if (current.isNotEmpty()) {
            batches += current
            current = mutableListOf()
            length = 0
        }
    }

    for (segment in segments) {
        if (segment.html.length > limit) {
            flush()
            batches += listOf(segment)
            continue
        }

        val withSeparator = if (current.isEmpty()) {
            segment.html.length
        } else {
            length + GoogleGtxEngine.SEGMENT_SEPARATOR.length + segment.html.length
        }

        if (withSeparator > limit || current.size >= maxSegments) {
            flush()
        }

        length = if (current.isEmpty()) {
            segment.html.length
        } else {
            length + GoogleGtxEngine.SEGMENT_SEPARATOR.length + segment.html.length
        }

        current += segment
    }

    flush()

    return batches
}

/**
 * 0.5.40: may an answer of the endpoint be written down as a translation of [sourceHtml]?
 *
 * The endpoint answers the text unchanged when the source and target languages of the request are
 * the same, and it also answers a name, a brand or an abbreviation with itself. The two cases look
 * alike in the answer and are told apart by the letters of the source: when the line carries none
 * of the target language's script ([AlphabetVerdict.NOT_TARGET]) and the answer is the line itself,
 * nothing was translated. Such an answer is not a translation, is not cached, and the line stays
 * for another pass instead of being frozen as "translated" while showing its own words.
 *
 * Pure on purpose: the decision is the defect and the decision is tested.
 */
internal fun googleAnswerIsTranslation(
    sourceHtml: String,
    answerHtml: String,
    targetLanguage: String,
): Boolean {
    val source = HtmlSegments.blockText(sourceHtml)
    val answer = HtmlSegments.blockText(answerHtml)

    if (answer.isEmpty()) return false

    if (source.isEmpty()) return true

    if (AlphabetRules.verdict(source, targetLanguage) != AlphabetVerdict.NOT_TARGET) return true

    return collapse(source) != collapse(answer)
}

/** Whitespace and case are not a translation: "GPT 5" and "gpt 5" are the same line. */
private fun collapse(text: String): String =
    text.trim().replace(Regex("\\s+"), " ").lowercase()

/**
 * The online engine the owner picked as the main one: no key, no account, no window.
 *
 * A segment is the text of one text node of the article ([HtmlSegments]), so no markup is ever sent:
 * the endpoint gets words, and the answer goes back into the same node, which keeps every tag,
 * attribute and link of the article exactly as the feed wrote it. A node longer than
 * [SentenceChunker.MAX_CHARS] is cut on sentence boundaries first, and the pieces are asked for one
 * after another, through [GoogleThrottle].
 *
 * Neighbouring segments are sent together, [GoogleGtxEngine.SEGMENT_SEPARATOR]-joined, up to
 * [SentenceChunker.MAX_CHARS] characters and [GoogleGtxEngine.MAX_BATCH_SEGMENTS] segments per
 * request: one answer per paragraph instead of one per block. The
 * answer is cut back on the same separator, and only when it carries exactly one part per segment
 * is it used; a different count means the endpoint or the article has a newline where this build
 * did not put one, so those segments are asked for one by one instead of being shifted.
 *
 * A node of one character, or of digits and punctuation only, is not sent at all — it is already the
 * answer, and asking for it is one request spent on nothing. Such a node never joins a batch.
 *
 * Refusals: 429 and 403 get exactly one retry after [RETRY_DELAY_MILLIS]; a second refusal opens
 * [GoogleBreaker] for ten minutes and ends the pass with [TranslationError.NETWORK], so the caller
 * can fall back to the next engine. Every other failure is one attempt and the pass stops there.
 */
class GoogleGtxEngine(
    database: Database,
    private val transport: GoogleTransport,
    private val budget: TranslationBudget = UnlimitedTranslationBudget,
    private val throttle: GoogleThrottle = GoogleThrottle(),
    private val breaker: GoogleBreaker = GoogleBreaker(),
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
    private val now: () -> Long = { System.currentTimeMillis() },
) : TranslationEngine {
    private val records = TranslationRecords(database)

    override val engineTag: String
        get() = TAG

    override suspend fun translate(request: TranslationRequest): TranslationResult =
        try {
            translateArticle(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CapyLog.warn(
                "google_translation",
                mapOf("stage" to "translate", "error_type" to e::class.simpleName.orEmpty())
            )

            failure(request = request, total = 0, error = TranslationError.NETWORK)
        }

    private suspend fun translateArticle(request: TranslationRequest): TranslationResult {
        val segments = HtmlSegments.parse(html = request.html.stripAds(request.cleanup), title = request.title)
        val total = segments.segments.size

        val hashes = segments.segments.associateWith { fragmentHash(it.html) }
        val translations = mutableMapOf<Int, String>()

        val cached = records.findSegments(
            sourceHashes = hashes.values.distinct(),
            targetLanguage = request.targetLanguage,
            engine = TAG,
        )

        var cachedSame = 0
        var cachedUnsupported = 0
        var untranslated = 0

        // 0.5.40: a cached row is a translation only when it says so. The loop used to take every
        // row of this engine whatever its status and count it in `translated`: a SAME_LANGUAGE row
        // (the block's own words) came back as if the endpoint had translated it, the caller saw
        // "113 translated" over lines that were never translated, and the block was not asked for
        // again. A settled block now keeps its own words and is simply not counted as a translation.
        val settled = mutableSetOf<Int>()

        segments.segments.forEach { segment ->
            val hit = hashes[segment]?.let(cached::get) ?: return@forEach

            when (hit.status) {
                TranslationSegmentStatus.OK -> translations[segment.index] = hit.translatedHTML
                TranslationSegmentStatus.SAME_LANGUAGE -> {
                    cachedSame++
                    settled += segment.index
                }

                TranslationSegmentStatus.UNSUPPORTED -> {
                    cachedUnsupported++
                    settled += segment.index
                }
            }
        }

        var error: TranslationError? = null
        var requests = 0
        val written = mutableListOf<NewSegment>()

        val source = request.detectedLanguage ?: AUTO

        // What is left to ask for, in the order of the article: a node with nothing to translate is
        // its own answer and never takes a place in a batch, so the order of the rest is untouched.
        val pending = mutableListOf<TranslationSegment>()

        segments.segments.forEach { segment ->
            if (translations.containsKey(segment.index) || segment.index in settled) return@forEach

            // 0.5.36: a segment is a block and may carry inline markup — the check counts the
            // letters of its words, never the letters of a tag.
            if (!isWorthSending(HtmlSegments.blockText(segment.html))) {
                // One letter, a number, a dash: the segment is what it is, and it is not asked for.
                translations[segment.index] = segment.html
                return@forEach
            }

            pending += segment
        }

        for (batch in googleBatches(pending)) {
            if (breaker.isOpen()) {
                error = TranslationError.NETWORK
                break
            }

            val outcome = translateBatch(
                batch = batch,
                source = source,
                target = request.targetLanguage,
            )

            requests += outcome.requests

            val texts = outcome.texts

            if (texts == null) {
                error = outcome.error ?: TranslationError.NETWORK
                break
            }

            batch.forEachIndexed { position, segment ->
                val text = texts[position]

                // 0.5.40: an answer that is the source itself, for a line whose letters carry none
                // of the target's script, is not a translation: the endpoint answers the text
                // unchanged when the two languages of the request are the same (or when it does
                // not translate at all). Storing it as OK froze the line for good — the list read
                // the row, found a "translation" equal to the English headline and had nothing to
                // ask for again. The line keeps its own words, nothing is written and the pass
                // counts it as untranslated.
                if (!googleAnswerIsTranslation(segment.html, text, request.targetLanguage)) {
                    untranslated++

                    CapyLog.warn(
                        "google_translation",
                        mapOf("stage" to "untranslated", "source_lang" to source),
                    )

                    return@forEachIndexed
                }

                translations[segment.index] = text

                hashes[segment]?.let { hash ->
                    written.add(NewSegment(sourceHash = hash, translatedHTML = text))
                }
            }
        }

        if (written.isNotEmpty()) {
            records.upsertAll(
                targetLanguage = request.targetLanguage,
                articleID = request.articleID,
                engine = TAG,
                segments = written,
                createdAt = now(),
            )
        }

        val merged = segments.merge(translations)

        CapyLog.info(
            "google_translation",
            mapOf(
                "article_id" to request.articleID,
                "translated" to translations.size,
                "total" to total,
                "requests" to requests,
                "target_lang" to request.targetLanguage,
                "error" to error?.name,
                "cached_same" to cachedSame,
                "cached_unsupported" to cachedUnsupported,
                "untranslated" to untranslated,
            )
        )

        return TranslationResult(
            html = merged.html,
            title = merged.title,
            translated = translations.size,
            total = total,
            error = error,
            requests = requests,
            bodyTranslated = translations.keys.count { it != HtmlSegments.TITLE_INDEX },
            bodyTotal = segments.segments.count { it.index != HtmlSegments.TITLE_INDEX },
            cachedSame = cachedSame,
            cachedUnsupported = cachedUnsupported,
            untranslated = untranslated,
        )
    }

    /**
     * One batch: one segment goes by its own path, several go as one joined request, and a joined
     * answer that does not come back in as many parts as were sent is thrown away in favour of
     * asking for each of those segments on its own.
     */
    private suspend fun translateBatch(
        batch: List<TranslationSegment>,
        source: String,
        target: String,
    ): BatchOutcome {
        // 3B: the daily allowance is spent per request that is really made, on the characters of the
        // blocks it carries — a block the cache already answered cost nothing. The one-by-one path
        // below is part of this same batch and is not charged twice.
        val characters = batch.sumOf { segment -> segment.html.length }

        if (!budget.tryConsume(chars = characters)) {
            return BatchOutcome(texts = null, error = TranslationError.BUDGET, requests = 0)
        }

        if (batch.size == 1) {
            val single = translateSegment(text = batch[0].html, source = source, target = target)

            return BatchOutcome(
                texts = single.text?.let { listOf(it) },
                error = single.error,
                requests = single.requests,
            )
        }

        val joined = batch.joinToString(separator = SEGMENT_SEPARATOR) { it.html }

        val answer = request(text = joined, source = source, target = target)

        val texts = answer.text?.let { splitBatchAnswer(translated = it, expected = batch.size) }

        if (texts != null) {
            return BatchOutcome(texts = texts, error = null, requests = answer.requests)
        }

        if (answer.text == null) {
            return BatchOutcome(texts = null, error = answer.error, requests = answer.requests)
        }

        CapyLog.warn(
            "google_translation",
            mapOf("stage" to "batch_mismatch", "sent" to batch.size.toString()),
        )

        return translateOneByOne(
            batch = batch,
            source = source,
            target = target,
            spent = answer.requests,
        )
    }

    /** The fallback for a batch whose answer cannot be trusted: each segment asked for alone. */
    private suspend fun translateOneByOne(
        batch: List<TranslationSegment>,
        source: String,
        target: String,
        spent: Int,
    ): BatchOutcome {
        val texts = mutableListOf<String>()
        var requests = spent

        for (segment in batch) {
            if (breaker.isOpen()) {
                return BatchOutcome(texts = null, error = TranslationError.NETWORK, requests = requests)
            }

            val single = translateSegment(text = segment.html, source = source, target = target)

            requests += single.requests

            val text = single.text
                ?: return BatchOutcome(
                    texts = null,
                    error = single.error ?: TranslationError.NETWORK,
                    requests = requests,
                )

            texts += text
        }

        return BatchOutcome(texts = texts, error = null, requests = requests)
    }

    /**
     * One segment: cut on sentence boundaries, every piece asked for in order, the answers joined.
     * The first refusal or failure ends the segment — a half-translated sentence reads as a mistake,
     * and the segment keeps its original words instead.
     */
    private suspend fun translateSegment(
        text: String,
        source: String,
        target: String,
    ): SegmentOutcome {
        val chunks = SentenceChunker.chunk(text = text, limit = SentenceChunker.MAX_CHARS)

        val builder = StringBuilder()
        var requests = 0

        for (chunk in chunks) {
            val answer = request(text = chunk, source = source, target = target)

            requests += answer.requests

            val translated = answer.text ?: return SegmentOutcome(
                text = null,
                error = answer.error,
                requests = requests,
            )

            builder.append(translated)
        }

        return SegmentOutcome(text = builder.toString(), error = null, requests = requests)
    }

    /** One piece of text: throttled, one retry after a refusal, and the fuse after two. */
    private suspend fun request(text: String, source: String, target: String): SegmentOutcome {
        var answer = try {
            throttle.run { transport.send(text, source, target) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CapyLog.warn("google_translation", mapOf("stage" to "request", "error_type" to e::class.simpleName.orEmpty()))
            return SegmentOutcome(text = null, error = TranslationError.NETWORK, requests = 1)
        }

        var requests = 1

        if (answer.isRefusal) {
            retryDelay(RETRY_DELAY_MILLIS)

            answer = try {
                throttle.run { transport.send(text, source, target) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return SegmentOutcome(text = null, error = TranslationError.NETWORK, requests = requests + 1)
            }

            requests++

            if (answer.isRefusal) {
                breaker.open()

                CapyLog.warn("google_translation", mapOf("stage" to "fuse", "code" to answer.code.toString()))

                return SegmentOutcome(text = null, error = TranslationError.NETWORK, requests = requests)
            }
        }

        if (!answer.isOk) {
            return SegmentOutcome(text = null, error = TranslationError.SERVER, requests = requests)
        }

        breaker.close()

        val translated = parseGoogleTranslation(answer.body)
            ?: return SegmentOutcome(text = null, error = TranslationError.SERVER, requests = requests)

        return SegmentOutcome(text = translated, error = null, requests = requests)
    }

    private fun failure(
        request: TranslationRequest,
        total: Int,
        error: TranslationError,
    ) = TranslationResult(
        html = request.html,
        title = request.title,
        translated = 0,
        total = total,
        error = error,
        requests = 0,
    )

    private data class SegmentOutcome(
        val text: String?,
        val error: TranslationError?,
        val requests: Int,
    )

    /** A batch answered: the text of each segment in the order they were sent, or why it failed. */
    private data class BatchOutcome(
        val texts: List<String>?,
        val error: TranslationError?,
        val requests: Int,
    )

    companion object {
        /** Written into the cache: a Google answer is never served as an on-device or a model one. */
        const val TAG = "google"

        const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"

        /** What the endpoint is asked for, unchanged from the public web page's own call. */
        const val CLIENT = "gtx"

        /** No key means no identity, so the request looks like the browser the endpoint serves. */
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/122.0.0.0 Mobile Safari/537.36"

        /** One request at a time, a quarter of a second apart: the pace of the web page itself. */
        const val GAP_MILLIS = 250L

        /** Between two segments of one batch: the one newline the answer is cut back on. */
        const val SEGMENT_SEPARATOR = "\n\n"

        /**
         * How many segments one request to Google may carry. Twenty short `li`/`td` blocks are
         * still one call, and an answer that cannot be trusted costs twenty requests at worst,
         * not a hundred. The character ceiling of [SentenceChunker.MAX_CHARS] still closes a
         * batch of long segments earlier.
         */
        const val MAX_BATCH_SEGMENTS = 20

        /**
         * The ceiling of one call to Google. Well under the client's own thirty seconds: a pass
         * that waits that long for one block has already lost the reader.
         */
        const val REQUEST_TIMEOUT_MILLIS = 12_000L

        /** One retry per refusal, three seconds later. */
        const val RETRY_DELAY_MILLIS = 3_000L

        /** Ten minutes with the fuse open before Google is tried again. */
        const val FUSE_MILLIS = 10 * 60 * 1_000L

        /** `auto` lets the endpoint name the source itself. */
        const val AUTO = "auto"

        /** A segment of one character, or of digits and punctuation only, is not worth a request. */
        fun isWorthSending(text: String): Boolean = text.trim().let { trimmed ->
            trimmed.length >= 2 && trimmed.any { it.isLetter() }
        }
    }
}
