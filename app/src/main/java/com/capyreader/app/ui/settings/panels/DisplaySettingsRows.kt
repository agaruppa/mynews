package com.capyreader.app.ui.settings.panels

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.preferences.ThemeMode
import com.capyreader.app.ui.collectChangesWithCurrent
import com.capyreader.app.ui.components.TextSwitch
import com.capyreader.app.ui.components.ThemePicker
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeModeRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    val options = ThemeMode.entries

    RowItem {
        // Material 3 segmented button group: one row, equal widths, a single line of labelLarge
        // per option. The 8 dp content padding and the label's maxLines = 1 keep "Как в системе"
        // on one line in the 3-up group on a 411 dp screen.
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        ) {
            options.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = viewModel.themeMode == mode,
                    onClick = { viewModel.updateThemeMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = options.size,
                    ),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    icon = {},
                    label = {
                        Text(
                            text = stringResource(mode.translationKey),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}

@Composable
fun ThemeRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    ThemePicker(appPreferences = viewModel.appPreferences)
}

@Composable
fun PureBlackRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updatePureBlackDarkMode,
            checked = viewModel.pureBlackDarkMode,
            title = stringResource(R.string.settings_pure_black_dark_mode)
        )
    }
}

@Composable
fun AccentColorsRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    val appTheme by viewModel.appPreferences.appTheme.collectChangesWithCurrent()

    if (!appTheme.supportsFeedAccentColor) {
        return
    }

    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updateAccentColors,
            checked = viewModel.accentColors,
            title = stringResource(R.string.settings_accent_colors)
        )
    }
}
