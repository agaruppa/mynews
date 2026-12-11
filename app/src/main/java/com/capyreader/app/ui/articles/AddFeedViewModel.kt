package com.capyreader.app.ui.articles

import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jocmp.capy.Account
import com.jocmp.capy.Feed
import com.jocmp.capy.accounts.AddFeedResult
import com.jocmp.capy.accounts.FeedOption
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.channels.FeedCandidate
import com.jocmp.capy.channels.FeedRelevanceScorer
import com.jocmp.capy.common.withUIContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AddFeedViewModel(
    val account: Account,
    private val feedRelevanceScorer: FeedRelevanceScorer,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _result = mutableStateOf<AddFeedResult?>(null)
    private val _loading = mutableStateOf(false)
    private val _choices = mutableStateOf<List<FeedOption>>(emptyList())
    private val _topicHint = mutableStateOf<String?>(null)

    val loading: Boolean
        get() = _loading.value

    val error: AddFeedResult.Error?
        get() = (_result.value as? AddFeedResult.Failure)?.error

    /**
     * M12: "this is probably about X" for the found feeds. Null when the search ended with a single
     * feed, when there is no key, and when the model did not name a topic.
     */
    val topicHint: String?
        get() = _topicHint.value

    val feedChoices: List<FeedOption>
        get() = _choices.value

    fun addFeed(
        url: String,
        onComplete: (feed: Feed) -> Unit,
    ) {
        viewModelScope.launch(dispatcher) {
            _loading.value = true

            val result = account.addFeed(url = url)
            val ranked = rank(url = url, result = result)

            _loading.value = false

            if (result is AddFeedResult.Success && account.source == Source.LOCAL) {
                viewModelScope.launch(dispatcher) { account.reloadFavicon(result.feed.id) }
            }

            withUIContext {
                when (result) {
                    is AddFeedResult.Success -> onComplete(result.feed)
                    else -> {
                        _result.value = result
                        _choices.value = ranked?.choices ?: result.fetchChoices()
                        _topicHint.value = ranked?.topic
                    }
                }
            }
        }
    }

    /**
     * One scoring call for a search that came back with several feeds. Without a key the scorer is
     * not even asked, so nothing leaves the device; a failure falls back to the order the account
     * gave, see [FeedRelevanceScorer.rank].
     */
    private suspend fun rank(
        url: String,
        result: AddFeedResult,
    ): Ranked? {
        val choices = result.fetchChoices()

        if (choices.size < 2 || !feedRelevanceScorer.isEnabled()) return null

        val ranked = feedRelevanceScorer.rank(
            query = url,
            candidates = choices.map { FeedCandidate(title = it.title, feedURL = it.feedURL) },
        )

        val order = ranked.map { it.candidate.feedURL }

        val sorted = choices.sortedBy { option ->
            order.indexOf(option.feedURL).takeIf { it >= 0 } ?: Int.MAX_VALUE
        }

        return Ranked(
            choices = sorted,
            topic = ranked.firstOrNull { it.relevant && it.topic != null }?.topic,
        )
    }

    private fun AddFeedResult.fetchChoices(): List<FeedOption> = when (this) {
        is AddFeedResult.MultipleChoices -> choices
        else -> emptyList()
    }

    private data class Ranked(
        val choices: List<FeedOption>,
        val topic: String?,
    )
}
