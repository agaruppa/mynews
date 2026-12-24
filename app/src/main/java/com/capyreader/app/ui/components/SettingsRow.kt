package com.capyreader.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.capyreader.app.ui.articles.media.ListItemDisabledLabelTextOpacity
import com.capyreader.app.ui.theme.Spacing

/**
 * The one row of the settings screens, laid out to the Material 3 list item metrics.
 *
 * Material 3 lists (m3.material.io/components/lists/specs): a one-line item is 56 dp tall, a
 * two-line item 72 dp, the item keeps 16 dp from the screen edge, the headline is bodyLarge on
 * surface and the supporting text is bodyMedium on surfaceVariant. The 16 dp inset belongs to
 * [com.capyreader.app.common.RowItem], so a row inside it adds no horizontal padding of its own;
 * [SettingsRowPadding] keeps the 8 dp of vertical breathing room of the list item.
 */
val SettingsRowPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp)

val SettingsRowMinHeight = 56.dp

@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = Int.MAX_VALUE,
    enabled: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = SettingsRowPadding,
    onClick: (() -> Unit)? = null,
) {
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = ListItemDisabledLabelTextOpacity)
    }
    val supportingColor = if (enabled) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ListItemDisabledLabelTextOpacity)
    }

    val rowModifier = modifier
        .fillMaxWidth()
        .heightIn(min = SettingsRowMinHeight)
        .padding(contentPadding)
        .let { base ->
            if (onClick != null) {
                base.clickable(enabled = enabled, onClick = onClick)
            } else {
                base
            }
        }

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        leadingContent?.invoke()

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = contentColor,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = supportingColor,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        trailingContent?.invoke()
    }
}

/** A settings row that carries a Switch: the whole row toggles, the Switch only shows the state. */
@Composable
fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val toggleModifier = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        )
    } else {
        Modifier
    }

    SettingsRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        modifier = toggleModifier,
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
    )
}

/** The divider between two settings rows or between two sections, inset to the 16 dp of the rows. */
@Composable
fun SettingsDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}
