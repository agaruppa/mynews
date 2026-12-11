package com.capyreader.app.ui.articles.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.capyreader.app.R
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.translation.FallbackReason
import com.capyreader.app.ui.articles.DeletePageDialog
import com.capyreader.app.ui.articles.rememberNoteFilterActions
import com.capyreader.app.ui.articles.showNoteFilterMessage
import com.capyreader.app.ui.articles.list.NoteFilterMenuItem
import com.jocmp.capy.Article
import com.capyreader.app.ui.articles.LocalArticleActions
import com.capyreader.app.ui.articles.LocalLabelsActions
import com.capyreader.app.ui.articles.LocalTranslation
import com.capyreader.app.ui.articles.TranslationEvent
import com.capyreader.app.ui.articles.TranslationUiState
import com.capyreader.app.ui.components.ToolbarTooltip
import com.capyreader.app.ui.fixtures.PreviewKoinApplication
import com.capyreader.app.ui.components.LocalSnackbarHost
import com.jocmp.capy.translation.TranslationError
import kotlinx.coroutines.launch

private val sizeSpec = spring<IntSize>(stiffness = 700f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleTopBar(
    show: Boolean,
    isScrolled: Boolean,
    articleId: String,
    canDeletePage: Boolean = false,
    canSaveExternally: Boolean = false,
    onDeletePage: () -> Unit = {},
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    noteArticle: Article? = null,
    onClose: () -> Unit,
) {
    val containerColor = MaterialTheme.colorScheme.surface
    val labelsActions = LocalLabelsActions.current
    val translation = LocalTranslation.current
    val snackbarHost = LocalSnackbarHost.current
    val (isStyleSheetOpen, setStyleSheetOpen) = rememberSaveable { mutableStateOf(false) }
    val (isDeletePageDialogOpen, setDeletePageDialogOpen) = rememberSaveable { mutableStateOf(false) }

    val translationEvent = translation.event
    val retryLabel = stringResource(R.string.article_translation_retry)
    val notConfiguredLabel = stringResource(R.string.translation_not_configured)
    val openSettingsLabel = stringResource(R.string.translation_open_settings)
    val partialMessage = translationEvent?.let { event ->
        when (event) {
            is TranslationEvent.Partial -> stringResource(
                R.string.translation_partial,
                event.translated,
                event.total,
            )

            is TranslationEvent.BudgetExhausted -> stringResource(
                R.string.translation_budget_exhausted,
                event.limit,
            )
        }
    }
    val errorMessage = (translationEvent as? TranslationEvent.Partial)?.error?.let { error ->
        when (error) {
            TranslationError.NETWORK -> stringResource(R.string.translation_error_network)
            TranslationError.UNAUTHORIZED -> stringResource(R.string.translation_error_key)
            TranslationError.PROVIDER_LIMIT -> stringResource(R.string.translation_error_provider_limit)
            TranslationError.BUDGET -> stringResource(R.string.translation_error_budget)
            TranslationError.MODEL_NOT_FOUND -> stringResource(R.string.translation_error_model)
            TranslationError.LOCAL_MODEL -> stringResource(R.string.translation_error_local_model)
            TranslationError.EMPTY_ANSWER -> stringResource(R.string.translation_error_empty_answer)
            TranslationError.SERVER -> null
        }
    }

    LaunchedEffect(translationEvent) {
        val event = translationEvent ?: return@LaunchedEffect
        val message = errorMessage ?: partialMessage ?: return@LaunchedEffect

        val actionLabel = when {
            event is TranslationEvent.Partial -> retryLabel
            else -> null
        }

        val result = snackbarHost.showSnackbar(
            message = message,
            actionLabel = actionLabel,
            withDismissAction = true,
        )

        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
            translation.translate()
        }

        translation.onEventShown()
    }

    LaunchedEffect(translation.state) {
        if (translation.state != TranslationUiState.NOT_CONFIGURED) return@LaunchedEffect

        val result = snackbarHost.showSnackbar(
            message = notConfiguredLabel,
            actionLabel = openSettingsLabel,
            withDismissAction = true,
        )

        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
            translation.openAiSettings()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(modifier = Modifier.drawBehind { drawRect(containerColor) }) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
            )

            // 3B: whose translation the reader is looking at, when it is not the engine they picked.
            TranslationNoticeStrip()

            AnimatedVisibility(
                visible = show,
                enter = expandVertically(
                    expandFrom = Alignment.Bottom,
                    animationSpec = sizeSpec
                ),
                exit = shrinkVertically(
                    shrinkTowards = Alignment.Bottom,
                    animationSpec = sizeSpec
                ),
            ) {
                TopAppBar(
                    navigationIcon = {
                        ArticleNavigationIcon(
                            isFullscreen = isFullscreen,
                            onToggleFullscreen = onToggleFullscreen,
                            onClose = onClose,
                        )
                    },
                    title = {
                        // One line says how far the translation went: the whole article, or only
                        // the feed's excerpt because the page could not be fetched.
                        val statusLabel = when (val state = translation.state) {
                            TranslationUiState.TRANSLATED -> stringResource(
                                R.string.article_translation_status_full
                            )

                            is TranslationUiState.TRANSLATED_PARTIAL -> if (state.fromExcerpt) {
                                stringResource(R.string.article_translation_status_excerpt)
                            } else {
                                stringResource(R.string.article_translation_status_partial)
                            }

                            else -> null
                        }

                        if (statusLabel != null) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        // The reader is the one place the note filter can always be undone from: the
                        // row that offered it has already been filtered out of the list, while the
                        // article itself is right here. The snackbar is shown from this bar's scope,
                        // which lives as long as the reader does.
                        if (noteArticle != null) {
                            val noteFilterActions = rememberNoteFilterActions()
                            val noteScope = rememberCoroutineScope()
                            val noteUndoLabel = stringResource(R.string.article_note_filter_undo)
                            val noteMenuLabel = stringResource(R.string.article_note_filter_menu)
                            var isNoteMenuOpen by remember { mutableStateOf(false) }

                            Box {
                                ToolbarTooltip(message = noteMenuLabel) {
                                    IconButton(onClick = { isNoteMenuOpen = true }) {
                                        Icon(
                                            Icons.Outlined.VisibilityOff,
                                            contentDescription = noteMenuLabel,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }

                                DropdownMenu(
                                    expanded = isNoteMenuOpen,
                                    onDismissRequest = { isNoteMenuOpen = false },
                                ) {
                                    NoteFilterMenuItem(
                                        article = noteArticle,
                                        actions = noteFilterActions,
                                        onDismissRequest = { isNoteMenuOpen = false },
                                        onMessage = { message, previous ->
                                            noteScope.launch {
                                                snackbarHost.showNoteFilterMessage(
                                                    message = message,
                                                    undoLabel = noteUndoLabel,
                                                    previous = previous,
                                                    actions = noteFilterActions,
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (canSaveExternally) {
                            val articleActions = LocalArticleActions.current
                            val snackbar = LocalSnackbarHost.current
                            val scope = rememberCoroutineScope()
                            val savedMessage = stringResource(R.string.article_actions_save_externally_success)
                            val failedMessage = stringResource(R.string.article_actions_save_externally_failure)

                            ToolbarTooltip(
                                message = stringResource(R.string.article_actions_save_externally)
                            ) {
                                IconButton(onClick = {
                                    articleActions.saveExternally(articleId) { result ->
                                        scope.launch {
                                            snackbar.showSnackbar(
                                                if (result.isSuccess) savedMessage else failedMessage
                                            )
                                        }
                                    }
                                }) {
                                    Icon(
                                        Icons.Outlined.Save,
                                        contentDescription = stringResource(R.string.article_actions_save_externally),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                        if (canDeletePage) {
                            ToolbarTooltip(
                                message = stringResource(R.string.article_actions_delete_page)
                            ) {
                                IconButton(
                                    onClick = { setDeletePageDialogOpen(true) },
                                ) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = stringResource(R.string.article_actions_delete_page),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                        if (labelsActions.showLabels) {
                            ToolbarTooltip(
                                message = stringResource(R.string.freshrss_article_actions_label)
                            ) {
                                IconButton(
                                    onClick = { labelsActions.openSheet(articleId) },
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.Label,
                                        contentDescription = stringResource(R.string.freshrss_article_actions_label),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                        ToolbarTooltip(
                            message = when (translation.state) {
                                TranslationUiState.NONE -> stringResource(R.string.article_translate)
                                TranslationUiState.TRANSLATED,
                                is TranslationUiState.TRANSLATED_PARTIAL,
                                -> stringResource(R.string.article_translation_show_original)

                                TranslationUiState.SAME_LANGUAGE -> stringResource(
                                    R.string.article_translation_same_language,
                                    ""
                                )

                                is TranslationUiState.ERROR -> stringResource(
                                    R.string.article_translation_retry
                                )

                                TranslationUiState.NOT_CONFIGURED -> notConfiguredLabel

                                else -> stringResource(R.string.article_translating)
                            }
                        ) {
                            IconButton(
                                enabled = translation.state !is TranslationUiState.TRANSLATING &&
                                    translation.state != TranslationUiState.DETECTING,
                                onClick = {
                                    when (translation.state) {
                                        TranslationUiState.TRANSLATED,
                                        is TranslationUiState.TRANSLATED_PARTIAL,
                                        -> translation.showOriginal()

                                        TranslationUiState.SAME_LANGUAGE -> Unit
                                        TranslationUiState.NOT_CONFIGURED -> translation.translate()
                                        else -> translation.translate()
                                    }
                                },
                            ) {
                                val isBusy = translation.state is TranslationUiState.TRANSLATING ||
                                    translation.state == TranslationUiState.DETECTING

                                if (isBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Icon(
                                        Icons.Rounded.Translate,
                                        contentDescription = stringResource(R.string.article_translate),
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }
                        }
                        ToolbarTooltip(
                            message = stringResource(R.string.article_style_options)
                        ) {
                            IconButton(
                                onClick = { setStyleSheetOpen(true) },
                            ) {
                                Icon(
                                    Icons.Outlined.FormatSize,
                                    contentDescription = stringResource(R.string.article_style_options),
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    },
                    windowInsets = WindowInsets(0.dp),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                    ),
                )
            }
            if (isScrolled) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    thickness = 0.5f.dp,
                )
            }
        }
    }

    if (isStyleSheetOpen) {
        ModalBottomSheet(onDismissRequest = { setStyleSheetOpen(false) }) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
            ) {
                ArticleStylePicker()
            }
        }
    }

    if (isDeletePageDialogOpen) {
        DeletePageDialog(
            onConfirm = {
                setDeletePageDialogOpen(false)
                onDeletePage()
            },
            onDismissRequest = { setDeletePageDialogOpen(false) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview
@Composable
private fun ArticleTopBarPreview() {
    PreviewKoinApplication {
        ArticleTopBar(
            show = true,
            isScrolled = false,
            articleId = "",
            onClose = {}
        )
    }
}

/**
 * 3B: a strip, not a snackbar. When the picked engine refused and a stand-in translated the article,
 * the reader says whose work it is — one line, no buttons that open other screens. "Retry" is here
 * for the case the message is about as well: 429, a spent allowance, a killed connection.
 */
@Composable
private fun TranslationNoticeStrip() {
    val translation = LocalTranslation.current
    val notice = translation.notice ?: return

    val message = when {
        notice.reason == FallbackReason.BUDGET -> stringResource(R.string.translation_error_budget)
        notice.engine == TranslationEngineOption.GOOGLE -> stringResource(R.string.translation_fallback_notice)
        else -> stringResource(R.string.translation_fallback_notice_other)
    }

    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            TextButton(onClick = { translation.translate() }) {
                Text(stringResource(R.string.article_translation_retry))
            }
        }
    }
}
