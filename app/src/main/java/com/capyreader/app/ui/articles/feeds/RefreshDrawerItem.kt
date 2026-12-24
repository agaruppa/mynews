package com.capyreader.app.ui.articles.feeds

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import com.capyreader.app.ui.articles.ListTitle

/**
 * The sidebar's "refresh all" row: the same door as the refresh button in the sidebar header
 * ([FeedList]), reached through the same flag — the row only renders [isRefreshing] and asks for
 * [onRefresh]. While a refresh runs the row is out of reach and a spinner takes the icon's place,
 * so the owner sees the work happening without the layout moving.
 */
@Composable
fun RefreshDrawerItem(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
) {
    DrawerItem(
        icon = {
            if (isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(RefreshDrawerIndicatorSize),
                    color = LocalContentColor.current,
                    strokeWidth = RefreshDrawerIndicatorStroke,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                )
            }
        },
        label = {
            ListTitle(stringResource(R.string.feed_nav_drawer_refresh_all))
        },
        selected = false,
        enabled = !isRefreshing,
        onClick = onRefresh,
    )
}

private val RefreshDrawerIndicatorSize = 18.dp

private val RefreshDrawerIndicatorStroke = 2.dp
