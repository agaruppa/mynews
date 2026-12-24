package com.jocmp.capy.translation

import com.jocmp.capy.articles.AdStrip.stripAds
import com.jocmp.capy.articles.CleanupOptions
import com.jocmp.capy.db.Database
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.NewSegment
import com.jocmp.capy.persistence.TranslationRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

/**
 * 0.5.37: what a pass has translated so far, block by block. The chat-model engine writes every
 * finished batch into the cache as it lands and hands the article as it stands to the reader on
 * this callback, so the screen shows the first paragraphs while the rest is still travelling
 * instead of holding the original under a spinner. The blocks not translated yet keep their own
 * words: the HTML is the source article with only the finished blocks replaced.
 */
data class TranslationProgress(
    val html: String,
    val title: String,
    val translated: Int,
    val total: Int,
    val bodyTranslated: Int = 0,
    val bodyTotal: Int = 0,
    /** 0.5.42: blocks the model called "not part of the article" that this pass left out. */
    val dropped: Int = 0,
)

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
    /**
     * 0.5.37: called after every batch that lands in the cache, with the article as it stands.
     * Null when the caller shows only the finished translation (a headline pass, a test).
     */
    val onProgress: ((TranslationProgress) -> Unit)? = null,
    /**
     * 0.5.58: what the clean-up of this article may take out. One object for the whole path: the
     * reader flattened the body with the same answer, and every engine cuts the body into
     * segments with it, so the segments of the reader and the segments of the translator agree.
     */
    val cleanup: CleanupOptions = CleanupOptions.DEFAULT,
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
    /**
     * 0.5.40: segments the engine was asked for and answered with the source itself — the endpoint
     * returned the line untranslated. Such an answer is not a translation and is not written into
     * the cache; the line keeps its own words and the pass says how many it was.
     */
    val untranslated: Int = 0,
    /**
     * 0.5.42: body blocks the model answered with an empty `h` and the pass really left out of the
     * article (the fuse in [ArticleJunkGuard] agreed). Their indices; the headline (`-1`) is never
     * among them. The [html] of this result no longer holds those blocks, so a caller that lays the
     * answer out again block by block has to pair the blocks it kept by order and take these out —
     * [com.capyreader.app.translation.TranslationCoordinator] does exactly that.
     */
    val dropped: Set<Int> = emptySet(),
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
        val segments = HtmlSegments.parse(html = request.html.stripAds(request.cleanup), title = request.title)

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

        /** 0.5.37: the article of the pass — what [store] hands the caller as it goes. */
        private var document: HtmlSegments? = null

        /** The cache key's engine part: one row per engine, never one engine's answer over another. */
        private val engine = TAG

        suspend fun run(segments: HtmlSegments): TranslationResult {
            document = segments

            val missing = fillFromCache(segments)

            if (missing.isNotEmpty()) {
                translateMissing(missing)
            }

            // 0.5.42: the blocks the model answered with an empty `h` and the fuse lets go — the
            // ones this pass really leaves out. The answer of the pass is decided here, once, and
            // only what this set holds is written into the cache as dropped: a block the fuse kept
            // keeps its own words and stays what it was.
            val drops = drops()
            val candidates = translations.count { it.value.isEmpty() }
            val applied = appliedTranslations(drops)

            storeDrops(drops)

            val merged = segments.merge(applied)

            CapyLog.info(
                "article_translation",
                mapOf(
                    "article_id" to request.articleID,
                    "translated" to applied.count { it.value.isNotEmpty() },
                    "total" to segments.segments.size,
                    "requests" to requests,
                    "cached_same" to cachedSame,
                    "cached_unsupported" to cachedUnsupported,
                    "skipped_by_alphabet" to request.skippedByAlphabet,
                    // P10: no language could be named for this text, so it was sent anyway and the
                    // model's answer decides — the chat model returns a segment already in the
                    // target language untouched.
                    "sent_undetected" to (request.detectedLanguage == null),
                    // 0.5.42: what the model marked as not part of the article (`empty_answers`),
                    // what the pass left out of the html (`dropped`), and what the fuse kept in
                    // its own words because the model named too many blocks (`empty_kept`).
                    "empty_answers" to candidates,
                    "dropped" to drops.size,
                    "empty_kept" to (candidates - drops.size),
                    "error" to error?.name,
                )
            )

            return TranslationResult(
                html = merged.html,
                title = merged.title,
                translated = applied.count { it.value.isNotEmpty() },
                total = segments.segments.size,
                error = error,
                requests = requests,
                bodyTranslated = applied.count { it.key != HtmlSegments.TITLE_INDEX && it.value.isNotEmpty() },
                bodyTotal = segments.segments.count { it.index != HtmlSegments.TITLE_INDEX },
                cachedSame = cachedSame,
                cachedUnsupported = cachedUnsupported,
                dropped = drops,
            )
        }

        /** The body blocks of the article in article order, the headline left out. */
        private fun bodyIndices(): List<Int> =
            document?.segments?.map { it.index }?.filter { index -> index != HtmlSegments.TITLE_INDEX }
                .orEmpty()

        /**
         * 0.5.42: the empty answers of the pass that the fuse allows to be left out of the article.
         * Everything else it refuses keeps its own words.
         */
        private fun drops(): Set<Int> = ArticleJunkGuard.drops(
            candidates = translations.filterValues { html -> html.isEmpty() }.keys,
            bodyIndices = bodyIndices(),
        )

        /**
         * The translations that reach the article: every translated block and the headline, plus —
         * only when the fuse allows them — the blocks marked `h: ""`. An empty answer the fuse
         * refuses is not in this map, so [HtmlSegments.merge] leaves such a block exactly as the
         * feed wrote it. An empty answer for the headline is not here either: [HtmlSegments.merge]
         * never empties the title.
         */
        private fun appliedTranslations(drops: Set<Int>): Map<Int, String> =
            translations.filter { (index, html) -> html.isNotEmpty() || index in drops }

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
                    // 0.5.42: an `OK` row whose text is empty is a block a model called "not part of
                    // the article" (0.5.42 wrote it as a drop). It is read as the empty answer it
                    // is: the block is not asked for again and the article leaves it out, as the
                    // pass that wrote the row did (the fuse in [drops] still decides).
                    TranslationSegmentStatus.OK -> translations[segment.index] = hit.translatedHTML
                    null -> missing.add(segment)
                }
            }

            return missing
        }

        private suspend fun translateMissing(missing: List<TranslationSegment>) {
            val queue = ArrayDeque(
                batchesWithFirst(missing).map { Work(batch = it, allowSplit = true) }
            )

            // 0.5.37: the first batch is the small one — the headline and the first paragraphs — and
            // it goes out on its own: the reader gets something to read after one short request
            // instead of waiting for a whole wave of the article.
            var lead = true

            while (queue.isNotEmpty() && error == null) {
                // 0.5.36: batches of the article go out together, in article order — a window of
                // [PARALLEL_BATCHES] requests at a time, and the results are kept in the order the
                // batches were built. The model is the slow part (seconds per request), and a pass
                // of fifteen batches one after another is a pass the reader waits a minute for.
                // The window is what keeps that honest: three requests in flight, never more, and
                // the answers are collected and stored by this coroutine alone, so nothing in the
                // cache or in the counters is written from two places at once.
                val wave = mutableListOf<Work>()
                val width = if (lead) 1 else PARALLEL_BATCHES

                while (wave.size < width && queue.isNotEmpty() && error == null) {
                    val work = queue.removeFirst()

                    if (work.allowSplit) {
                        if (batches >= MAX_BATCHES) {
                            CapyLog.warn("article_translation_capped", mapOf("batches" to "$MAX_BATCHES"))
                            wave.clear()
                            break
                        }

                        batches++
                    }

                    wave += work
                }

                if (wave.isEmpty()) return

                lead = false

                val outcomes = coroutineScope {
                    wave.map { work ->
                        async(Dispatchers.IO) { work to run(work.batch) }
                    }.awaitAll()
                }

                outcomes.forEach { (work, outcome) ->
                    when (outcome) {
                        is Outcome.Fatal -> error = error ?: outcome.error
                        is Outcome.Retry -> error = error ?: TranslationError.SERVER
                        is Outcome.Success -> store(work.batch, outcome.values)
                        is Outcome.Overflow -> {
                            // The answer hit the token ceiling: the batch was too long for the
                            // model. It is cut in half and asked again smaller instead of the
                            // whole article failing on one long paragraph.
                            if (work.batch.size > 1) {
                                split(work.batch).forEach { part ->
                                    queue.addLast(Work(batch = part, allowSplit = false))
                                }
                            } else {
                                error = error ?: TranslationError.SERVER
                            }
                        }

                        is Outcome.Split -> {
                            store(work.batch, outcome.values)

                            if (work.allowSplit) {
                                split(outcome.missing).forEach { part ->
                                    queue.addLast(Work(batch = part, allowSplit = false))
                                }
                            }
                        }
                    }
                }
            }
        }

        /** One batch, with the single retry a garbage answer has always been given. */
        private suspend fun run(batch: List<TranslationSegment>): Outcome {
            val outcome = send(batch)

            if (outcome !is Outcome.Retry) return outcome

            delay(RETRY_DELAY_MS)

            return send(batch)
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
                    // 0.5.37: an answer cut at the token ceiling is not a server failure. A batch of
                    // several segments is asked again in halves ([Outcome.Overflow]); one segment
                    // alone has nothing to split, and is asked once more as it is. 0.5.36 sent both
                    // to Outcome.Retry, so a cut batch spent its one retry on the same size and the
                    // whole batch was then lost as SERVER — the headlines of that batch with it.
                    LlmErrorKind.LENGTH ->
                        if (batch.size > 1) Outcome.Overflow else Outcome.Retry
                    LlmErrorKind.SERVER_ERROR -> Outcome.Retry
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

            // 0.5.39: an answer is matched on the `i` it was sent with — and the headline is sent
            // with `i: -1`, the one index no model expects. A model that renumbers the segments
            // (0, 1, 2 instead of -1, 0, 1), that answers a single headline with `{"i":0}` or that
            // drops `i` altogether used to read as "no answer for that segment": the title was the
            // only segment of a request with a negative index, so it was the only one that never
            // came back — in the article and in the headline pass alike — while the body
            // (0, 1, 2…) translated normally. When the answer carries one entry per segment sent
            // but the indices do not line up, the entries are taken in the order they were sent:
            // the segments left the phone in that order and the answer has exactly that length, so
            // position is the one reading that cannot shift a line onto its neighbour's answer.
            val linedUp = batch.count { byIndex.containsKey(it.index) }

            // 0.5.40: position is a last resort and it is bounded. It is taken only when the answer
            // carries exactly one entry per segment sent, every entry carries its own distinct `i`
            // (the prompt asks for the `i` to be copied as it arrived, so an answer without one
            // broke that rule), and at least one index does line up — an answer whose indices all
            // match nothing is not an answer read by position, it is a wrong answer. A wrong
            // answer is asked again instead of being written into the cache under a guess: a
            // translated line stored under the wrong hash is a lie the next pass reads back as
            // done. It is never stored: nothing below fills `values` in that case.
            val distinctIndices = parsed.map { it.index }.toSet().size == parsed.size
            val positional = linedUp < batch.size &&
                parsed.size == batch.size &&
                distinctIndices &&
                (batch.size == 1 || linedUp >= 1)

            if (linedUp == 0 && !positional) {
                return Outcome.Retry
            }

            batch.forEachIndexed { position, segment ->
                val candidate = if (positional) {
                    parsed.getOrNull(position)
                } else {
                    byIndex[segment.index]
                } ?: return@forEachIndexed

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

                // 0.5.42: an empty answer is not a translation but a block the model called "not
                // part of the article". Whether it is left out is the fuse's decision and it is
                // taken once, after the whole article has been asked ([storeDrops]): writing the
                // empty row here would freeze a block the fuse may keep, and the next pass would
                // read the row and leave out what the fuse refused.
                if (translated.isEmpty()) return@forEach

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

            notifyProgress()
        }

        /**
         * 0.5.42: writes down the blocks this pass really left out, one transaction, after the fuse
         * has decided. Each is an `OK` row with an empty text: the next pass reads it as a
         * translation of the block (it is not asked again, and the article leaves it out exactly as
         * this pass did), the list source reads it as an absent line ([TranslatedLinesSource]
         * shows nothing for an empty row and the headline is never dropped, so no line of the list
         * can disappear), and no new status or column is needed — the schema is untouched.
         */
        private suspend fun storeDrops(drops: Set<Int>) {
            if (drops.isEmpty()) return

            val article = document ?: return

            val written = article.segments
                .filter { segment -> segment.index in drops }
                .map { segment ->
                    NewSegment(
                        sourceHash = fragmentHash(segment.html),
                        translatedHTML = "",
                    )
                }

            if (written.isEmpty()) return

            records.upsertAll(
                targetLanguage = request.targetLanguage,
                articleID = request.articleID,
                engine = engine,
                segments = written,
                createdAt = now(),
            )
        }

        /**
         * 0.5.37: the article as it stands, handed to the caller after every batch that landed.
         * The blocks not translated yet keep the source words ([HtmlSegments.merge]); the callback
         * is the reader's, so nothing it throws may end the pass.
         */
        private fun notifyProgress() {
            val callback = request.onProgress ?: return
            val article = document ?: return

            try {
                // 0.5.42: the article as it stands — a block the model called junk is already gone
                // from it when the fuse allows the drop, and still in its own words when it does not.
                val drops = drops()
                val applied = appliedTranslations(drops)
                val merged = article.merge(applied)

                callback(
                    TranslationProgress(
                        html = merged.html,
                        title = merged.title,
                        translated = applied.count { it.value.isNotEmpty() },
                        total = article.segments.size,
                        bodyTranslated = applied.count {
                            it.key != HtmlSegments.TITLE_INDEX && it.value.isNotEmpty()
                        },
                        bodyTotal = article.segments.count { it.index != HtmlSegments.TITLE_INDEX },
                        dropped = drops.size,
                    )
                )
            } catch (e: Exception) {
                CapyLog.warn(
                    "article_translation",
                    mapOf("stage" to "progress", "error_type" to e::class.simpleName.orEmpty()),
                )
            }
        }

        private fun systemPrompt(): String {
            val language = languageName(request.targetLanguage)

            // P10: a segment already in the target language comes back as it went in — a name, a
            // brand, an abbreviation is not a word to translate, and the next pass learns the
            // language of the text from an answer that changed nothing.
            // 0.5.36: a segment is a whole block of the article — a paragraph, a list item, a
            // subheading — and it carries the inline markup inside it (`<a>`, `<b>`, `<em>`). The
            // model is told to translate the whole block as one sentence and to keep every tag in
            // place: the source markup is authoritative either way (the answer is checked against
            // it), so the only thing an added or dropped tag costs is that block's links.
            return "Translate each `h` into $language. Output language MUST be $language. " +
                "If a segment is already in $language, return it unchanged: do not translate " +
                "names, brands or abbreviations. " +
                "Each `h` is one whole block of the article — a paragraph, a list item or a " +
                "heading — so translate it as a whole, keeping the word order of the whole " +
                "sentence. `h` may contain HTML tags (`<a>`, `<b>`, `<em>` and the like): keep " +
                "every tag exactly where its words belong, translate only the text between the " +
                "tags, never add, drop, rename or nest tags, and never translate tag names or " +
                "attributes. " +
                "The `i` of an entry is the `i` the segment was sent with: copy every `i` exactly as " +
                "it arrived (a headline carries `-1`), never renumber the segments, and answer one " +
                "entry per segment in the order they were given. " +
                // 0.5.42: the same request cleans the article. No second request, no extra tokens of
                // the article: the model is told that an empty `h` means "this block is not part of
                // the article" and which blocks are never that. The fuse in [ArticleJunkGuard] holds
                // the article whole if the model gets carried away; the wording here is what keeps
                // the answer honest in the first place.
                // 0.5.58: the owner asked for the opened article in clean Russian, so the rule is
                // stated as a demand, not as advice: junk is dropped, not translated, and nothing
                // of it may come back in the answer. The list of what counts as junk is spelled
                // out, because "реклама" alone was read narrowly.
                "If a block is NOT part of the article itself, it is junk: do NOT translate it and " +
                "do NOT put it in the answer — return \"h\":\"\" for that block. Junk means: an " +
                "advert, a promo or a price box; \"share\" / \"поделиться\" buttons and a row of " +
                "social links; \"subscribe to our channel / newsletter\" / \"подпишитесь\"; " +
                "\"read also\" / \"читайте также\" / related / \"more from\" / \"you may like\" " +
                "teasers; a navigation menu, breadcrumbs or pagination; a cookie or consent " +
                "banner; a donation appeal; an author bio or other service box. Never translate " +
                "such a block, never leave a piece of it in a neighbouring block, and never add " +
                "one of your own. Everything that is the article's own text — its headline " +
                "(i = -1), every heading, and the first paragraphs — always gets its " +
                "translation: NEVER return an empty `h` for the headline, for a heading, or for " +
                "the opening blocks. If you are not sure whether a block is junk, translate it. " +
                "Never leave out more than a third of the blocks of one answer. What you return " +
                "is the article's clean text in $language and nothing else. " +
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

        /** 0.5.36: the answer was cut at the model's token ceiling — ask for the batch in halves. */
        data object Overflow : Outcome()

        data class Fatal(val error: TranslationError) : Outcome()
    }

    private data class Work(
        val batch: List<TranslationSegment>,
        val allowSplit: Boolean,
    )

    companion object {
        /** Written into the cache, so a block translated by the model is never served as on-device. */
        const val TAG = "llm"

        /**
         * 0.5.36: smaller batches, sent in parallel. A batch of 6000 characters was one request of
         * ten to twenty seconds; two thousand characters come back in a third of that, and the
         * first batches of an article — the ones the reader looks at — are answered first.
         */
        internal const val MAX_CHARS_PER_BATCH = 2000
        internal const val MAX_SEGMENTS_PER_BATCH = 8
        internal const val MAX_BATCHES = 24

        /** Requests in flight at once for one article: enough to hide the latency, never a burst. */
        internal const val PARALLEL_BATCHES = 4

        /**
         * 0.5.37: the first batch of an article — the headline and the first two or three blocks —
         * is cut to this, sent on its own and answered first, so the reader has something to read
         * after one short request while the rest of the article travels in waves.
         */
        internal const val FIRST_BATCH_MAX_CHARS = 800
        internal const val FIRST_BATCH_MAX_SEGMENTS = 4

        /** The blocks of the first small batch: the first blocks while they fit. Never empty. */
        internal fun firstBatch(segments: List<TranslationSegment>): List<TranslationSegment> {
            val head = mutableListOf<TranslationSegment>()
            var characters = 0

            segments.forEach { segment ->
                if (head.size >= FIRST_BATCH_MAX_SEGMENTS) return@forEach

                val length = segment.html.length

                if (head.isNotEmpty() && characters + length > FIRST_BATCH_MAX_CHARS) return@forEach

                head.add(segment)
                characters += length
            }

            return head.ifEmpty { segments.take(1) }
        }

        /**
         * Every batch of a pass in the order they are sent: the small first batch, then the rest
         * packed as before. One block of its own is one batch, not two.
         */
        internal fun batchesWithFirst(segments: List<TranslationSegment>): List<List<TranslationSegment>> {
            if (segments.isEmpty()) return emptyList()

            val first = firstBatch(segments)
            val rest = batches(segments.drop(first.size))

            return listOf(first) + rest
        }
        /**
         * 0.5.37: one HTTP request of a wave, not the whole article. A pass is bounded from the
         * outside now (the coordinator's own limit, 180 s), so a single request that hangs must
         * give up in tens of seconds instead of holding its wave for a minute and a half.
         */
        internal const val READ_TIMEOUT_SECONDS = 30L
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
