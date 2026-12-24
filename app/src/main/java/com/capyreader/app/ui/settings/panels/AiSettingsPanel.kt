package com.capyreader.app.ui.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import com.capyreader.app.common.toast
import com.capyreader.app.preferences.TranslationEngineMode
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationLanguages
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.translation.TranslationDailyLimit
import com.capyreader.app.translation.TranslationTargetLanguages
import com.jocmp.capy.translation.ConnectionStatus
import com.jocmp.capy.translation.LlmErrorKind
import com.jocmp.capy.translation.LlmProvider
import org.koin.androidx.compose.koinViewModel

/**
 * Settings → AI and translation. A saved key is shown as a mask with its last four characters and
 * can only be replaced or deleted; the input field is for a fresh value.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsPanel(viewModel: AiSettingsViewModel = koinViewModel()) {
    val context = LocalContext.current
    // The same list the first-launch question offers: one object, so the two can never disagree.
    val languages = remember { TranslationTargetLanguages.codes }
    var isDeleteKeyOpen by rememberSaveable { mutableStateOf(false) }
    var isLanguageMenuOpen by remember { mutableStateOf(false) }
    var isProviderMenuOpen by remember { mutableStateOf(false) }
    var isModelMenuOpen by remember { mutableStateOf(false) }
    var isModeMenuOpen by remember { mutableStateOf(false) }
    var isFeedEngineMenuOpen by remember { mutableStateOf(false) }
    var isArticleEngineMenuOpen by remember { mutableStateOf(false) }
    var isTriggerMenuOpen by remember { mutableStateOf(false) }
    var isLanguagesMenuOpen by remember { mutableStateOf(false) }
    var isDailyLimitMenuOpen by remember { mutableStateOf(false) }

    val savedMessage = stringResource(R.string.ai_settings_key_saved_toast)
    val saveFailedMessage = stringResource(R.string.ai_settings_key_save_failed)

    LaunchedEffect(viewModel) { viewModel.refreshUsage() }

    LaunchedEffect(viewModel.keyEvent) {
        val event = viewModel.keyEvent ?: return@LaunchedEffect

        context.toast(if (event == AiKeyEvent.SAVED) savedMessage else saveFailedMessage)
        viewModel.onKeyEventShown()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.ai_settings_provider_section),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )

        ExposedDropdownMenuBox(
            expanded = isProviderMenuOpen,
            onExpandedChange = { isProviderMenuOpen = it },
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = providerLabel(viewModel.provider),
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.ai_settings_provider_title)) },
                trailingIcon = {
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = isProviderMenuOpen)
                },
                modifier = Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth(),
            )

            ExposedDropdownMenu(
                expanded = isProviderMenuOpen,
                onDismissRequest = { isProviderMenuOpen = false },
            ) {
                LlmProvider.entries.forEach { provider ->
                    DropdownMenuItem(
                        text = { Text(providerLabel(provider)) },
                        onClick = {
                            viewModel.onProviderChange(provider)
                            isProviderMenuOpen = false
                        },
                    )
                }
            }
        }

        OutlinedTextField(
            value = viewModel.endpoint,
            onValueChange = viewModel::onEndpointChange,
            label = { Text(stringResource(R.string.ai_settings_endpoint_title)) },
            placeholder = { Text(ENDPOINT_PLACEHOLDER) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { state ->
                    if (!state.isFocused) {
                        viewModel.onEndpointFocusLost()
                    }
                },
        )

        if (viewModel.endpoint.startsWith("http://", ignoreCase = true)) {
            Text(
                text = stringResource(R.string.ai_settings_insecure_endpoint_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        ExposedDropdownMenuBox(
            expanded = isModelMenuOpen,
            onExpandedChange = { isModelMenuOpen = it },
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = viewModel.model,
                onValueChange = viewModel::onModelChange,
                readOnly = !viewModel.isCustomModel,
                label = { Text(stringResource(R.string.ai_settings_model_title)) },
                placeholder = { Text(viewModel.modelPlaceholder) },
                singleLine = true,
                trailingIcon = {
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = isModelMenuOpen)
                },
                supportingText = viewModel.serverModels?.let { models ->
                    {
                        Text(
                            stringResource(R.string.ai_settings_models_from_server, models.size),
                        )
                    }
                },
                modifier = Modifier
                    .menuAnchor(
                        if (viewModel.isCustomModel) {
                            ExposedDropdownMenuAnchorType.PrimaryEditable
                        } else {
                            ExposedDropdownMenuAnchorType.PrimaryNotEditable
                        }
                    )
                    .fillMaxWidth(),
            )

            ExposedDropdownMenu(
                expanded = isModelMenuOpen,
                onDismissRequest = { isModelMenuOpen = false },
            ) {
                viewModel.modelOptions.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option) },
                        onClick = {
                            viewModel.onModelSelected(option)
                            isModelMenuOpen = false
                        },
                    )
                }

                if (viewModel.modelOptions.isNotEmpty()) {
                    HorizontalDivider()
                }

                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ai_settings_model_custom)) },
                    onClick = {
                        viewModel.onCustomModelSelected()
                        isModelMenuOpen = false
                    },
                )
            }
        }

        if (viewModel.hasKey && !viewModel.isReplacingKey) {
            OutlinedTextField(
                value = maskedKeyText(viewModel.maskedKey.orEmpty()),
                onValueChange = {},
                readOnly = true,
                enabled = false,
                label = { Text(stringResource(R.string.ai_settings_key_title)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            OutlinedTextField(
                value = viewModel.keyInput,
                onValueChange = viewModel::onKeyInputChange,
                label = { Text(stringResource(R.string.ai_settings_key_title)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (viewModel.hasKey && !viewModel.isReplacingKey) {
                FilledTonalButton(onClick = viewModel::startReplaceKey) {
                    Text(stringResource(R.string.ai_settings_key_replace))
                }
            } else {
                FilledTonalButton(
                    onClick = viewModel::saveKey,
                    enabled = viewModel.keyInput.isNotBlank(),
                ) {
                    Text(stringResource(R.string.ai_settings_key_save))
                }
            }

            TextButton(
                onClick = { isDeleteKeyOpen = true },
                enabled = viewModel.hasKey,
            ) {
                Text(stringResource(R.string.ai_settings_key_delete))
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (viewModel.hasKey) {
                    Icons.Rounded.VpnKey
                } else {
                    Icons.Rounded.Warning
                },
                contentDescription = null,
                tint = if (viewModel.hasKey) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                modifier = Modifier.size(20.dp),
            )

            Text(
                text = viewModel.maskedKey?.let {
                    stringResource(R.string.ai_settings_key_saved, it)
                } ?: stringResource(R.string.ai_settings_key_missing),
                style = MaterialTheme.typography.bodyLarge,
                color = if (viewModel.hasKey) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = viewModel::checkConnection,
                enabled = !viewModel.isChecking,
            ) {
                Text(stringResource(R.string.ai_settings_check_connection))
            }

            if (viewModel.isChecking) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }

        viewModel.connectionStatus?.let { status ->
            Text(
                text = connectionStatusText(status),
                style = MaterialTheme.typography.bodyMedium,
                color = if (status == ConnectionStatus.Working) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }

        HorizontalDivider()

        Text(
            text = stringResource(R.string.ai_settings_translation_section),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )

        // 0.5.39: the report, the queue line and the button stand right under the section title,
        // first thing in the panel: in 0.5.38 they sat at the very bottom of a long scroll and the
        // owner did not find them at all ("the line is not in the settings"). They are always drawn,
        // "has not run yet" included.
        // 0.5.38: what the last pass over the headlines did. Read only and never cut: the owner
        // photographs this line when the headlines are not translated, and the numbers name the
        // reason (no key, no engine, every line cached as same-language, an engine error, the
        // deadline spent on reading the list).
        Text(
            text = stringResource(R.string.ai_settings_title_pass_report),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 12.dp),
        )

        Text(
            text = viewModel.titlePassReport.ifBlank {
                stringResource(R.string.ai_settings_title_pass_report_empty)
            },
            style = MaterialTheme.typography.bodySmall,
        )

        // 0.5.39: when the list last asked for a pass and what the rule answered — the other half of
        // the report above: a pass that never ran leaves the report empty, this line says why.
        Text(
            text = stringResource(R.string.ai_settings_title_queue_report),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 12.dp),
        )

        Text(
            text = viewModel.titleQueueReport.ifBlank {
                stringResource(R.string.ai_settings_title_pass_report_empty)
            },
            style = MaterialTheme.typography.bodySmall,
        )

        // 0.5.39: the same pass the worker runs, right here and without WorkManager: the report
        // above changes at once, so "the worker never starts" and "the pass finds nothing" can be
        // told apart from this screen alone.
        FilledTonalButton(
            onClick = { viewModel.runTitlePass() },
            enabled = !viewModel.titlePassRunning,
            modifier = Modifier.padding(top = 12.dp),
        ) {
            Text(
                if (viewModel.titlePassRunning) {
                    stringResource(R.string.ai_settings_title_pass_running)
                } else {
                    stringResource(R.string.ai_settings_title_pass_run)
                }
            )
        }

        // 0.5.40: the translation cache itself, read-only: rows by kind, size, oldest and newest.
        // Nothing purged the table before this build — a pass now drops rows older than thirty
        // days on its own, so this line only says what is there.
        Text(
            text = stringResource(R.string.ai_settings_translation_cache_title),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 12.dp),
        )

        Text(
            text = viewModel.translationCacheSummary.ifBlank {
                stringResource(R.string.ai_settings_translation_cache_empty)
            },
            style = MaterialTheme.typography.bodySmall,
        )

        TranslationChoice(
            title = stringResource(R.string.ai_settings_engine_mode_title),
            value = engineModeLabel(viewModel.engineMode),
            expanded = isModeMenuOpen,
            onExpandedChange = { isModeMenuOpen = it },
            options = TranslationEngineMode.entries,
            optionLabel = { engineModeLabel(it) },
            onSelect = {
                viewModel.onEngineModeChange(it)
                isModeMenuOpen = false
            },
        )

        if (viewModel.engineMode == TranslationEngineMode.MIXED) {
            TranslationChoice(
                title = stringResource(R.string.ai_settings_feed_engine_title),
                value = engineLabel(viewModel.feedEngine),
                expanded = isFeedEngineMenuOpen,
                onExpandedChange = { isFeedEngineMenuOpen = it },
                options = viewModel.availableEngines,
                optionLabel = { engineLabel(it) },
                onSelect = {
                    viewModel.onFeedEngineChange(it)
                    isFeedEngineMenuOpen = false
                },
            )

            TranslationChoice(
                title = stringResource(R.string.ai_settings_article_engine_title),
                value = engineLabel(viewModel.articleEngine),
                expanded = isArticleEngineMenuOpen,
                onExpandedChange = { isArticleEngineMenuOpen = it },
                options = viewModel.availableEngines,
                optionLabel = { engineLabel(it) },
                onSelect = {
                    viewModel.onArticleEngineChange(it)
                    isArticleEngineMenuOpen = false
                },
            )
        } else {
            TranslationChoice(
                title = stringResource(R.string.ai_settings_engine_title),
                value = engineLabel(viewModel.articleEngine),
                expanded = isArticleEngineMenuOpen,
                onExpandedChange = { isArticleEngineMenuOpen = it },
                options = viewModel.availableEngines,
                optionLabel = { engineLabel(it) },
                onSelect = {
                    viewModel.onArticleEngineChange(it)
                    isArticleEngineMenuOpen = false
                },
            )
        }

        // 0.5.40: the engine the headline pass really uses, written out on the screen. In "one
        // engine for everything" the picker shows one row; this line is what the pass reads, so a
        // disagreement is visible instead of being discovered from the list.
        Text(
            text = stringResource(
                R.string.ai_settings_feed_engine_used,
                engineLabel(viewModel.feedEngineInUse),
            ),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        if (viewModel.feedEngineDrifts) {
            Text(
                text = stringResource(R.string.ai_settings_engine_split_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        if (TranslationEngineOption.MLKIT in listOf(viewModel.feedEngine, viewModel.articleEngine)) {
            Text(
                text = stringResource(R.string.ai_settings_engine_mlkit_hint),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        Text(text = stringResource(R.string.ai_settings_language_title))

        Box {
            OutlinedButton(onClick = { isLanguageMenuOpen = true }) {
                Text(languageLabel(viewModel.targetLanguage))
            }

            DropdownMenu(
                expanded = isLanguageMenuOpen,
                onDismissRequest = { isLanguageMenuOpen = false },
            ) {
                // Only explicit languages: there is no "same as the system" entry, because an
                // empty setting is "not picked" and no engine falls back to the phone's language.
                languages.forEach { tag ->
                    DropdownMenuItem(
                        text = { Text(languageLabel(tag)) },
                        onClick = {
                            viewModel.onTargetLanguageChange(tag)
                            isLanguageMenuOpen = false
                        },
                    )
                }
            }
        }

        TranslationChoice(
            title = stringResource(R.string.ai_settings_when_title),
            value = triggerLabel(viewModel.trigger),
            expanded = isTriggerMenuOpen,
            onExpandedChange = { isTriggerMenuOpen = it },
            options = TranslationTrigger.entries,
            optionLabel = { triggerLabel(it) },
            onSelect = {
                viewModel.onTriggerChange(it)
                isTriggerMenuOpen = false
            },
        )

        TranslationChoice(
            title = stringResource(R.string.ai_settings_languages_title),
            value = languagesLabel(viewModel.languages),
            expanded = isLanguagesMenuOpen,
            onExpandedChange = { isLanguagesMenuOpen = it },
            options = TranslationLanguages.entries,
            optionLabel = { languagesLabel(it) },
            onSelect = {
                viewModel.onLanguagesChange(it)
                isLanguagesMenuOpen = false
            },
        )

        val dailyLimitChoice = TranslationDailyLimit.normalize(viewModel.dailyLimit.toIntOrNull() ?: 0)

        TranslationChoice(
            title = stringResource(R.string.ai_settings_daily_limit_title),
            value = dailyLimitLabel(dailyLimitChoice),
            expanded = isDailyLimitMenuOpen,
            onExpandedChange = { isDailyLimitMenuOpen = it },
            options = DAILY_LIMIT_STEPS,
            optionLabel = { dailyLimitLabel(it) },
            onSelect = {
                viewModel.onDailyLimitChange(it.toString())
                isDailyLimitMenuOpen = false
            },
        )

        Text(
            text = if (dailyLimitChoice == 0) {
                stringResource(R.string.ai_settings_usage_unlimited, viewModel.requestsToday)
            } else {
                stringResource(
                    R.string.ai_settings_usage,
                    viewModel.requestsToday,
                    dailyLimitChoice,
                )
            },
            style = MaterialTheme.typography.bodyMedium,
        )

    }

    if (isDeleteKeyOpen) {
        AlertDialog(
            onDismissRequest = { isDeleteKeyOpen = false },
            title = { Text(stringResource(R.string.ai_settings_key_delete_confirm_title)) },
            text = { Text(stringResource(R.string.ai_settings_key_delete_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteKey()
                        isDeleteKeyOpen = false
                    }
                ) {
                    Text(stringResource(R.string.ai_settings_key_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { isDeleteKeyOpen = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}

/**
 * `••••••••` plus the last four characters of the saved key — the same four the old status line
 * showed, so the owner can tell two keys apart without either being readable.
 */
private fun maskedKeyText(maskedKey: String): String {
    return MASK_PREFIX + maskedKey.takeLast(MASKED_TAIL_LENGTH)
}

/**
 * M12: one of the three translation lists. Same shape as the provider and model pickers above, so
 * the panel has one way of choosing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> TranslationChoice(
    title: String,
    value: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    options: List<T>,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = onExpandedChange,
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(title) },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )

        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = { onSelect(option) },
                )
            }
        }
    }
}

/**
 * The daily request limit is picked, not typed: the list is the ladder itself, ten rungs and no
 * rung added for the stored value — an off-ladder number is read as the nearest higher rung when
 * the setting is read (`TranslationDailyLimit.normalize`), so the list stays one list.
 */
private val DAILY_LIMIT_STEPS = TranslationDailyLimit.steps

@Composable
private fun dailyLimitLabel(limit: Int): String {
    return if (limit == 0) {
        stringResource(R.string.ai_settings_daily_limit_none)
    } else {
        stringResource(R.string.ai_settings_daily_limit_option, limit)
    }
}

@Composable
private fun engineLabel(option: TranslationEngineOption): String {
    return when (option) {
        TranslationEngineOption.GOOGLE -> stringResource(R.string.ai_settings_engine_google)
        TranslationEngineOption.LLM -> stringResource(R.string.ai_settings_engine_llm)
        TranslationEngineOption.MLKIT -> stringResource(R.string.ai_settings_engine_mlkit)
        TranslationEngineOption.MANUAL -> stringResource(R.string.ai_settings_engine_manual)
    }
}

@Composable
private fun engineModeLabel(value: TranslationEngineMode): String {
    return when (value) {
        TranslationEngineMode.MIXED -> stringResource(R.string.ai_settings_engine_mode_mixed)
        TranslationEngineMode.SINGLE -> stringResource(R.string.ai_settings_engine_mode_single)
    }
}

@Composable
private fun triggerLabel(value: TranslationTrigger): String {
    return when (value) {
        TranslationTrigger.NEVER -> stringResource(R.string.ai_settings_trigger_never)
        TranslationTrigger.ON_OPEN -> stringResource(R.string.ai_settings_trigger_on_open)
        TranslationTrigger.ON_BUTTON -> stringResource(R.string.ai_settings_trigger_on_button)
        TranslationTrigger.BACKGROUND -> stringResource(R.string.ai_settings_trigger_background)
    }
}

@Composable
private fun languagesLabel(value: TranslationLanguages): String {
    return when (value) {
        TranslationLanguages.DIFFER -> stringResource(R.string.ai_settings_languages_differ)
        TranslationLanguages.ALL -> stringResource(R.string.ai_settings_languages_all)
    }
}

@Composable
private fun providerLabel(provider: LlmProvider): String {
    return provider.displayName.ifBlank {
        stringResource(R.string.ai_settings_provider_custom)
    }
}

/**
 * The picked language named in itself — "Русский", "English", "Deutsch". An empty setting is
 * "not picked" and says so: it is never shown as the phone's own language, which is what used to
 * make an unanswered setting look like "English (Canada)".
 */
@Composable
private fun languageLabel(tag: String): String {
    if (tag.isBlank()) {
        return stringResource(R.string.translation_language_not_chosen)
    }

    return TranslationTargetLanguages.displayName(tag)
}

@Composable
private fun connectionStatusText(status: ConnectionStatus): String {
    return when (status) {
        ConnectionStatus.Working -> stringResource(R.string.ai_settings_status_working)
        is ConnectionStatus.Failure -> when (status.kind) {
            LlmErrorKind.UNAUTHORIZED -> stringResource(R.string.ai_settings_status_key_rejected)
            LlmErrorKind.MODEL_NOT_FOUND -> stringResource(R.string.ai_settings_status_model_not_found)
            LlmErrorKind.UNREACHABLE -> stringResource(R.string.ai_settings_status_unreachable)
            LlmErrorKind.PROVIDER_LIMIT -> stringResource(R.string.ai_settings_status_provider_limit)
            LlmErrorKind.LENGTH, LlmErrorKind.SERVER_ERROR ->
                stringResource(R.string.ai_settings_status_server_error, status.code)
        }
    }
}

private const val ENDPOINT_PLACEHOLDER = "https://api.openai.com/v1"
private const val MASK_PREFIX = "••••••••"
private const val MASKED_TAIL_LENGTH = 4
