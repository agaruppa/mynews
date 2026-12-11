package com.capyreader.app.ui.articles.detail

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.capyreader.app.R
import com.capyreader.app.ui.articles.FullContentLoadingIcon
import com.capyreader.app.ui.articles.rememberMarkdownExportActions
import com.capyreader.app.ui.components.ToolbarTooltip
import com.jocmp.capy.Article
import com.jocmp.capy.Article.FullContentState.LOADED
import com.jocmp.capy.Article.FullContentState.LOADING

private val slideSpec = spring<IntOffset>(stiffness = 700f)

/**
 * P14fix2: the reader draws the read toggle only for an article of the current issue. An article
 * opened from the archive already happened — the archive is its own screen, not a deferred list —
 * so the toggle is not drawn for it. The flag comes from the route the archive opened
 * ([com.capyreader.app.ui.Route.ArticleDetail.fromArchive]), not from a second archive query.
 */
internal fun showsReadToggle(openedFromArchive: Boolean): Boolean = !openedFromArchive

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ArticleBottomBar(
    show: Boolean,
    article: Article,
    hasNextArticle: Boolean,
    onToggleExtractContent: () -> Unit,
    onToggleRead: (() -> Unit)?,
    onToggleStar: () -> Unit,
    onSelectNext: () -> Unit,
) {
    val markdownExport = rememberMarkdownExportActions()
    val readActionLabel = stringResource(
        if (article.read) R.string.article_view_mark_as_unread else R.string.article_view_mark_as_read
    )
    val starActionLabel = stringResource(
        if (article.starred) R.string.article_view_unstar else R.string.article_view_star
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = show,
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = slideSpec) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }, animationSpec = slideSpec) + fadeOut(),
        ) {
            val view = LocalView.current

            HorizontalFloatingToolbar(
                expanded = true,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = ArticleBarDefaults.FloatingToolbarBottomGap),
            ) {
                // P14fix2: an article opened from the archive gets no read toggle at all — the
                // archive is not a deferred list, so there is no "back to the list" path, grey or
                // otherwise. The current issue keeps the button as it was.
                onToggleRead?.let { toggleRead ->
                    ToolbarTooltip(
                        positioning = TooltipAnchorPosition.Above,
                        message = readActionLabel
                    ) {
                        IconButton(onClick = { toggleRead() }) {
                            Icon(
                                if (article.read) Icons.Outlined.FiberManualRecord else Icons.Rounded.FiberManualRecord,
                                contentDescription = readActionLabel,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = starActionLabel
                ) {
                    IconButton(onClick = { onToggleStar() }) {
                        Icon(
                            if (article.starred) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                            contentDescription = starActionLabel,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.article_bottom_bar_next_article)
                ) {
                    IconButton(
                        enabled = hasNextArticle,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onSelectNext()
                        },
                    ) {
                        Icon(
                            Icons.Rounded.ExpandMore,
                            contentDescription = stringResource(R.string.article_bottom_bar_next_article),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.extract_full_content)
                ) {
                    IconButton(onClick = { onToggleExtractContent() }) {
                        if (article.fullContent == LOADING) {
                            FullContentLoadingIcon()
                        } else {
                            Icon(
                                painterResource(id = extractIcon(article.fullContent)),
                                contentDescription = stringResource(R.string.extract_full_content),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.article_share_markdown)
                ) {
                    IconButton(onClick = { markdownExport.share(article = article) }) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.article_share_markdown),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.article_save_to_folder)
                ) {
                    IconButton(onClick = { markdownExport.save(article = article) }) {
                        Icon(
                            Icons.Rounded.SaveAlt,
                            contentDescription = stringResource(R.string.article_save_to_folder),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun extractIcon(fullContentState: Article.FullContentState) = when (fullContentState) {
    LOADED -> R.drawable.icon_article_filled
    Article.FullContentState.ERROR -> R.drawable.icon_article_error
    else -> R.drawable.icon_article_empty
}
