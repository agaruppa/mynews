package com.capyreader.app.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.capyreader.app.common.RowItem
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.AppTheme
import com.capyreader.app.ui.collectChangesWithCurrent
import com.capyreader.app.ui.theme.CapyTheme
import org.koin.compose.koinInject

/**
 * Settings → Appearance → the theme picker.
 *
 * It used to be an OutlinedTextField with both borders painted transparent, which is why the row
 * looked like a stray square, a word and an arrow with no field around them. It is now the same
 * [SettingsRow] as the rest of the settings: the preview thumbnail in the leading slot (rounded
 * with MaterialTheme.shapes.small), the theme name in the headline and a dropdown arrow in the
 * trailing slot, opening a Material 3 dropdown menu.
 */
@Composable
fun ThemePicker(
    appPreferences: AppPreferences = koinInject(),
    onChange: () -> Unit = {}
) {
    val currentTheme by appPreferences.appTheme.collectChangesWithCurrent()
    val pureBlackDarkMode by appPreferences.pureBlackDarkMode.collectChangesWithCurrent()
    val themeMode by appPreferences.themeMode.collectChangesWithCurrent()

    val appThemes = remember {
        AppTheme.entries
            .filterNot { it == AppTheme.MONET && Build.VERSION.SDK_INT < Build.VERSION_CODES.S }
    }

    var expanded by remember { mutableStateOf(false) }

    RowItem {
        Box(Modifier.fillMaxWidth()) {
            SettingsRow(
                title = stringResource(currentTheme.translationKey),
                onClick = { expanded = true },
                leadingContent = {
                    CapyTheme(
                        appTheme = currentTheme,
                        pureBlack = pureBlackDarkMode,
                        themeMode = themeMode,
                        preview = true,
                    ) {
                        ThemePreviewSquare()
                    }
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                appThemes.forEach { appTheme ->
                    DropdownMenuItem(
                        text = {
                            Text(stringResource(appTheme.translationKey))
                        },
                        leadingIcon = {
                            CapyTheme(
                                appTheme = appTheme,
                                pureBlack = pureBlackDarkMode,
                                themeMode = themeMode,
                                preview = true,
                            ) {
                                ThemePreviewSquare()
                            }
                        },
                        onClick = {
                            appPreferences.appTheme.set(appTheme)
                            onChange()
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewSquare() {
    Row(
        modifier = Modifier
            .size(40.dp)
            .clip(MaterialTheme.shapes.small)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline,
                shape = MaterialTheme.shapes.small,
            )
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.background)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}

@PreviewLightDark
@Composable
private fun ThemePickerPreview() {
    val context = LocalContext.current
    val preferences = AppPreferences(context)

    CapyTheme {
        Surface {
            ThemePicker(appPreferences = preferences)
        }
    }
}
