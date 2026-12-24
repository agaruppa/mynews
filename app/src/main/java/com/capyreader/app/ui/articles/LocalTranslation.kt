package com.capyreader.app.ui.articles

import androidx.compose.runtime.compositionLocalOf
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.translation.FallbackReason
import com.jocmp.capy.translation.TranslationError

sealed interface TranslationUiState {
    data object NONE : TranslationUiState

    data object DETECTING : TranslationUiState

    data class TRANSLATING(val translated: Int = 0, val total: Int = 0) : TranslationUiState

    data object TRANSLATED : TranslationUiState

    /**
     * Something is translated but not the whole article: either the page could not be fetched and
     * the feed's excerpt was translated instead, or some blocks failed. Before this the reader
     * showed one translated segment of one as a translated article.
     */
    data class TRANSLATED_PARTIAL(val fromExcerpt: Boolean = false) : TranslationUiState

    data object SAME_LANGUAGE : TranslationUiState

    data class ERROR(val error: TranslationError?) : TranslationUiState

    /**
     * No key, or no endpoint/model: translating inside the app is impossible until the AI settings
     * are filled in. The reader offers the settings instead of opening an external translator.
     */
    data object NOT_CONFIGURED : TranslationUiState
}

sealed interface TranslationEvent {
    data class Partial(
        val translated: Int,
        val total: Int,
        val error: TranslationError?,
    ) : TranslationEvent

    data class BudgetExhausted(val limit: Int) : TranslationEvent
}

/**
 * 3B: the picked engine refused and a stand-in translated the article, or the daily allowance ran
 * out. A strip above the article says so, with a "Retry" beside it — never a snackbar: the article
 * is translated, and a message that disappears is no answer to "whose translation is this".
 */
data class TranslationNotice(
    val engine: TranslationEngineOption,
    val reason: FallbackReason,
)

data class TranslationActions(
    val state: TranslationUiState = TranslationUiState.NONE,
    val event: TranslationEvent? = null,
    val notice: TranslationNotice? = null,
    val translate: () -> Unit = {},
    val showOriginal: () -> Unit = {},
    val onEventShown: () -> Unit = {},
    val openAiSettings: () -> Unit = {},
)

val LocalTranslation = compositionLocalOf { TranslationActions() }
