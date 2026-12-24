package com.capyreader.app.ui.settings.panels

import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.tooling.preview.Preview
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.ui.components.SettingsRow
import com.capyreader.app.ui.fixtures.FeedSample
import com.jocmp.capy.Feed

@Composable
fun NotificationGroupCheckbox(
    onSelectNone: () -> Unit,
    onSelectAll: () -> Unit,
    feeds: List<Feed>,
) {
    val groupSelection = rememberGroupSelection(feeds)

    val onClick = {
        when (groupSelection) {
            ToggleableState.On -> onSelectNone()
            else -> onSelectAll()
        }
    }

    val title = when (groupSelection) {
        ToggleableState.On -> stringResource(R.string.settings_select_none)
        else -> stringResource(R.string.settings_select_all)
    }

    RowItem {
        SettingsRow(
            title = title,
            onClick = onClick,
            trailingContent = {
                TriStateCheckbox(
                    state = groupSelection,
                    onClick = null,
                )
            },
        )
    }
}

@Composable
private fun rememberGroupSelection(feeds: List<Feed>): ToggleableState {
    return remember(feeds) {
        val count = feeds.count { it.enableNotifications }

        when (count) {
            0 -> ToggleableState.Off
            feeds.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
    }
}

@Preview
@Composable
fun NotificationGroupCheckboxPreview() {
    val feeds = FeedSample().values.take(2).toList()

    NotificationGroupCheckbox(
        onSelectNone = {},
        onSelectAll = {},
        feeds = feeds,
    )
}
