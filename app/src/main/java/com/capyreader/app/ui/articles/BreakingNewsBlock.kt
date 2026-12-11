package com.capyreader.app.ui.articles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.capyreader.app.R
import com.capyreader.app.ui.LocalLinkOpener
import com.jocmp.capy.news.BreakingHeadline

/**
 * P15: the pinned strip above the article list. It is not an item of the list: the caller keeps it
 * outside the scrolling list, so a new subscription cannot push it down.
 *
 * The headlines run sideways — the strip is read by swiping it left, one story at a time — and a tap
 * opens the story. Its links are not subscription articles, so "open" means the app's own link
 * opener: the reader's in-app browser when that is on, the system one otherwise.
 */
@Composable
fun BreakingNewsBlock(
    headlines: List<BreakingHeadline>,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (headlines.isEmpty()) {
        return
    }

    val linkOpener = LocalLinkOpener.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(headlines, key = { it.id }) { headline ->
                Column(
                    modifier = Modifier
                        .width(HeadlineWidth)
                        .clickable { linkOpener.open(headline.url.toUri()) }
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = headline.title,
                        style = typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    val publisher = listOfNotNull(headline.publisherName, headline.publisherDomain)
                        .distinct()
                        .joinToString(" · ")

                    if (publisher.isNotEmpty()) {
                        Text(
                            text = publisher,
                            style = typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onHide) {
                Text(
                    text = stringResource(R.string.breaking_news_hide),
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }

        // The line that separates the strip from the list under it.
        HorizontalDivider()
    }
}

/** One headline per card, so the strip is read sideways rather than in a tall stack. */
private val HeadlineWidth = 280.dp
