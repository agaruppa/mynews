package com.capyreader.app.ui.articles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.annotation.StringRes
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import com.capyreader.app.ui.fixtures.PreviewKoinApplication
import com.capyreader.app.ui.isExpanded
import com.capyreader.app.ui.theme.CapyTheme

@Composable
fun ArticleListEmptyView(
    modifier: Modifier = Modifier,
    @StringRes message: Int = R.string.article_list_empty,
    onRetry: (() -> Unit)? = null,
) {
    val tint = colorScheme.onSurfaceVariant.copy(alpha = 0.6f)

    Box(
        modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!isExpanded()) {
                Icon(
                    painter = painterResource(id = R.drawable.icon_empty_list),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.width(100.dp)
                )
            }
            Text(
                text = stringResource(message),
                color = tint,
                fontStyle = FontStyle.Italic,
            )
            // 0.5.36: a list that could not be loaded is not "nothing to read": it says so and
            // offers to try again instead of leaving an empty rectangle on the screen.
            if (onRetry != null) {
                TextButton(onClick = onRetry) {
                    Text(text = stringResource(R.string.article_list_retry))
                }
            }
        }
    }
}

/**
 * The empty state as a scroll container.
 *
 * Material3's PullToRefreshBox is driven only by nested-scroll events from a scrollable
 * descendant. A plain Box produces none, so the pull gesture did nothing exactly when the list
 * had nothing to show. A one-item LazyColumn keeps the empty view centred and gives the
 * gesture something to pull on.
 */
@Composable
fun EmptyArticleList(
    modifier: Modifier = Modifier,
    @StringRes message: Int = R.string.article_list_empty,
    onRetry: (() -> Unit)? = null,
) {
    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            ArticleListEmptyView(
                modifier = Modifier.fillParentMaxSize(),
                message = message,
                onRetry = onRetry,
            )
        }
    }
}

@Preview
@Composable
private fun ArticleListEmptyViewPreview() {
    PreviewKoinApplication {
        CapyTheme {
            Surface {
                ArticleListEmptyView()
            }
        }
    }
}
