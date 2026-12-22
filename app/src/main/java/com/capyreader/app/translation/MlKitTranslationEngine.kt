package com.capyreader.app.translation

import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.jocmp.capy.articles.AdStrip.stripAds
import com.jocmp.capy.db.Database
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.HtmlSegments
import com.jocmp.capy.translation.SentenceChunker
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationSegment
import com.jocmp.capy.translation.TranslationResult
import com.jocmp.capy.translation.fragmentHash
import com.jocmp.capy.translation.languagesMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * M12, personal build only: translation on the phone with ML Kit, no key, no network once the
 * language model has been downloaded.
 *
 * The model is downloaded on the first translation into a language (`downloadModelIfNeeded`). With
 * no network and no model the segment fails with [TranslationError.NETWORK]; whatever is already in
 * `translation_segments` is returned without touching the network at all.
 *
 * Under "translate all articles" the caller deliberately leaves the source language out (so that an
 * article already in the target language is not skipped), so the engine detects the language here,
 * from the article itself. An article that turns out to be in the target language is passed through
 * untouched rather than failing: there is nothing to translate and ML Kit has no model that
 * translates a language onto itself. A text whose language cannot be named at all is passed through
 * the same way — an unnamed language is not a missing model.
 *
 * Limitation: ML Kit translates plain text, so a block loses its inline markup (links, italics) —
 * the settings panel says so next to the engine's name.
 */
class MlKitTranslationEngine(
    database: Database,
    private val languageDetector: LanguageDetector,
    private val createTranslator: (source: String, target: String) -> Translator = ::mlKitTranslator,
) : TranslationEngine {
    private val records = TranslationRecords(database)

    /**
     * One translator per language pair for the life of this engine, with the model downloaded once.
     *
     * Before 0.5.25 the translator was built and closed around every article, which also ran
     * `downloadModelIfNeeded` for every article: 1654 model_download lines in the owner's journal,
     * about 0.75 s each. A 300-title pass therefore could never finish inside the window
     * WorkManager gives a worker, and every pass ended as `Job was cancelled` with nothing written.
     */
    private val translators = HashMap<String, Translator>()

    /** Language pairs whose model is already on the device in this process. */
    private val readyModels = HashSet<String>()

    override val engineTag: String
        get() = TAG

    /**
     * Nothing ML Kit does may reach the caller as an exception: a task failure, a missing model or
     * a broken library (R8, a native crash inside the SDK) has to come back as a
     * [TranslationResult] carrying [TranslationError.LOCAL_MODEL], which the reader shows as a
     * snackbar. Before 0.5.3 a `NullPointerException` raised by `Translation.getClient` escaped
     * through the coroutine and closed the app.
     */
    override suspend fun translate(request: TranslationRequest): TranslationResult =
        mlKitGuard { translateArticle(request) }.getOrElse { error ->
            CapyLog.warn(
                "mlkit_translation",
                mapOf(
                    "stage" to "translate",
                    "error_type" to error::class.simpleName.orEmpty(),
                )
            )

            failure(request = request, total = 0, error = mlKitError(error))
        }

    private suspend fun translateArticle(request: TranslationRequest): TranslationResult {
        val segments = HtmlSegments.parse(html = request.html.stripAds(), title = request.title)
        val total = segments.segments.size
        val target = TranslateLanguage.fromLanguageTag(request.targetLanguage)

        if (target == null) {
            return failure(request = request, total = total, error = TranslationError.MODEL_NOT_FOUND)
        }

        val hashes = segments.segments.associateWith { fragmentHash(it.html) }
        val cached = records.findByHashes(
            sourceHashes = hashes.values.distinct(),
            targetLanguage = request.targetLanguage,
            engine = TAG,
        )

        val translations = mutableMapOf<Int, String>()

        segments.segments.forEach { segment ->
            hashes[segment]?.let(cached::get)?.let { hit -> translations[segment.index] = hit }
        }

        val missing = segments.segments.filterNot { translations.containsKey(it.index) }

        if (missing.isEmpty()) {
            return result(request = request, segments = segments, translations = translations)
        }

        val source = sourceLanguage(request = request)

        if (source == null) {
            // No language could be named for the text: an empty article, or a detector answer of
            // `und` on a headline too short to read. That is not a missing model — ML Kit has one for
            // every language it knows, it simply cannot pick without a source — so it must not be
            // reported as [TranslationError.MODEL_NOT_FOUND], which is what two thirds of a list
            // pass used to end with. The article keeps its words, the blocks the cache already has
            // come back, and nothing is written: a later pass may name the language and try again.
            CapyLog.warn(
                "mlkit_translation",
                mapOf(
                    "stage" to "unnamed_language",
                    "missing_segments" to missing.size.toString(),
                )
            )

            return result(request = request, segments = segments, translations = translations)
        }

        if (languagesMatch(source, target)) {
            // The caller only leaves the language out under "translate all articles", where an
            // article already in the target language is meant to be shown, not skipped. ML Kit has
            // no model that translates a language onto itself, and nothing needs translating, so
            // the blocks come back as they are instead of a failure the reader cannot act on.
            if (request.detectedLanguage == null) {
                return result(request = request, segments = segments, translations = translations)
            }

            return failure(request = request, total = total, error = TranslationError.MODEL_NOT_FOUND)
        }

        val error = translateMissing(
            request = request,
            source = source,
            target = target,
            missing = missing,
            hashes = hashes,
            translations = translations,
        )

        return result(
            request = request,
            segments = segments,
            translations = translations,
            error = error,
        )
    }

    /**
     * The source language ML Kit is asked to translate from. A language named by the caller wins; a
     * missing one is detected on the device from the article text. `null` means no language could be
     * established (an empty article, an unsupported language) and no model can be picked at all.
     */
    private suspend fun sourceLanguage(request: TranslationRequest): String? {
        request.detectedLanguage?.let { return TranslateLanguage.fromLanguageTag(it) }

        val detected = withContext(Dispatchers.Default) { languageDetector.detect(request.html) }

        if (detected == LanguageDetector.UNDETERMINED) return null

        return TranslateLanguage.fromLanguageTag(detected)
    }

    private suspend fun translateMissing(
        request: TranslationRequest,
        source: String,
        target: String,
        missing: List<TranslationSegment>,
        hashes: Map<TranslationSegment, String>,
        translations: MutableMap<Int, String>,
    ): TranslationError? {
        var failure: TranslationError? = null

        return try {
            // Translator creation talks to ML Kit as well (Translation.getClient looks the
            // TranslatorImpl.Factory component up in MlKitContext), so it sits inside the same
            // guard as translation itself: the 0.5.2 crash came from exactly this line.
            //
            // 0.5.25: the translator and its downloaded model are kept for the life of the process
            // instead of being built and closed around every article. Building one per article
            // meant `downloadModelIfNeeded` ran on every article too (1654 calls in the owner's
            // journal, ~0.75 s each), and a 300-title pass could never finish inside the window
            // WorkManager gives it. The client is process-scoped anyway: closing it only makes the
            // next article build it again.
            val translator = translatorFor(source, target)

            ensureModel(translator = translator, source = source, target = target)

            missing.forEach { segment ->
                // 0.5.36: a segment is a block and may carry inline markup; ML Kit translates
                // plain text, so the words of the block are what it is given. The answer is plain
                // text too, and `HtmlSegments.merge` keeps the block's own markup out of it — the
                // links and italics of the block are lost, as the settings panel says.
                val text = HtmlSegments.blockText(segment.html)

                if (text.isBlank()) return@forEach

                // A text node can still be long (a feed's plain-text summary, a paragraph
                // written as one line), and ML Kit refuses a request past its own ceiling. The
                // text goes in pieces, and a piece that fails leaves the other pieces
                // translated.
                val outcome = translateText(translator = translator, text = text)

                failure = failure ?: outcome.error

                val translated = outcome.translated

                // ML Kit answers with nothing for a block that is only symbols or a stray dash.
                // Caching that would erase the block from the article for good and count it as
                // translated, so the block keeps its original markup instead.
                if (translated.isBlank()) return@forEach

                translations[segment.index] = translated

                records.upsert(
                    sourceHash = hashes[segment] ?: return@forEach,
                    targetLanguage = request.targetLanguage,
                    articleID = request.articleID,
                    translatedHTML = translated,
                    engine = TAG,
                )
            }

            failure
        } catch (e: CancellationException) {
            // The reader left the article or pressed "show original": the caller cancels the
            // coroutine and must see the cancellation, not a made-up network failure that it
            // would report to the reader.
            throw e
        } catch (e: Throwable) {
            CapyLog.warn(
                "mlkit_translation",
                mapOf(
                    "stage" to "translate_missing",
                    "error_type" to e::class.simpleName.orEmpty(),
                    "error_code" to (e as? MlKitException)?.errorCode?.toString().orEmpty(),
                )
            )

            failure ?: mlKitError(e)
        }
    }

    /**
     * Downloads the language model, on whatever network the phone has, and writes the outcome down.
     *
     * P7 waited for Wi-Fi, and the owner's phone has none: it runs on mobile data, so
     * `downloadModelIfNeeded` waited for a network that never came, the model was never fetched, no
     * translation ever worked, and the journal held not one line about the download to say so. Each
     * call now leaves `stage=model_download result=ok|failed` with both languages, and on failure the
     * error type as well. The failure travels on to the caller unchanged, so the reader still gets
     * the same snackbar, and a cancellation stays a cancellation.
     */
    private fun translatorFor(source: String, target: String): Translator {
        val key = "$source>$target"

        translators[key]?.let { return it }

        val translator = createTranslator(source, target)

        translators[key] = translator

        return translator
    }

    /**
     * Downloads the model for a language pair once per process. Repeating `downloadModelIfNeeded`
     * for every article was the reason a pass took minutes: it is a round trip to ML Kit even when
     * the model is already on disk.
     */
    private suspend fun ensureModel(translator: Translator, source: String, target: String) {
        val key = "$source>$target"

        if (readyModels.contains(key)) return

        downloadModel(translator = translator, source = source, target = target)

        readyModels.add(key)
    }

    private suspend fun downloadModel(translator: Translator, source: String, target: String) {
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            CapyLog.warn(
                "mlkit_translation",
                mapOf(
                    "stage" to "model_download",
                    "result" to "failed",
                    "error_type" to e::class.simpleName.orEmpty(),
                    "source_lang" to source,
                    "target_lang" to target,
                )
            )

            throw e
        }

        CapyLog.info(
            "mlkit_translation",
            mapOf(
                "stage" to "model_download",
                "result" to "ok",
                "source_lang" to source,
                "target_lang" to target,
            )
        )
    }

    /**
     * Translates one block, in pieces when it is long, and keeps going past a failing piece: the
     * reader gets every piece that could be translated plus the first failure. Before this, one
     * failure on the first block of the body ended the whole pass, and the article looked translated
     * because its title had gone through.
     */
    private suspend fun translateText(translator: Translator, text: String): TranslatedText {
        val builder = StringBuilder()
        var separator = ""
        var failure: Throwable? = null

        textChunks(text).forEach { chunk ->
            val piece = try {
                translator.translate(chunk.trim()).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                CapyLog.warn(
                    "mlkit_translation",
                    mapOf(
                        "stage" to "translate_chunk",
                        "error_type" to e::class.simpleName.orEmpty(),
                        "error_code" to (e as? MlKitException)?.errorCode?.toString().orEmpty(),
                    )
                )

                failure = failure ?: e
                null
            }

            if (!piece.isNullOrBlank()) {
                if (builder.isNotEmpty()) {
                    builder.append(separator)
                }

                builder.append(piece.trim())
            }

            separator = after(chunk = chunk)
        }

        return TranslatedText(
            translated = builder.toString(),
            error = failure?.let(::mlKitError),
        )
    }

    /** What keeps two pieces of one block apart once the engine has trimmed its answer. */
    private fun after(chunk: String): String = when {
        chunk.endsWith("\n") -> "\n"
        chunk.endsWith(" ") -> " "
        else -> ""
    }

    private data class TranslatedText(
        val translated: String,
        val error: TranslationError?,
    )

    private fun result(
        request: TranslationRequest,
        segments: HtmlSegments,
        translations: Map<Int, String>,
        error: TranslationError? = null,
    ): TranslationResult {
        val merged = segments.merge(translations)

        return TranslationResult(
            html = merged.html,
            title = merged.title,
            translated = translations.size,
            total = segments.segments.size,
            error = error,
            requests = 0,
            bodyTranslated = translations.keys.count { it != HtmlSegments.TITLE_INDEX },
            bodyTotal = segments.segments.count { it.index != HtmlSegments.TITLE_INDEX },
        )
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

    private companion object {
        const val TAG = "mlkit"
    }
}

private fun mlKitTranslator(source: String, target: String): Translator = Translation.getClient(
    TranslatorOptions.Builder()
        .setSourceLanguage(source)
        .setTargetLanguage(target)
        .build()
)

/**
 * Splits [text] into pieces ML Kit can take in one request. No piece is longer than [limit], and the
 * pieces put back together are the text itself: every cut lands on a line break, a sentence end or a
 * space where one is available, so no word disappears and none is glued to its neighbour.
 */
internal fun textChunks(text: String, limit: Int = MAX_TRANSLATION_CHUNK): List<String> =
    SentenceChunker.chunk(text = text, limit = limit)

/**
 * P8a: the spec asks for a piece of 400–800 characters, which is well under ML Kit's own ceiling
 * (about five thousand) and keeps a failure cheap — one unanswered piece costs one short paragraph,
 * not the whole body. [textChunks] still cuts on a sentence end wherever the text offers one.
 */
internal const val MAX_TRANSLATION_CHUNK = 800

/**
 * Runs a piece of ML Kit work and turns every failure into a value. Only [CancellationException]
 * travels on: the reader cancelled the translation on purpose and the caller has to see that.
 *
 * Extracted so that the "an exception from ML Kit never leaves the engine" promise can be tested
 * without an emulator, a real database or a downloaded model.
 */
internal suspend fun <T> mlKitGuard(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}

/**
 * How a failure is shown to the reader. A failed model download is a connection problem; anything
 * else means the on-device model cannot be used right now — missing, not downloaded, or the SDK
 * itself is broken.
 */
internal fun mlKitError(error: Throwable): TranslationError = when (error) {
    is MlKitException -> TranslationError.NETWORK
    else -> TranslationError.LOCAL_MODEL
}
