package com.capyreader.app.ui.articles.list

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.capyreader.app.R
import com.capyreader.app.ui.articles.NoteFilterActions
import com.capyreader.app.ui.articles.NoteFilterSettings
import com.capyreader.app.ui.articles.noteTextLength
import com.capyreader.app.ui.articles.rememberNoteFilterActions
import com.capyreader.app.ui.articles.rememberNoteFilterSettings
import com.jocmp.capy.Article

/**
 * The "hide notes like this" / "show notes like this again" row of [ArticleActionMenu].
 *
 * A tap writes the switch that hides this note and reports the previous settings so the caller can
 * offer one short undo. Nothing is asked in a dialog: one tap, one line, one undo.
 */
@Composable
fun NoteFilterMenuItem(
    article: Article,
    onDismissRequest: () -> Unit,
    onMessage: (message: String, previous: NoteFilterSettings) -> Unit = { _, _ -> },
    actions: NoteFilterActions = rememberNoteFilterActions(),
) {
    val settings = rememberNoteFilterSettings()
    val hidden = settings.hides(article)
    val length = article.noteTextLength()

    val shownMessage = stringResource(R.string.article_note_filter_shown)
    val hiddenMessage = stringResource(R.string.article_note_filter_hidden)

    if (hidden) {
        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    Icons.Outlined.Visibility,
                    contentDescription = null,
                )
            },
            text = { Text(stringResource(R.string.article_note_filter_show_again)) },
            onClick = {
                val previous = actions.showAgain(article)

                onDismissRequest()

                if (previous != null) {
                    onMessage(shownMessage, previous)
                }
            },
        )

        return
    }

    if (length > 0 && settings.thresholdHiding(length) == null) return

    DropdownMenuItem(
        leadingIcon = {
            Icon(
                Icons.Outlined.VisibilityOff,
                contentDescription = null,
            )
        },
        text = { Text(stringResource(R.string.article_note_filter_hide_like_this)) },
        onClick = {
            val previous = actions.hideLikeThis(article)

            onDismissRequest()

            if (previous != null) {
                onMessage(hiddenMessage, previous)
            }
        },
    )
}
