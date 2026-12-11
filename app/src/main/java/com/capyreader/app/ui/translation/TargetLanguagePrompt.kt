package com.capyreader.app.ui.translation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.capyreader.app.R
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.translation.TranslationTargetLanguages
import com.capyreader.app.ui.components.DialogCard

/**
 * The one question the first launch asks: "Переводить на:".
 *
 * The target language is an explicit code, and an empty setting is "not picked" — no engine reads
 * it as the phone's own language any more. A phone whose interface is English used to make every
 * English headline look already translated, so the owner is asked once: the list starts on the
 * language of the interface (English when the list lacks it) and the answer is written as a code.
 *
 * "Later" is an answer too: the flag is written, so the question does not come back on its own,
 * and the language stays empty until the owner picks one in Settings → AI and translation.
 */
@Composable
fun TargetLanguagePrompt(appPreferences: AppPreferences) {
    val shouldAsk = remember(appPreferences) {
        !appPreferences.translationLanguageAsked.get() &&
            appPreferences.translationTargetLanguage.get().isBlank()
    }

    var isOpen by rememberSaveable { mutableStateOf(shouldAsk) }
    var selected by rememberSaveable { mutableStateOf(TranslationTargetLanguages.systemDefault()) }

    if (!isOpen) return

    fun close() {
        appPreferences.translationLanguageAsked.set(true)
        isOpen = false
    }

    Dialog(onDismissRequest = { close() }) {
        DialogCard {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 8.dp)
            ) {
                Text(
                    stringResource(R.string.translation_language_dialog_title),
                    style = typography.headlineSmall,
                    modifier = Modifier
                        .padding(top = 24.dp, bottom = 8.dp)
                        .padding(horizontal = 24.dp)
                )

                TranslationTargetLanguages.codes.forEach { code ->
                    val isSelected = selected == code

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .selectable(
                                selected = isSelected,
                                onClick = { selected = code },
                                role = Role.RadioButton
                            )
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Text(
                            text = TranslationTargetLanguages.displayName(code),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 16.dp)
                        )
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { close() }) {
                        Text(stringResource(R.string.translation_language_dialog_later))
                    }

                    TextButton(
                        onClick = {
                            appPreferences.translationTargetLanguage.set(selected)
                            close()
                        }
                    ) {
                        Text(stringResource(R.string.translation_language_dialog_choose))
                    }
                }
            }
        }
    }
}
