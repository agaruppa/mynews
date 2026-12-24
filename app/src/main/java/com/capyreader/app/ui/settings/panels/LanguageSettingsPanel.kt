package com.capyreader.app.ui.settings.panels

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.capyreader.app.R
import com.capyreader.app.common.AppLanguage
import com.capyreader.app.common.RowItem
import com.capyreader.app.ui.components.FormSection
import com.capyreader.app.ui.components.SettingsDivider
import com.capyreader.app.ui.components.SettingsRow
import com.capyreader.app.ui.theme.Spacing

/**
 * 0.5.55: the language of the interface. The first row is the system choice (Android's own
 * language, or the per-app language of Android 13+); the rest are the languages this build
 * actually carries translations for. The pick is stored at once and the activity is recreated, so
 * the new language shows without restarting the app.
 */
@Composable
fun LanguageSettingsPanel() {
    val context = LocalContext.current
    val systemLabel = stringResource(R.string.settings_app_language_system)
    var selected by remember { mutableStateOf(AppLanguage.storedTag(context)) }

    val select = { tag: String ->
        selected = AppLanguage.normalize(tag)
        AppLanguage.save(context, selected)
        context.findActivity()?.recreate()
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
    ) {
        FormSection {
            Column {
                LanguageRow(
                    title = systemLabel,
                    subtitle = stringResource(R.string.settings_app_language_system_subtitle),
                    checked = selected == AppLanguage.SYSTEM,
                    onClick = { select(AppLanguage.SYSTEM) },
                )
            }
        }

        SettingsDivider(Modifier.padding(horizontal = Spacing.lg))

        FormSection {
            Column {
                AppLanguage.languageTags.forEachIndexed { index, tag ->
                    if (index > 0) {
                        SettingsDivider(Modifier.padding(horizontal = Spacing.lg))
                    }

                    LanguageRow(
                        title = AppLanguage.displayName(tag, systemLabel),
                        checked = selected == tag,
                        onClick = { select(tag) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguageRow(
    title: String,
    checked: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    RowItem {
        SettingsRow(
            title = title,
            subtitle = subtitle,
            onClick = onClick,
            trailingContent = {
                RadioButton(selected = checked, onClick = null)
            },
        )
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this

    while (current is ContextWrapper) {
        if (current is Activity) {
            return current
        }
        current = current.baseContext
    }

    return null
}
