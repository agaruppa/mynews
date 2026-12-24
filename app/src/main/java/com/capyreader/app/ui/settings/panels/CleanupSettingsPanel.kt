package com.capyreader.app.ui.settings.panels

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.ui.collectChangesWithCurrent
import com.capyreader.app.ui.components.SettingsRow
import com.capyreader.app.ui.components.TextSwitch
import com.jocmp.capy.preferences.Preference
import org.koin.compose.koinInject

/**
 * 0.5.58: Settings → «Очистка статей», next to «Язык» and «Бэкап».
 *
 * The owner asked for one thing: the article they opened comes in clean, and nothing else is
 * downloaded or translated behind their back. So this panel has no "clean everything" button and
 * no schedule — every switch here only shapes the one pass over the opened article, which runs
 * when the article is shown (and, with the AI translation on, right before it is translated).
 *
 * The master switch is on by default; with it off the body is shown exactly as the feed or the
 * site wrote it, advertising included.
 */
@Composable
fun CleanupSettingsPanel(
    preferences: AppPreferences = koinInject(),
) {
    val enabled by preferences.cleanupEnabled.collectChangesWithCurrent()

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
    ) {
        RowItem {
            TextSwitch(
                checked = enabled,
                onCheckedChange = { preferences.cleanupEnabled.set(it) },
                title = stringResource(R.string.settings_cleanup_title),
                subtitle = stringResource(R.string.settings_cleanup_summary),
            )
        }

        RowItem {
            Text(
                text = stringResource(R.string.settings_cleanup_what_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.height(32.dp),
            )
        }

        CleanupCheckbox(
            title = stringResource(R.string.settings_cleanup_share_title),
            subtitle = stringResource(R.string.settings_cleanup_share_summary),
            preference = preferences.cleanupShare,
            enabled = enabled,
        )

        CleanupCheckbox(
            title = stringResource(R.string.settings_cleanup_subscribe_title),
            subtitle = stringResource(R.string.settings_cleanup_subscribe_summary),
            preference = preferences.cleanupSubscribe,
            enabled = enabled,
        )

        CleanupCheckbox(
            title = stringResource(R.string.settings_cleanup_related_title),
            subtitle = stringResource(R.string.settings_cleanup_related_summary),
            preference = preferences.cleanupRelated,
            enabled = enabled,
        )

        CleanupCheckbox(
            title = stringResource(R.string.settings_cleanup_navigation_title),
            subtitle = stringResource(R.string.settings_cleanup_navigation_summary),
            preference = preferences.cleanupNavigation,
            enabled = enabled,
        )

        CleanupCheckbox(
            title = stringResource(R.string.settings_cleanup_short_blocks_title),
            subtitle = stringResource(R.string.settings_cleanup_short_blocks_summary),
            preference = preferences.cleanupShortBlocks,
            enabled = enabled,
        )

        RowItem {
            Text(
                text = stringResource(R.string.settings_cleanup_footnote),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(16.dp))
    }
}

/**
 * One галочка of the list. [enabled] is the master switch: with the clean-up off the whole list is
 * greyed out and a tap does nothing, so the answer on screen never disagrees with what the reader
 * shows.
 */
@Composable
private fun CleanupCheckbox(
    title: String,
    subtitle: String,
    preference: Preference<Boolean>,
    enabled: Boolean,
) {
    val checked by preference.collectChangesWithCurrent()

    RowItem {
        SettingsRow(
            title = title,
            subtitle = subtitle,
            enabled = enabled,
            onClick = if (enabled) {
                { preference.set(!checked) }
            } else {
                null
            },
            trailingContent = {
                Checkbox(
                    checked = checked,
                    enabled = enabled,
                    onCheckedChange = null,
                )
            },
        )
    }
}
