package com.capyreader.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
import com.capyreader.app.preferences.ThemeMode
import com.capyreader.app.ui.theme.CapyTheme
import com.capyreader.app.ui.theme.Spacing

/**
 * A group of settings rows under one heading.
 *
 * The heading follows Material 3 (titleSmall in the primary colour, 16 dp from the edge), and the
 * rows below it are [SettingsRow]s at the same 16 dp inset. Sections are separated by the 24 dp
 * of [Spacing.xl] that the panel lays between them.
 */
@Composable
fun FormSection(
    modifier: Modifier = Modifier,
    labelStyle: LabelStyle = LabelStyle.LARGE,
    title: String? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        if (title != null) {
            Text(
                text = title,
                style = labelStyle.textStyle(),
                color = colorScheme.primary,
                modifier = Modifier.padding(horizontal = Spacing.lg)
            )
        }

        content()
    }
}

enum class LabelStyle {
    LARGE,
    COMPACT;
}

@Composable
private fun LabelStyle.textStyle() = when (this) {
    LabelStyle.LARGE -> typography.titleSmall
    LabelStyle.COMPACT -> TextStyle(fontSize = 12.sp)
}

@Preview
@Composable
private fun FormSectionPreview() {
    CapyTheme(themeMode = ThemeMode.DARK) {
        Surface {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                FormSection(title = "My Title") {
                    Text("My content")
                }
                FormSection(
                    labelStyle = LabelStyle.COMPACT,
                    title = "My Small Title"
                ) {
                    Text("My content")
                }
            }
        }
    }
}
