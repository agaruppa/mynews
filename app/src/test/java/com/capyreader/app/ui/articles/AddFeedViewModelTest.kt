package com.capyreader.app.ui.articles

import com.jocmp.capy.Account
import com.jocmp.capy.accounts.AddFeedResult
import com.jocmp.capy.accounts.FeedOption
import com.jocmp.capy.accounts.Source
import com.jocmp.capy.channels.FeedCandidate
import com.jocmp.capy.channels.FeedRelevanceScorer
import com.jocmp.capy.channels.RankedCandidate
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * M12, step 6: the add-feed search gets a relevance hint from the owner's model — but only when
 * there is a key. Without one the scorer is not called at all, so nothing leaves the device.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AddFeedViewModelTest {
    private val account: Account = mockk(relaxed = true)
    private val scorer: FeedRelevanceScorer = mockk(relaxed = true)

    private val choices = listOf(
        FeedOption(feedURL = "https://a.example.com/feed", title = "A"),
        FeedOption(feedURL = "https://b.example.com/feed", title = "B"),
    )

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun multipleChoices() {
        coEvery { account.addFeed(any(), any(), any()) } returns
            AddFeedResult.MultipleChoices(choices)

        every { account.source } returns Source.FRESHRSS
    }

    @Test
    fun multipleChoicesWithoutKeyDoesNotCallTheScorer() = runTest {
        multipleChoices()
        every { scorer.isEnabled() } returns false

        val viewModel = viewModel()

        viewModel.addFeed(url = "example.com") {}
        advanceUntilIdle()

        coVerify(exactly = 0) { scorer.rank(any(), any()) }
        assertEquals("A,B", viewModel.feedChoices.joinToString(separator = ",") { it.title })
        assertNull(viewModel.topicHint)
    }

    @Test
    fun rankedChoicesAreReorderedAndCarryTheTopic() = runTest {
        multipleChoices()
        every { scorer.isEnabled() } returns true
        coEvery { scorer.rank(any(), any()) } returns listOf(
            RankedCandidate(
                candidate = FeedCandidate(title = "B", feedURL = "https://b.example.com/feed"),
                topic = "roofing",
                relevant = true,
            ),
            RankedCandidate(
                candidate = FeedCandidate(title = "A", feedURL = "https://a.example.com/feed"),
                topic = "phones",
                relevant = false,
            ),
        )

        val viewModel = viewModel()

        viewModel.addFeed(url = "roofing") {}
        advanceUntilIdle()

        assertEquals("B,A", viewModel.feedChoices.joinToString(separator = ",") { it.title })
        assertEquals("roofing", viewModel.topicHint)
        coVerify(exactly = 1) { scorer.rank(any(), any()) }
    }

    @Test
    fun aSingleChoiceIsNotScored() = runTest {
        coEvery { account.addFeed(any(), any(), any()) } returns
            AddFeedResult.MultipleChoices(choices.take(1))
        every { account.source } returns Source.FRESHRSS
        every { scorer.isEnabled() } returns true

        val viewModel = viewModel()

        viewModel.addFeed(url = "example.com") {}
        advanceUntilIdle()

        coVerify(exactly = 0) { scorer.rank(any(), any()) }
        assertNull(viewModel.topicHint)
    }

    /** One scheduler for the view model and for `Dispatchers.Main`, so `advanceUntilIdle` runs both. */
    private fun TestScope.viewModel(): AddFeedViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)

        Dispatchers.setMain(dispatcher)

        return AddFeedViewModel(
            account = account,
            feedRelevanceScorer = scorer,
            dispatcher = dispatcher,
        )
    }
}
