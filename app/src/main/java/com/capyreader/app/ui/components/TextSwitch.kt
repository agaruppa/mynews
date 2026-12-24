package com.capyreader.app.ui.components

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.datasource.LoremIpsum
import com.capyreader.app.preferences.ThemeMode
import com.capyreader.app.ui.theme.CapyTheme

/**
 * The switch row of the settings screens. Kept as its own name because every panel calls it, but
 * it is [SettingsSwitchRow] underneath: a Material 3 list item with the title in bodyLarge, the
 * subtitle in bodyMedium onSurfaceVariant, a 56 dp minimum height and the Switch in the trailing
 * slot, inside the 16 dp inset of [com.capyreader.app.common.RowItem].
 */
@Composable
fun TextSwitch(
    onCheckedChange: ((Boolean) -> Unit)?,
    checked: Boolean,
    title: String,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    SettingsSwitchRow(
        title = title,
        checked = checked,
        onCheckedChange = onCheckedChange,
        subtitle = subtitle,
        enabled = enabled,
    )
}

@Preview
@Composable
private fun TextSwitchPreview() {
    CapyTheme(themeMode = ThemeMode.DARK) {
        Surface {
            TextSwitch(
                checked = true,
                onCheckedChange = {},
                title = "Enable feature",
                subtitle = "Some important context"
            )
        }
    }
}

@Preview
@Composable
private fun TextSwitchDisabledPreview() {
    CapyTheme(themeMode = ThemeMode.DARK) {
        Surface {
            TextSwitch(
                checked = true,
                onCheckedChange = {},
                title = "Enable feature",
                subtitle = LoremIpsum(words = 8).values.first(),
                enabled = false
            )
        }
    }
}
