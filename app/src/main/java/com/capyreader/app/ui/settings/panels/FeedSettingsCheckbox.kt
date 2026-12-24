package com.capyreader.app.ui.settings.panels

import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import com.capyreader.app.common.RowItem
import com.capyreader.app.ui.components.SettingsRow

@Composable
fun FeedSettingsCheckbox(
    title: String,
    checked: Boolean,
    onToggle: (enabled: Boolean) -> Unit,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    RowItem {
        SettingsRow(
            title = title,
            onClick = { onToggle(!checked) },
            leadingContent = leadingContent,
            trailingContent = {
                Checkbox(
                    checked = checked,
                    onCheckedChange = null,
                )
            },
        )
    }
}

