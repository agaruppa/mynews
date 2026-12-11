package com.capyreader.app.ui.articles.search

import com.jocmp.capy.news.ExternalHeadline
import com.jocmp.capy.news.ExternalNewsSearch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Which source the search overlay is looking at. */
enum class SearchScope {
    SUBSCRIPTIONS,
    EXTERNAL,
}

sealed class ExternalSearchResults {
    data object Idle : ExternalSearchResults()

    data object Loading : ExternalSearchResults()

    data class Loaded(val headlines: List<ExternalHeadline>) : ExternalSearchResults()

    data object Empty : ExternalSearchResults()

    /** One line for the user: the network is down, Bing changed the feed, nothing was parsed. */
    data object Error : ExternalSearchResults()
}

/**
 * The web tab of M6. It is not a per-keystroke search: [submit] runs after a short debounce and is
 * called when the user switches to the external tab or asks again, so typing a word does not hit
 * Bing on every letter.
 */
class ExternalSearchState(
    private val search: ExternalNewsSearch,
    private val scope: CoroutineScope,
    private val debounce: Duration = 400.milliseconds,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _results = MutableStateFlow<ExternalSearchResults>(ExternalSearchResults.Idle)

    val results: StateFlow<ExternalSearchResults> = _results

    private var job: Job? = null

    fun submit(query: String) {
        job?.cancel()

        if (query.isBlank()) {
            _results.value = ExternalSearchResults.Idle
            return
        }

        job = scope.launch(dispatcher) {
            delay(debounce)
            _results.value = ExternalSearchResults.Loading

            _results.value = search.search(query).fold(
                onSuccess = { headlines ->
                    if (headlines.isEmpty()) {
                        ExternalSearchResults.Empty
                    } else {
                        ExternalSearchResults.Loaded(headlines)
                    }
                },
                onFailure = { ExternalSearchResults.Error },
            )
        }
    }

    fun clear() {
        job?.cancel()
        _results.value = ExternalSearchResults.Idle
    }
}
