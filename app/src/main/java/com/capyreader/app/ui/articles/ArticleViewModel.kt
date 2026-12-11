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
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.fragmentHash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
) : AndroidViewModel(application) {
    private var fullContentJob: Job? = null

    /** P10: normalize, then the alphabet, then the detector, then the engine's own policy. */
    private val languageGate = TranslationLanguageGate(detect = languageDetector::detect)

    private var currentArticleID: String? = null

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
        // Stamp the session cutoff before marking anything read, so this-session reads stay
        // pinned in the neighbor set (and the article we're opening can be navigated back to).
        articleCutoff.start()

        userRequestedFullContent = false
        blockedBySite = null

        resetTranslation()

        viewModelScope.launchIO {
            val loaded = buildArticle(articleID) ?: return@launchIO
            display(loaded)

            // Opening is not reading: the status moves only under the mode the owner picked.
            if (appPreferences.articleListOptions.markReadOnOpen.get() == MarkReadOnOpen.IMMEDIATELY) {
                launchIO { markRead(articleID) }
            }

            if (loaded.fullContent == Article.FullContentState.LOADING) {
                // The translation waits for the fetch: [fetchFullContent] runs it once the whole
                // article is on screen, or over the feed text when the fetch fails.
                fullContentJob?.cancel()
                fullContentJob = viewModelScope.launchIO { fetchFullContent(loaded) }
            } else if (!maybeShowCachedTranslation(current = loaded, target = targetLanguage())) {
                maybeAutoTranslate(articleID)
            }
        }

        viewModelScope.launchIO {
            val filter = appPreferences.filter.get()
            val (previous, next) = account.neighbors(
                filter = filter,
                sortOrder = appPreferences.articleListOptions.getSortOrder(filter).get(),
                since = articleCutoff.value,
                articleID = articleID,
                query = searchQuery,
            )
            previousArticleID = previous
            nextArticleID = next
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

        article = current.copy(read = true)
        viewModelScope.launchIO { markRead(current.id) }
    }

    fun toggleArticleRead() {
        val current = article ?: return

        viewModelScope.launch {
            if (current.read) markUnread(current.id) else markRead(current.id)
        }

        article = current.copy(read = !current.read)
    }

    fun toggleArticleStar() {
        val current = article ?: return

        viewModelScope.launch {
            if (current.starred) removeStar(current.id) else addStar(current.id)
        }

        article = current.copy(starred = !current.starred)
    }

    fun fetchFullContentAsync(target: Article? = article) {
        target ?: return

        userRequestedFullContent = true

        resetTranslation()

        viewModelScope.launchIO {
            if (enableStickyFullContent && !account.isFullContentEnabled(feedID = target.feedID)) {
                account.enableStickyContent(target.feedID)
            }

            article = target.copy(fullContent = Article.FullContentState.LOADING)
            article?.let { fetchFullContent(it) }
        }
    }

    fun resetFullContent() {
        val current = article ?: return

        viewModelScope.launchIO {
            display(
                current.copy(
                    content = current.defaultContent,
                    fullContent = Article.FullContentState.NONE
                )
            )
            contentRevision++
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
            val target = targetLanguage()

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
            val source = articleForTranslation(current)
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

            originalArticle = source

            withUIContextIfCurrent(generation) {
                translationState = TranslationUiState.TRANSLATING(0, 1)
            }

            // 3B: one door. The chain tries the picked engine, then the other online engine, then
            // the on-device one, and the article comes back translated by whoever answered first.
            val outcome = translationCoordinator.translate(
                requested = option,
                request = TranslationRequest(
                    articleID = source.id,
                    title = source.title,
                    html = source.content,
                    targetLanguage = target,
                    detectedLanguage = if (translateEverything) null else decision?.language,
                    skippedByAlphabet = if (decision?.byAlphabet == true) 1 else 0,
                ),
                ready = { candidate -> !needsModelConfig(candidate) || llmReady },
            )

            val result = outcome.result

            if (result.translated > 0) {
                display(
                    source.copy(
                        title = result.title,
                        content = result.html,
                    )
                )
            }

            val failure = result.error

            withUIContextIfCurrent(generation) {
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

        viewModelScope.launchIO {
            display(original)
            withUIContext {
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

    /**
     * Translates once, when the article opens, if the owner asked for it: the switch is on, a key
     * and a model are set, and today's budget has room. The whole article has to be there first:
     * [buildArticle] fetches it, [fetchFullContent] calls back here when it lands or fails, and the
     * feed's excerpt is translated only when there is nothing more to wait for. Cached blocks cost
     * nothing, so a repeat visit makes no request. When anything is missing the original stays,
     * silently.
     */
    private fun maybeAutoTranslate(articleID: String) {
        if (article?.fullContent == Article.FullContentState.LOADING) return
        if (appPreferences.translationTrigger.get() != TranslationTrigger.ON_OPEN) return
        if (autoTranslatedID == articleID) return
        if (article?.content.isNullOrBlank()) return
        if (translationJob?.isActive == true) return
        if (targetLanguage().isBlank()) return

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
    private suspend fun maybeShowCachedTranslation(current: Article, target: String): Boolean {
        if (!translationEnabled) return false
        if (target.isBlank()) return false
        if (current.content.isBlank()) return false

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

        originalArticle = current
        display(current.copy(title = merged.title, content = merged.html))

        translationState = if (complete) {
            TranslationUiState.TRANSLATED
        } else {
            TranslationUiState.TRANSLATED_PARTIAL(fromExcerpt = false)
        }

        if (complete) {
            // A complete cached translation is the whole job: an engine has nothing to add.
            autoTranslatedID = current.id
        }

        return complete
    }

    private fun resetTranslation() {
        translationJob?.cancel()
        translationJob = null
        translationJobIsAuto = false
        // Nothing of the pass that was running may be written from here on.
        translationGeneration++
        sameLanguageAnswered = false
        originalArticle = null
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

    private suspend fun display(article: Article) {
        val flattened = withContext(Dispatchers.Default) { article.flatten() }

        Snapshot.withMutableSnapshot {
            this.article = article
            this.flattenedArticle = flattened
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
    private suspend fun articleForTranslation(current: Article): Article {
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

                display(full)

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

    private suspend fun fetchFullContent(article: Article) {
        account.fetchFullContent(article).fold(
            onSuccess = { value ->
                if (this.article?.id == article.id) {
                    blockedBySite = null

                    val body = richerContent(
                        feedContent = article.defaultContent,
                        extractedContent = value,
                    )

                    display(
                        article.copy(
                            content = body,
                            fullContent = Article.FullContentState.LOADED
                        )
                    )

                    if (userRequestedFullContent) {
                        contentRevision++
                    }

                    val full = article.copy(
                        content = body,
                        fullContent = Article.FullContentState.LOADED,
                    )

                    if (!maybeShowCachedTranslation(current = full, target = targetLanguage())) {
                        maybeAutoTranslate(article.id)
                    }
                }
            },
            onFailure = {
                if (this.article?.id != article.id) return
                val excerpt = article.copy(
                    content = article.defaultContent,
                    fullContent = Article.FullContentState.ERROR
                )
                display(excerpt)

                CapyLog.warn(
                    "full_content",
                    mapOf(
                        "error_type" to it::class.simpleName,
                        "error_message" to it.message
                    )
                )

                viewModelScope.launchUI {
                    val blocked = it as? ArticleContent.BlockedBySite

                    // B: the site refused the page — the reader draws the notice in the body
                    // instead of a toast, and only that notice.
                    blockedBySite = blocked

                    if (blocked == null) {
                        context.showFullContentErrorToast(it)
                    }
                }

                // No full text: show what the background pass already translated for the feed's
                // text, and only then ask an engine. The cache key is the excerpt, so the pass's
                // work would otherwise be paid for twice, from an article that never loads.
                if (!maybeShowCachedTranslation(current = excerpt, target = targetLanguage())) {
                    maybeAutoTranslate(article.id)
                }
            }
        )
    }

    private suspend fun markRead(articleID: String) {
        account.markRead(articleID)
        notificationHelper.dismissNotifications(listOf(articleID))
    }

    private suspend fun markUnread(articleID: String) {
        account.markUnread(articleID)
    }

    private fun addStar(articleID: String) {
        viewModelScope.launchIO { account.addStar(articleID) }
    }

    private suspend fun removeStar(articleID: String) {
        account.removeStar(articleID)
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

private val HTML_TAG = Regex("<[^>]*>")
private val WHITESPACE = Regex("\\s+")

/** Length of the text a reader actually sees: markup dropped, runs of whitespace collapsed. */
private fun visibleTextLength(html: String): Int =
    html.replace(HTML_TAG, " ").replace(WHITESPACE, " ").trim().length

