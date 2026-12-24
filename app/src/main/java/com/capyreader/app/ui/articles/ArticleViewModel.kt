package com.capyreader.app.ui.articles

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.notifications.NotificationHelper
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationLanguages
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.translation.FallbackReason
import com.capyreader.app.translation.LanguageDecision
import com.capyreader.app.translation.LanguageDetector
import com.capyreader.app.translation.TranslationCoordinator
import com.capyreader.app.translation.TranslationEngines
import com.capyreader.app.translation.TranslationLanguageGate
import com.jocmp.capy.Account
import com.jocmp.capy.Article
import com.jocmp.capy.SavedSearch
import com.jocmp.capy.articles.ArticleContent
import com.jocmp.capy.articles.flatten
import com.jocmp.mallet.LinearArticle
import com.jocmp.capy.common.launchIO
import com.jocmp.capy.common.launchUI
import com.jocmp.capy.common.withUIContext
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.HtmlSegments
import com.jocmp.capy.translation.LlmConfig
import com.jocmp.capy.translation.TranslationBudget
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationProgress
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.fragmentHash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.capyreader.app.common.toast
import com.capyreader.app.R
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Backs a single [com.capyreader.app.ui.Route.ArticleDetail] entry. The [articleID] arrives as a
 * persistent reader surface. [load] swaps the displayed article (the entry uses a stable
 * contentKey so this ViewModel survives next/previous navigation), and it owns its own
 * full-content fetch/parse lifecycle.
 */
class ArticleViewModel(
    private val account: Account,
    private val appPreferences: AppPreferences,
    private val application: Application,
    private val notificationHelper: NotificationHelper,
    private val articleCutoff: ArticleSessionCutoff,
    private val aiKeyStore: AiKeyStorage,
    private val languageDetector: LanguageDetector,
    private val translationEngines: TranslationEngines,
    private val translationBudget: TranslationBudget,
    private val translationRecords: TranslationRecords,
    /**
     * 3B: every article translation goes through the chain. Built from [translationEngines] by
     * default, so the reader is one object away from the whole fallback.
     */
    private val translationCoordinator: TranslationCoordinator = TranslationCoordinator(translationEngines),
    /**
     * 0.5.37: a pass over the headlines when an article opens and the list still has lines the
     * cache does not hold ([com.capyreader.app.refresher.TitleTranslationQueue]). Null when the
     * module that owns the queue is not there — a test, a preview.
     */
    private val requestTitlePass: (() -> Unit)? = null,
) : AndroidViewModel(application) {
    private var fullContentJob: Job? = null
    private val statusMutex = Mutex()
    private var loadJob: Job? = null
    private var neighborJob: Job? = null


    /** P10: normalize, then the alphabet, then the detector, then the engine's own policy. */
    private val languageGate = TranslationLanguageGate(detect = languageDetector::detect)

    private var currentArticleID: String? = null
    // Identity alone is insufficient: an old fetch for A could finish after A → B → A.
    private var readerVisit = 0L
    private var fullContentRequest = 0L

    private fun activeVisit(id: String, visit: Long): Boolean =
        currentArticleID == id && readerVisit == visit

    var article by mutableStateOf<Article?>(null)
        private set

    var flattenedArticle by mutableStateOf<LinearArticle?>(null)
        private set

    var contentRevision by mutableIntStateOf(0)
        private set

    /**
     * B: the site refused the page — `403`, or a Cloudflare challenge. The reader draws the notice
     * in the body of the article, above the excerpt it could not replace; the toast that used to
     * say the same thing is not shown for this case any more.
     */
    var blockedBySite by mutableStateOf<ArticleContent.BlockedBySite?>(null)
        private set

    private var userRequestedFullContent = false

    private var translationJob: Job? = null

    /** True while [translationJob] is the quiet pass of [maybeAutoTranslate], not a tap. */
    private var translationJobIsAuto = false

    /**
     * Number of the newest translation pass. Every pass carries the number it was started with and
     * writes its answer only while that number is still the newest: a pass that lost its slot — a
     * tap outranks the quiet pass of the open — leaves the screen to the pass that replaced it.
     * Cancelling the job alone is not enough, a write that has no suspension point left still runs
     * after [Job.cancel].
     */
    @Volatile
    private var translationGeneration = 0L

    /**
     * True once a tap has answered "the article is already in this language". The quiet pass that
     * runs afterwards has nothing to add to that answer and writes no state of its own.
     */
    @Volatile
    private var sameLanguageAnswered = false

    private var originalArticle: Article? = null

    /** The article an automatic translation already ran for, so a return to it does not repeat. */
    private var autoTranslatedID: String? = null

    /**
     * 0.5.37: when the article on screen was last repainted with a partial translation. The chat
     * model hands its batches over as they land; repainting on every one of twenty batches would
     * re-flatten the article twenty times for no gain.
     */
    private var lastProgressDisplayAt = 0L

    var translationState by mutableStateOf<TranslationUiState>(TranslationUiState.NONE)
        private set

    var translationEvent by mutableStateOf<TranslationEvent?>(null)
        private set

    /**
     * 3B: a stand-in engine did the work, or the daily allowance ran out. Shown as a strip in the
     * reader, not as a snackbar: the article is there, the owner only needs to know whose work it is.
     */
    var translationNotice by mutableStateOf<TranslationNotice?>(null)
        private set

    var previousArticleID by mutableStateOf<String?>(null)
        private set

    var nextArticleID by mutableStateOf<String?>(null)
        private set

    val canSaveArticleExternally = account.canSaveArticleExternally.stateIn(viewModelScope)

    val source = account.source

    val savedSearches: Flow<List<SavedSearch>> = account.savedSearches

    /**
     * Loads [articleID] into the persistent reader surface. The previously loaded [article] is kept
     * until the new one resolves so the reader chrome stays present while the content swaps.
     * [searchQuery] scopes the neighbor query to the search results the article was opened from.
     */
    fun load(articleID: String, searchQuery: String? = null) {
        if (currentArticleID == articleID) {
            return
        }
        currentArticleID = articleID
        val visit = ++readerVisit
        val contentRequest = ++fullContentRequest
        autoTranslatedID = null
        // Stamp the session cutoff before marking anything read, so this-session reads stay
        // pinned in the neighbor set (and the article we're opening can be navigated back to).
        articleCutoff.start()

        userRequestedFullContent = false
        blockedBySite = null

        resetTranslation()
        fullContentJob?.cancel()
        loadJob?.cancel()
        neighborJob?.cancel()

        loadJob = viewModelScope.launchIO {
            val loaded = buildArticle(articleID) ?: return@launchIO
            if (!display(loaded, visit = visit, preserveStatus = false)) return@launchIO

            // 0.5.37: the headlines of the list keep being worked on while the reader reads an
            // article. A pass used to be asked for only after a refresh, so a pass that stopped
            // half-way left the rest of the list in its own language until the next refresh came.
            // The queue itself refuses when nothing can run (no engine, no key, no target
            // language), and a pass whose lines are all in the cache sends nothing.
            requestTitlePassIfEnabled()

            // Opening is not reading: the status moves only under the mode the owner picked.
            if (appPreferences.articleListOptions.markReadOnOpen.get() == MarkReadOnOpen.IMMEDIATELY) {
                withUIContext { if (activeVisit(articleID, visit)) enqueueStatus(articleID, read = true) }
            }

            if (loaded.fullContent == Article.FullContentState.LOADING) {
                // The translation waits for the fetch: [fetchFullContent] runs it once the whole
                // article is on screen, or over the feed text when the fetch fails.
                withUIContext {
                    if (activeVisit(articleID, visit) && fullContentRequest == contentRequest) {
                        fullContentJob = viewModelScope.launchIO { fetchFullContent(loaded, visit, contentRequest) }
                    }
                }
            } else if (!maybeShowCachedTranslation(current = loaded, target = targetLanguage(), visit = visit)) {
                withUIContext { if (activeVisit(articleID, visit)) maybeAutoTranslate(articleID) }
            }
        }

        neighborJob = viewModelScope.launchIO {
            val filter = appPreferences.filter.get()
            val (previous, next) = account.neighbors(
                filter = filter,
                sortOrder = appPreferences.articleListOptions.getSortOrder(filter).get(),
                since = articleCutoff.value,
                articleID = articleID,
                query = searchQuery,
            )
            withUIContext {
                if (activeVisit(articleID, visit)) {
                    previousArticleID = previous
                    nextArticleID = next
                }
            }
        }
    }

    /**
     * The reader reached the end of the article. Used by [MarkReadOnOpen.AFTER_SCROLL] only: the
     * article counts as read once it has been read through, never on open.
     */
    fun markReadAfterScroll() {
        val current = article ?: return

        if (current.read) return
        if (appPreferences.articleListOptions.markReadOnOpen.get() != MarkReadOnOpen.AFTER_SCROLL) {
            return
        }

        enqueueStatus(current.id, read = true)
    }

    fun toggleArticleRead() {
        val current = article ?: return
        enqueueStatus(current.id, read = !current.read)
    }

    fun toggleArticleStar() {
        val current = article ?: return
        enqueueStatus(current.id, starred = !current.starred)
    }

    // Called on Main; acquire the mutex in submission order. Preserve newer optimistic intents
    // while an older operation completes, and only reconcile the affected field and article.
    private val pendingStatus = mutableMapOf<Pair<String, Boolean>, Long>()
    private val lastConfirmedStatus = mutableMapOf<Pair<String, Boolean>, Boolean>()
    private var statusSequence = 0L

    private fun enqueueStatus(id: String, read: Boolean? = null, starred: Boolean? = null) {
        if (currentArticleID != id || article?.id != id) return
        val key = id to (read != null)
        val desired = read ?: starred ?: return
        val current = article ?: return
        lastConfirmedStatus.getOrPut(key) { if (read != null) current.read else current.starred }
        val sequence = ++statusSequence
        pendingStatus[key] = sequence
        article = article?.let { it.copy(read = read ?: it.read, starred = starred ?: it.starred) }
        viewModelScope.launch {
            statusMutex.withLock {
                val result = when {
                    read == true -> account.markRead(id)
                    read == false -> account.markUnread(id)
                    starred == true -> account.addStar(id)
                    else -> account.removeStar(id)
                }
                if (result.isSuccess) lastConfirmedStatus[key] = desired
                else application.toast(R.string.article_status_write_failed)
                if (pendingStatus[key] == sequence) {
                    if (result.isFailure) {
                        val actual = try {
                            withContext(Dispatchers.IO) { account.findArticle(id) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        val current = article
                        if (current?.id == id && currentArticleID == id && pendingStatus[key] == sequence) {
                            val previous = lastConfirmedStatus[key]
                            val verified = if (read != null) actual?.read ?: previous else actual?.starred ?: previous
                            if (verified != null) {
                                article = if (read != null) current.copy(read = verified)
                                else current.copy(starred = verified)
                            }
                        }
                    }
                    if (pendingStatus[key] == sequence) {
                        pendingStatus.remove(key)
                        lastConfirmedStatus.remove(key)
                    }
                }
                if (result.isSuccess && read == true && pendingStatus[key] == null) {
                    notificationHelper.dismissNotifications(listOf(id))
                }
            }
        }
    }

    fun fetchFullContentAsync(target: Article? = article) {
        target ?: return
        if (currentArticleID != target.id || article?.id != target.id) return

        userRequestedFullContent = true
        resetTranslation()
        fullContentJob?.cancel()
        val visit = readerVisit
        val request = ++fullContentRequest
        val loading = article!!.copy(fullContent = Article.FullContentState.LOADING)
        article = loading

        fullContentJob = viewModelScope.launchIO {
            if (enableStickyFullContent && !account.isFullContentEnabled(feedID = target.feedID)) {
                account.enableStickyContent(target.feedID)
            }
            fetchFullContent(loading, visit, request)
        }
    }

    fun resetFullContent() {
        val current = article ?: return
        if (currentArticleID != current.id) return
        fullContentJob?.cancel()
        resetTranslation()
        val visit = readerVisit
        val request = ++fullContentRequest

        viewModelScope.launchIO {
            display(
                current.copy(
                    content = current.defaultContent,
                    fullContent = Article.FullContentState.NONE
                ),
                visit = visit,
                request = request,
                onDisplayed = { contentRevision++ },
            )
        }

        if (enableStickyFullContent) {
            viewModelScope.launch { account.disableStickyContent(current.feedID) }
        }
    }

    fun deletePage(articleID: String) {
        viewModelScope.launchIO { account.deletePage(articleID) }
    }

    fun saveArticleExternallyAsync(articleID: String, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launchIO {
            val result = account.saveArticleExternally(articleID)
            withUIContext { onComplete(result) }
        }
    }

    fun getArticleLabels(articleID: String?): Flow<List<String>> {
        articleID ?: return emptyFlow()
        return account.getArticleSavedSearches(articleID)
    }

    fun addLabelAsync(articleID: String, savedSearchID: String) {
        viewModelScope.launchIO { account.addSavedSearch(articleID, savedSearchID) }
    }

    fun removeLabelAsync(articleID: String, savedSearchID: String) {
        viewModelScope.launchIO { account.removeSavedSearch(articleID, savedSearchID) }
    }

    suspend fun createLabel(articleID: String, name: String): Result<String> {
        return account.createSavedSearch(name).fold(
            onSuccess = { labelID ->
                account.addSavedSearch(articleID, labelID).fold(
                    onSuccess = { Result.success(labelID) },
                    onFailure = { Result.failure(it) }
                )
            },
            onFailure = { Result.failure(it) }
        )
    }

    /**
     * Translates the article through the user's model, block by block. Without a key (or without a
     * configured endpoint/model) it reports [TranslationUiState.NOT_CONFIGURED]: the reader points
     * at the settings, it never opens an external translator on its own.
     *
     * [auto] is the open-the-article path (see [maybeAutoTranslate]): it stays quiet — no
     * "already in this language" notice, no error snackbar — and leaves the original in place.
     */
    fun translateAsync(auto: Boolean = false) {
        val current = article ?: return
        val visit = readerVisit
        if (!activeVisit(current.id, visit)) return
        val target = targetLanguage()

        val running = translationJob?.takeIf { it.isActive }

        if (running != null) {
            // One pass at a time - but a tap outranks the quiet pass of the open: the reader asked
            // out loud, so the dropped tap used to leave the pass's silent "none" on screen and no
            // answer at all. The pass is cancelled instead, and the tap answers.
            if (auto || !translationJobIsAuto) return

            running.cancel()
        }

        translationJobIsAuto = auto
        val generation = ++translationGeneration

        translationJob = viewModelScope.launchIO {

            // Nothing picked to translate onto: no request is built, and a tap says why instead of
            // doing nothing.
            if (target.isBlank()) {
                if (!auto) {
                    withUIContextIfCurrent(generation) {
                        translationState = TranslationUiState.NOT_CONFIGURED
                    }
                }
                return@launchIO
            }

            // "Manually" means the owner only ever uses "Open in Google Translate"; there is no
            // engine to call and nothing to report.
            val option = articleEngineOption

            if (option == TranslationEngineOption.MANUAL) return@launchIO

            val config = LlmConfig(
                endpoint = appPreferences.aiEndpoint.get(),
                model = appPreferences.aiModel.get(),
            )

            val llmReady = aiKeyStore.hasKey && config.isConfigured

            // The chat model with no key is the owner's choice not yet finished: the reader points
            // at the settings. Google — what a build translates with by default — needs no key at
            // all, so this gate only bites on an engine the owner picked himself.
            if (needsModelConfig(option) && !llmReady) {
                if (!auto) {
                    withUIContextIfCurrent(generation) {
                        translationState = TranslationUiState.NOT_CONFIGURED
                    }
                }
                return@launchIO
            }

            if (!auto) {
                withUIContextIfCurrent(generation) {
                    translationState = TranslationUiState.DETECTING
                }
            }

            // The whole article first — the feed's excerpt is what leaves a translated title over
            // an original body — and the excerpt only when the fetch has already failed.
            val source = articleForTranslation(current, visit, generation, target)
            val fromExcerpt = source.fullContent != Article.FullContentState.LOADED

            // "All articles" drops the same-language check: an article already in the target
            // language is translated too, so the engine must not skip it either.
            val translateEverything =
                appPreferences.translationLanguages.get() == TranslationLanguages.ALL

            // P10: the alphabet settles a body whose script cannot be the target before the
            // detector is asked, and a body no detector can name is not taken for the target.
            val onDevice = option == TranslationEngineOption.MLKIT

            val decision = if (translateEverything) {
                null
            } else {
                withContext(Dispatchers.Default) {
                    languageGate.decide(text = source.content, target = target, onDevice = onDevice)
                }
            }

            if (decision?.action == LanguageDecision.Action.SAME_LANGUAGE) {
                withUIContextIfCurrent(generation) {
                    if (auto) {
                        translationState = TranslationUiState.NONE
                    } else {
                        // The reader asked out loud and got the answer: the quiet pass that comes
                        // after this one has nothing to add to it.
                        sameLanguageAnswered = true
                        translationState = TranslationUiState.SAME_LANGUAGE
                    }
                }
                return@launchIO
            }

            if (decision?.action == LanguageDecision.Action.LEAVE_ORIGINAL) {
                // P10: the on-device engine cannot translate from a language it cannot name, so the
                // article keeps its words and nothing is cached — a later attempt may name it.
                if (!auto) {
                    withUIContextIfCurrent(generation) {
                        translationState = TranslationUiState.NONE
                    }
                }
                return@launchIO
            }

            withUIContextIfCurrent(generation) { originalArticle = source }

            withUIContextIfCurrent(generation) {
                translationState = TranslationUiState.TRANSLATING(0, 1)
            }

            // 0.5.37: the article is shown as it is translated, batch by batch. The engine hands
            // every batch that landed in the cache over on the request's callback; the batches not
            // translated yet keep the source words (the HTML comes from the engine already merged),
            // and the indicator counts the blocks of the article that are in.
            val progress = Channel<TranslationProgress>(Channel.CONFLATED)
            var shownPartial = false

            // 3B: one door. The chain tries the picked engine, then the other online engine, then
            // the on-device one, and the article comes back translated by whoever answered first.
            val outcome = coroutineScope {
                val painter = launch {
                    for (update in progress) {
                        if (applyTranslationProgress(update, source = source, generation = generation, visit = visit, target = target)) {
                            shownPartial = true
                        }
                    }
                }

                val answer = try {
                    translationCoordinator.translate(
                        requested = option,
                        request = TranslationRequest(
                            articleID = source.id,
                            title = source.title,
                            html = source.content,
                            targetLanguage = target,
                            detectedLanguage = if (translateEverything) null else decision?.language,
                            skippedByAlphabet = if (decision?.byAlphabet == true) 1 else 0,
                            onProgress = { update -> progress.trySend(update) },
                            cleanup = appPreferences.cleanupOptions,
                        ),
                        ready = { candidate -> !needsModelConfig(candidate) || llmReady },
                    )
                } finally {
                    // Closed before the last display below: every partial the engine handed over is
                    // painted (or skipped by the throttle) before the finished article replaces it.
                    progress.close()
                    painter.join()
                }

                answer
            }

            val result = outcome.result

            if (result.translated > 0) {
                val published = display(
                    source.copy(
                        title = result.title,
                        content = result.html,
                    ),
                    generation = generation,
                    visit = visit,
                    language = target,
                )
                if (!published) return@launchIO
            } else if (shownPartial) {
                // The engine showed part of the article and then failed altogether: what is on
                // screen is not the answer, so the article goes back to its own words and the
                // state below says there was no translation.
                display(source, generation = generation, visit = visit, language = target)
            }

            val failure = result.error

            withUIContextIfCurrent(generation) {
                if (!activeVisit(current.id, visit) || targetLanguage() != target) return@withUIContextIfCurrent
                // 3B: whose work the reader is looking at. Cleared by the next pass, so a manual
                // "Retry" takes the strip away and the answer decides whether it comes back.
                translationNotice = if (outcome.standsIn) {
                    TranslationNotice(
                        engine = option,
                        reason = outcome.reason ?: FallbackReason.OTHER,
                    )
                } else {
                    null
                }

                // P8a: a translated title over a body that never reached the engine is not a
                // translated article. The reader used to call it translated because one segment of
                // one — the title — had come back.
                val bodyUntouched = result.bodyTotal > 0 && result.bodyTranslated == 0

                translationState = when {
                    result.translated == 0 -> if (failure != null && !auto) {
                        TranslationUiState.ERROR(failure)
                    } else {
                        TranslationUiState.NONE
                    }

                    bodyUntouched -> TranslationUiState.ERROR(
                        failure ?: TranslationError.EMPTY_ANSWER
                    )

                    failure != null || fromExcerpt || result.translated < result.total ->
                        TranslationUiState.TRANSLATED_PARTIAL(fromExcerpt = fromExcerpt)

                    else -> TranslationUiState.TRANSLATED
                }

                translationEvent = if (auto) {
                    null
                } else {
                    when {
                        failure == TranslationError.BUDGET -> TranslationEvent.BudgetExhausted(
                            limit = translationBudget.limit()
                        )

                        result.translated < result.total -> TranslationEvent.Partial(
                            translated = result.translated,
                            total = result.total,
                            error = failure,
                        )

                        else -> null
                    }
                }
            }
        }
    }

    fun showOriginal() {
        val original = originalArticle ?: return

        translationJob?.cancel()
        val generation = ++translationGeneration
        val visit = readerVisit

        viewModelScope.launchIO {
            display(original, generation, visit = visit)
            withUIContextIfCurrent(generation) {
                translationState = TranslationUiState.NONE
                translationNotice = null
            }
        }
    }

    fun onTranslationEventShown() {
        translationEvent = null
    }

    /**
     * The one door to [translationState] and [translationEvent] from a translation pass. The block
     * runs only while [generation] is still the newest pass and that pass has not been cancelled:
     * cancelling a job does not stop a write that has no suspension point left, which is how a
     * silent pass used to land "none" on top of the answer a tap had just given. The quiet pass
     * also steps back where a tap has already answered the language question — the reader asked
     * out loud, so the pass leaves that answer alone.
     */
    private suspend fun withUIContextIfCurrent(generation: Long, block: () -> Unit) {
        withUIContext {
            if (generation != translationGeneration) return@withUIContext
            if (!currentCoroutineContext().isActive) return@withUIContext
            if (translationJobIsAuto && sameLanguageAnswered) return@withUIContext

            block()
        }
    }

    /** 0.5.37: asks the queue for a pass over the headlines, when a pass can run at all. */
    private fun requestTitlePassIfEnabled() {
        val request = requestTitlePass ?: return

        if (!translationEnabled) return
        if (targetLanguage().isBlank()) return
        if (translationJobIsAuto && sameLanguageAnswered) return

        request()
    }

    /**
     * 0.5.37: one partial answer of the model while the rest of the article is still travelling.
     * The blocks already translated are shown in their places, the rest keep their own words (the
     * engine sends the article merged with the source), the bar says how many blocks of how many
     * are in. Returns whether the article was repainted, so the caller can put it back to the
     * original when the pass ends with nothing translated at all.
     */
    private suspend fun applyTranslationProgress(
        progress: TranslationProgress,
        source: Article,
        generation: Long,
        visit: Long,
        target: String,
    ): Boolean {
        if (progress.translated <= 0) return false

        withUIContextIfCurrent(generation) {
            translationState = TranslationUiState.TRANSLATING(
                translated = progress.translated,
                total = maxOf(progress.total, 1),
            )
        }

        val now = System.currentTimeMillis()

        if (now - lastProgressDisplayAt < PROGRESS_DISPLAY_INTERVAL_MILLIS) return false

        lastProgressDisplayAt = now

        return display(
            source.copy(title = progress.title, content = progress.html),
            generation = generation,
            visit = visit,
            language = target,
        )
    }

    /**
     * Translates once, when the article opens, if the owner asked for it: the switch is on, a key
     * and a model are set, and today's budget has room. The whole article has to be there first:
     * [buildArticle] fetches it, [fetchFullContent] calls back here when it lands or fails, and the
     * feed's excerpt is translated only when there is nothing more to wait for. Cached blocks cost
     * nothing, so a repeat visit makes no request. When anything is missing the original stays,
     * silently.
     */
    private fun maybeAutoTranslate(articleID: String) {
        if (currentArticleID != articleID || article?.id != articleID) return
        if (article?.fullContent == Article.FullContentState.LOADING) return
        if (appPreferences.translationTrigger.get() != TranslationTrigger.ON_OPEN) return
        if (autoTranslatedID == articleID) return
        if (article?.content.isNullOrBlank()) return
        if (translationJob?.isActive == true) return
        if (targetLanguage().isBlank()) return
        // 0.5.36: a feed the owner excluded is never translated on open either.
        if (article?.feedID in appPreferences.translationDisabledFeeds.get()) return

        // 3B: a missing key and a spent allowance are not reasons to stay quiet any more — the chain
        // has Google and the on-device engine behind the chat model, and neither costs a character.
        if (articleEngineOption == TranslationEngineOption.MANUAL) return

        autoTranslatedID = articleID
        translateAsync(auto = true)
    }

    /**
     * Shows the translation a background pass already stored for this article without asking any
     * engine: the cache is keyed by the block itself, so a hit is this article's own text. Returns
     * true when the whole article was covered — the pass promised that article and nothing is left
     * to do; a partly covered article is shown as far as it goes and the caller carries on.
     */
    private suspend fun maybeShowCachedTranslation(
        current: Article,
        target: String,
        visit: Long,
        request: Long? = null,
    ): Boolean {
        if (!translationEnabled) return false
        if (target.isBlank()) return false
        if (current.content.isBlank()) return false

        val generation = withUIContext {
            translationGeneration.takeIf { activeVisit(current.id, visit) && targetLanguage() == target }
        } ?: return false
        val segments = HtmlSegments.parse(html = current.content, title = current.title)

        if (segments.segments.isEmpty()) return false

        val hashes = segments.segments.associateWith { fragmentHash(it.html) }
        val cached = translationRecords.findByHashes(
            sourceHashes = hashes.values.distinct(),
            targetLanguage = target,
            engine = articleEngineOption.id,
        )

        if (cached.isEmpty()) return false

        val translations = segments.segments.mapNotNull { segment ->
            hashes[segment]?.let(cached::get)?.let { translated -> segment.index to translated }
        }.toMap()

        if (translations.isEmpty()) return false

        val merged = segments.merge(translations)
        val complete = translations.size == segments.segments.size

        return display(
            current.copy(title = merged.title, content = merged.html),
            generation = generation,
            visit = visit,
            request = request,
            language = target,
            onDisplayed = {
                originalArticle = current
                translationState = if (complete) {
                    TranslationUiState.TRANSLATED
                } else {
                    TranslationUiState.TRANSLATED_PARTIAL(fromExcerpt = false)
                }
                if (complete) autoTranslatedID = current.id
            },
        ) && complete
    }

    private fun resetTranslation() {
        translationJob?.cancel()
        translationJob = null
        translationJobIsAuto = false
        // Nothing of the pass that was running may be written from here on.
        translationGeneration++
        sameLanguageAnswered = false
        originalArticle = null
        lastProgressDisplayAt = 0L
        translationState = TranslationUiState.NONE
        translationEvent = null
        translationNotice = null
    }

    /**
     * The explicit code the owner picked, or an empty string while nothing is picked. No system
     * fallback: a phone in English says nothing about where the owner wants the article, so an
     * empty setting means "not configured" and every path below sends nothing.
     */
    private fun targetLanguage(): String = appPreferences.translationTargetLanguage.get()

    private suspend fun display(
        article: Article,
        generation: Long? = null,
        visit: Long,
        request: Long? = null,
        language: String? = null,
        preserveStatus: Boolean = true,
        onDisplayed: () -> Unit = {},
    ): Boolean {
        // 0.5.58: the reader shows the same clean article the translator is asked about.
        val cleanup = appPreferences.cleanupOptions
        val flattened = withContext(Dispatchers.Default) { article.flatten(cleanup) }
        return withUIContext {
            if (!activeVisit(article.id, visit) ||
                (request != null && request != fullContentRequest) ||
                (generation != null && generation != translationGeneration) ||
                (language != null && language != targetLanguage())
            ) return@withUIContext false
            val current = this@ArticleViewModel.article
            Snapshot.withMutableSnapshot {
                this@ArticleViewModel.article = if (current?.id == article.id) article.copy(
                    read = if (preserveStatus || pendingStatus.containsKey(article.id to true)) current.read else article.read,
                    starred = if (preserveStatus || pendingStatus.containsKey(article.id to false)) current.starred else article.starred,
                ) else article
                this@ArticleViewModel.flattenedArticle = flattened
            }
            onDisplayed()
            true
        }
    }

    private suspend fun buildArticle(articleID: String): Article? {
        val found = account.findArticle(articleID = articleID) ?: return null

        val stickyFullContent = enableStickyFullContent && found.enableStickyFullContent
        // Every translation runs on the whole article, never on the feed's excerpt: translating the
        // excerpt is what left the owner with a translated title only. So the full text is asked for
        // whenever an engine may translate this article at all, not only under "on open".
        val loadFullContent = stickyFullContent || (translationEnabled && found.canFetchFullContent)

        val content = when {
            stickyFullContent -> ""
            else -> found.defaultContent
        }

        // The read flag is whatever the database says: opening an article must not fake it, or the
        // list shows "read" for a status that was never written.
        return found.copy(
            content = content,
            fullContent = if (loadFullContent) {
                Article.FullContentState.LOADING
            } else {
                Article.FullContentState.NONE
            }
        )
    }

    /**
     * The article a translation runs on. The reader asks the extractor for the whole page first and
     * carries on with whatever is on screen when the page cannot be fetched: a translation of the
     * feed's excerpt is still better than none, as long as the reader is told it is an excerpt.
     *
     * A fetch already in flight is awaited rather than repeated, and a page that already failed is
     * not asked for again on every press of the button.
     */
    private suspend fun articleForTranslation(
        current: Article, visit: Long, generation: Long, target: String,
    ): Article {
        if (current.fullContent == Article.FullContentState.LOADING) {
            fullContentJob?.join()

            return article?.takeIf { it.id == current.id } ?: current
        }

        if (current.fullContent != Article.FullContentState.NONE) return current
        if (!current.canFetchFullContent) return current

        return account.fetchFullContent(current).fold(
            onSuccess = { value ->
                val full = current.copy(
                    content = value,
                    fullContent = Article.FullContentState.LOADED,
                )

                display(full, generation = generation, visit = visit, language = target)

                full
            },
            onFailure = { throwable ->
                CapyLog.warn(
                    "full_content",
                    mapOf(
                        "stage" to "translate",
                        "error_type" to throwable::class.simpleName,
                        "error_message" to throwable.message,
                    )
                )

                current
            },
        )
    }

    private suspend fun fetchFullContent(article: Article, visit: Long, request: Long) {
        account.fetchFullContent(article).fold(
            onSuccess = { value ->
                val full = article.copy(
                    content = richerContent(feedContent = article.defaultContent, extractedContent = value),
                    fullContent = Article.FullContentState.LOADED,
                )
                if (!display(full, visit = visit, request = request, onDisplayed = {
                        blockedBySite = null
                        if (userRequestedFullContent) contentRevision++
                    })) return
                if (!maybeShowCachedTranslation(full, targetLanguage(), visit, request)) {
                    withUIContext {
                        if (activeVisit(article.id, visit) && request == fullContentRequest) {
                            maybeAutoTranslate(article.id)
                        }
                    }
                }
            },
            onFailure = { error ->
                val excerpt = article.copy(
                    content = article.defaultContent,
                    fullContent = Article.FullContentState.ERROR,
                )
                if (!display(excerpt, visit = visit, request = request, onDisplayed = {
                        blockedBySite = error as? ArticleContent.BlockedBySite
                        if (blockedBySite == null) context.showFullContentErrorToast(error)
                    })) return
                CapyLog.warn(
                    "full_content",
                    mapOf("error_type" to error::class.simpleName, "error_message" to error.message),
                )
                if (!maybeShowCachedTranslation(excerpt, targetLanguage(), visit, request)) {
                    withUIContext {
                        if (activeVisit(article.id, visit) && request == fullContentRequest) {
                            maybeAutoTranslate(article.id)
                        }
                    }
                }
            },
        )
    }

    override fun onCleared() {
        super.onCleared()
        // The reader left the back stack: end the session so the next open starts a fresh cutoff
        // rather than reusing this session's (next/previous keep the same instance, so they don't
        // trigger this).
        articleCutoff.reset()
    }

    private val enableStickyFullContent: Boolean
        get() = appPreferences.enableStickyFullContent.get()

    /**
     * P1: the engine of the article body — the article row of the translation settings, or the one
     * engine every place shares. While nothing is picked the build's own default wins, so an
     * install from 0.5.8 keeps translating exactly as it did. A stored answer this build cannot
     * translate with is read through [TranslationEngines.resolve], so it shows the engine that
     * really does the work instead of a dead one.
     */
    private val articleEngineOption: TranslationEngineOption
        get() = translationEngines.resolve(
            translationEngines.selectedOption(appPreferences.storedArticleEngine)
        )

    /**
     * The chat model needs an endpoint and a key before it can be called; an on-device engine and
     * Google carry their own model and are asked for nothing here.
     */
    private fun needsModelConfig(option: TranslationEngineOption): Boolean {
        return option == TranslationEngineOption.LLM
    }

    /** True when an engine may translate an article at all: a real engine and "never" not picked. */
    private val translationEnabled: Boolean
        get() = appPreferences.translationTrigger.get() != TranslationTrigger.NEVER &&
            articleEngineOption != TranslationEngineOption.MANUAL

    /** Mercury can only fetch a page the article links to; a saved page without a link has none. */
    private val Article.canFetchFullContent: Boolean
        get() = url != null

    private val context: Context
        get() = application.applicationContext
}

/**
 * The fetched page is not always the better text. yaplakal.com lays the first post out on tables,
 * which the generic extractor clears away as boilerplate: the page came back as its own chrome
 * (date line, "Понравился пост?", login notice, list of readers) and the reader showed that
 * instead of the post the feed had already given in full. So the two are compared by their
 * visible text — tags stripped, whitespace collapsed — and the feed wins whenever the page turned
 * out poorer. A page that is richer than the feed is still taken as is.
 */
internal fun richerContent(
    feedContent: String,
    extractedContent: String,
): String {
    val extracted = visibleTextLength(extractedContent)

    if (extracted == 0) return feedContent

    return if (extracted < visibleTextLength(feedContent)) feedContent else extractedContent
}

/** 0.5.37: the least time between two repaints of the article with a partial translation. */
private const val PROGRESS_DISPLAY_INTERVAL_MILLIS = 350L

private val HTML_TAG = Regex("<[^>]*>")
private val WHITESPACE = Regex("\\s+")

/** Length of the text a reader actually sees: markup dropped, runs of whitespace collapsed. */
private fun visibleTextLength(html: String): Int =
    html.replace(HTML_TAG, " ").replace(WHITESPACE, " ").trim().length

