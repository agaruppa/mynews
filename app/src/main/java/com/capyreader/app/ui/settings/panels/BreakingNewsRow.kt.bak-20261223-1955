package com.capyreader.app.ui.settings.panels

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.ui.components.DialogCard
import com.capyreader.app.ui.components.TextSwitch
import com.capyreader.app.ui.settings.PreferenceSelect
import com.jocmp.capy.Feed
import com.jocmp.capy.news.BreakingNews
import org.koin.androidx.compose.koinViewModel

/**
 * P15: the whole of the breaking-news settings — the switch that was already here, plus two rows the
 * owner now needs: which feeds the strip reads and how many headlines it keeps.
 *
 * One setting renders all three rows, so the block stays in its own section of the settings panel and
 * the article list's settings are not touched.
 */
@Composable
fun BreakingNewsRow(viewModel: GeneralSettingsViewModel = koinViewModel()) {
    Column {
        RowItem {
            TextSwitch(
                checked = viewModel.breakingNewsEnabled,
                onCheckedChange = viewModel::updateBreakingNewsEnabled,
                title = stringResource(R.string.settings_breaking_news_title),
                subtitle = stringResource(R.string.settings_breaking_news_summary),
            )
        }

        if (viewModel.breakingNewsEnabled) {
            BreakingNewsSourcesRow(viewModel = viewModel)

            BreakingNewsLimitRow(viewModel = viewModel)
        }
    }
}

/** How many headlines the strip keeps — the same kind of choice as the per-channel limit of a list. */
@Composable
private fun BreakingNewsLimitRow(viewModel: GeneralSettingsViewModel) {
    PreferenceSelect(
        selected = viewModel.breakingNewsLimit,
        update = viewModel::updateBreakingNewsLimit,
        options = BreakingNewsLimitSteps,
        label = R.string.settings_breaking_limit_title,
        optionText = { stringResource(R.string.article_list_journal_limit_one, it) },
    )
}

@Composable
private fun BreakingNewsSourcesRow(viewModel: GeneralSettingsViewModel) {
    val feeds by viewModel.feeds.collectAsStateWithLifecycle(initialValue = emptyList())
    var isOpen by remember { mutableStateOf(false) }

    Box(
        Modifier.clickable { isOpen = true }
    ) {
        ListItem(
            headlineContent = {
                Text(stringResource(R.string.settings_breaking_sources_title))
            },
            supportingContent = {
                Text(
                    stringResource(
                        R.string.settings_breaking_sources_summary,
                        viewModel.breakingNewsSources.size,
                    )
                )
            },
        )
    }

    if (isOpen) {
        BreakingNewsSourcesDialog(
            selected = viewModel.breakingNewsSources,
            feeds = feeds,
            onToggle = viewModel::updateBreakingNewsSource,
            onDismiss = { isOpen = false },
        )
    }
}

/**
 * The five built-in feeds of the block, ticked to begin with, and every subscription of the owner's
 * own under them. Untick a feed and its headlines leave the strip; tick one of the owner's feeds and
 * its headlines join it.
 */
@Composable
private fun BreakingNewsSourcesDialog(
    selected: Set<String>,
    feeds: List<Feed>,
    onToggle: (url: String, selected: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val ownFeeds = feeds.filterNot { it.feedURL in BuiltInSources }

    Dialog(onDismissRequest = onDismiss) {
        DialogCard {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_breaking_sources_title),
                    style = typography.headlineSmall,
                    modifier = Modifier
                        .padding(top = 24.dp, bottom = 8.dp)
                        .padding(horizontal = 24.dp),
                )

                SourcesSectionTitle(R.string.settings_breaking_sources_built_in)

                BuiltInSourceLabels.forEach { (url, label) ->
                    SourceCheckbox(
                        title = stringResource(label),
                        checked = url in selected,
                        onToggle = { isChecked -> onToggle(url, isChecked) },
                    )
                }

                SourcesSectionTitle(R.string.settings_breaking_sources_mine)

                if (ownFeeds.isEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_breaking_sources_empty),
                        style = typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }

                ownFeeds.forEach { feed ->
                    SourceCheckbox(
                        title = feed.title,
                        checked = feed.feedURL in selected,
                        onToggle = { isChecked -> onToggle(feed.feedURL, isChecked) },
                    )
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    Text(stringResource(R.string.settings_breaking_sources_done))
                }
            }
        }
    }
}

@Composable
private fun SourcesSectionTitle(@StringRes label: Int) {
    Text(
        text = stringResource(label),
        style = typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
            .padding(horizontal = 24.dp),
    )
}

@Composable
private fun SourceCheckbox(
    title: String,
    checked: Boolean,
    onToggle: (checked: Boolean) -> Unit,
) {
    Box(
        Modifier.clickable { onToggle(!checked) }
    ) {
        ListItem(
            headlineContent = { Text(title) },
            trailingContent = {
                Checkbox(checked = checked, onCheckedChange = onToggle)
            },
        )
    }
}

/** One, two, three, five or ten headlines; three is the default and was the old fixed number. */
private val BreakingNewsLimitSteps = listOf(1, 2, 3, 5, 10)

/** The built-in feeds and the names the settings screen shows for them, in the order of [BreakingNews.FEEDS]. */
private val BuiltInSourceLabels: List<Pair<String, Int>> = listOf(
    BreakingNews.FEEDS[0] to R.string.breaking_news_source_google_news,
    BreakingNews.FEEDS[1] to R.string.breaking_news_source_bbc,
    BreakingNews.FEEDS[2] to R.string.breaking_news_source_al_jazeera,
    BreakingNews.FEEDS[3] to R.string.breaking_news_source_npr,
    BreakingNews.FEEDS[4] to R.string.breaking_news_source_dw,
)

private val BuiltInSources: Set<String> = BuiltInSourceLabels.map { it.first }.toSet()
