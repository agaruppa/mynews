package com.capyreader.app.ui.articles.search

import com.jocmp.capy.Account
import com.jocmp.capy.channels.FeedCandidate
import com.jocmp.capy.channels.FeedRelevanceScorer
import com.jocmp.capy.news.ExternalHeadline
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** One feed the web tab found and the model put in order. */
data class ChannelSuggestion(
    val title: String,
    val feedURL: String,
    val topic: String? = null,
)

data class ChannelSuggestionsState(
    val loading: Boolean = false,
    val suggestions: List<ChannelSuggestion> = emptyList(),
)

/** How many publisher domains one run of "Find channels" may look up. */
private const val MAX_DOMAINS = 10

/**
 * M12, step 7: "Find channels" in the web tab. The publishers behind the headlines found there are
 * turned into domains, each domain is asked for its feeds with the same `FeedFinder` the add-feed
 * field uses, and the result is ordered by [FeedRelevanceScorer] against the query.
 *
 * Without a key nothing runs: [isEnabled] is false and the button is not shown, so the feature
 * makes no call at all.
 */
class ChannelFinder(
    private val account: Account,
    private val scorer: FeedRelevanceScorer,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(ChannelSuggestionsState())

    val state: StateFlow<ChannelSuggestionsState> = _state

    private var job: Job? = null

    val isEnabled: Boolean
        get() = scorer.isEnabled()

    fun find(query: String, headlines: List<ExternalHeadline>) {
        job?.cancel()

        val domains = channelDomains(headlines)

        if (query.isBlank() || domains.isEmpty()) {
            _state.value = ChannelSuggestionsState()

            return
        }

        job = scope.launch(dispatcher) {
            _state.value = ChannelSuggestionsState(loading = true)

            val candidates = domains.mapNotNull { domain ->
                account.searchFeed(domain).getOrNull()?.firstOrNull()?.let { feed ->
                    FeedCandidate(
                        title = feed.name,
                        feedURL = feed.feedURL.toString(),
                        siteURL = feed.siteURL?.toString(),
                    )
                }
            }

            val suggestions = scorer
                .rank(query = query, candidates = candidates)
                .map { ranked ->
                    ChannelSuggestion(
                        title = ranked.candidate.title,
                        feedURL = ranked.candidate.feedURL,
                        topic = ranked.topic,
                    )
                }

            _state.value = ChannelSuggestionsState(suggestions = suggestions)
        }
    }
}

/**
 * The publisher domains behind a list of headlines, most frequent first: the `url` of a headline is
 * the publisher's own address (Bing's wrapper is unwrapped by `ExternalNewsSearch`), so its host is
 * the domain to ask for feeds.
 */
internal fun channelDomains(headlines: List<ExternalHeadline>): List<String> {
    return headlines
        .mapNotNull { headline -> hostOf(headline.url) }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .map { it.key }
        .take(MAX_DOMAINS)
}

private fun hostOf(url: String): String? {
    val host = url
        .substringAfter("://", missingDelimiterValue = "")
        .substringBefore("/")
        .substringBefore("?")
        .substringAfter("@")
        .substringBefore(":")
        .removePrefix("www.")
        .lowercase()

    return host.takeIf { it.contains('.') }
}
