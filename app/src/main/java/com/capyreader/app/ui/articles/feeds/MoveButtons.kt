package com.capyreader.app.ui.articles.feeds

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.capyreader.app.R

/**
 * The accessible alternative to dragging a sidebar row: two buttons that move it one place up or
 * down. Both carry the row's title in their content description, so a screen reader says which
 * feed or folder moves, not just "up".
 */
@Composable
fun MoveButtons(
    title: String,
    onUp: () -> Unit,
    onDown: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onUp, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Rounded.KeyboardArrowUp,
                contentDescription = stringResource(R.string.sidebar_move_up, title),
            )
        }
        IconButton(onClick = onDown, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.sidebar_move_down, title),
            )
        }
    }
}
