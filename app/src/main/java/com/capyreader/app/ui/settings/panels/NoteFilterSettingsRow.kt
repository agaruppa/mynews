package com.capyreader.app.ui.settings.panels

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.common.asState
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.ui.articles.ShortNoteThreshold
import com.capyreader.app.ui.components.TextSwitch
import com.capyreader.app.ui.settings.PreferenceSelect

@Composable
private fun rememberPreferences(): AppPreferences {
    val context = LocalContext.current

    return remember(context) { AppPreferences(context.applicationContext) }
}

/** "Hide notes without text": a picture, a video, a bare link or a photo caption is not a note. */
@Composable
fun HideTextlessNotesRow(preferences: AppPreferences = rememberPreferences()) {
    val hideWithoutText by preferences.articleListOptions.hideTextlessNotes.asState()

    RowItem {
        TextSwitch(
            checked = hideWithoutText,
            onCheckedChange = { preferences.articleListOptions.hideTextlessNotes.set(it) },
            title = stringResource(R.string.settings_hide_textless_notes),
            subtitle = stringResource(R.string.settings_hide_textless_notes_summary),
        )
    }
}

/**
 * "Hide short notes" with the length that decides what counts as short: 200, 400 or 800
 * characters. Off by default — a note of two or three lines is a normal note.
 */
@Composable
fun HideShortNotesRow(preferences: AppPreferences = rememberPreferences()) {
    val hideShort by preferences.articleListOptions.hideShortNotes.asState()
    val threshold by preferences.articleListOptions.shortNoteThreshold.asState()

    Column {
        RowItem {
            TextSwitch(
                checked = hideShort,
                onCheckedChange = { preferences.articleListOptions.hideShortNotes.set(it) },
                title = stringResource(R.string.settings_hide_short_notes),
                subtitle = stringResource(R.string.settings_hide_short_notes_summary),
            )
        }

        if (hideShort) {
            PreferenceSelect(
                selected = ShortNoteThreshold.fromLength(threshold),
                update = { preferences.articleListOptions.shortNoteThreshold.set(it.length) },
                options = ShortNoteThreshold.entries,
                label = R.string.settings_short_notes_threshold,
                optionText = { stringResource(R.string.settings_short_notes_threshold_option, it.length) },
            )
        }
    }
}
