package com.capyreader.app.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.capyreader.app.ui.theme.Spacing

/**
 * The one 16 dp horizontal inset of the settings screens. Every settings row lives inside a
 * RowItem and adds no padding of its own, so titles, section headings and switches line up on
 * every screen.
 */
@Composable
fun RowItem(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Column(modifier.padding(horizontal = Spacing.lg)) {
        content()
    }
}
