package com.capyreader.app.ui.articles

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.capyreader.app.R
import com.capyreader.app.ui.navigationTitle
import com.capyreader.app.ui.theme.CapyTheme
import com.jocmp.capy.ArticleStatus

/**
 * The list's statuses, and the owner's reading list beside them: the fourth chip of the same row,
 * of the same shape and size as "Starred", "Unread" and "All".
 *
 * The reading list is not a status of an article but a list of its own — what the owner saved for
 * later — so it is a chip of its own: while it is selected, none of the three statuses is, and the
 * chip is drawn by the same [StatusButton] the statuses use.
 */
@Composable
fun ArticleStatusBar(
    onSelectStatus: (status: ArticleStatus) -> Unit,
    status: ArticleStatus,
    modifier: Modifier = Modifier,
    readLaterSelected: Boolean = false,
    onSelectReadLater: () -> Unit = {},
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { buttonStatus ->
            StatusButton(
                label = stringResource(buttonStatus.navigationTitle),
                icon = buttonStatus.icon,
                iconSize = iconSize(buttonStatus),
                selected = !readLaterSelected && buttonStatus == status,
                onSelect = { onSelectStatus(buttonStatus) },
            )
        }

        StatusButton(
            label = stringResource(R.string.filter_reading_list),
            icon = readLaterIcon,
            iconSize = iconSize(ArticleStatus.ALL),
            selected = readLaterSelected,
            onSelect = onSelectReadLater,
        )
    }
}

@Composable
private fun StatusButton(
    label: String,
    icon: ImageVector,
    iconSize: Dp,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme

    val containerColor by animateColorAsState(
        targetValue = when {
            selected -> colors.surfaceContainerHighest
            else -> Color.Transparent
        },
        label = "statusContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            selected -> colors.onSurface
            else -> colors.onSurfaceVariant
        },
        label = "statusContent",
    )

    Surface(
        onClick = onSelect,
        selected = selected,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 40.dp)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
            )

            AnimatedVisibility(visible = selected) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = label.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        letterSpacing = 0.8.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

internal fun iconSize(status: ArticleStatus) = when (status) {
    ArticleStatus.UNREAD -> 12.dp
    else -> 20.dp
}

/** The mark of the reading list: a bookmark, the mark of something kept to read later. */
internal val readLaterIcon: ImageVector = Icons.Rounded.Bookmark

val options = listOf(
    ArticleStatus.STARRED,
    ArticleStatus.UNREAD,
    ArticleStatus.ALL,
)

@Preview
@Composable
private fun ArticleStatusBarPreview() {
    CapyTheme {
        ArticleStatusBar(
            onSelectStatus = {},
            status = ArticleStatus.UNREAD,
        )
    }
}

@Preview
@Composable
private fun ArticleStatusBarReadingListPreview() {
    CapyTheme {
        ArticleStatusBar(
            onSelectStatus = {},
            status = ArticleStatus.UNREAD,
            readLaterSelected = true,
        )
    }
}
