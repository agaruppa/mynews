package com.capyreader.app.ui.articles.magazine

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.capyreader.app.R
import com.capyreader.app.preferences.AppTheme
import com.capyreader.app.preferences.ThemeMode
import com.capyreader.app.ui.articles.ArticleItem
import com.capyreader.app.ui.articles.ArticleRowOptions
import com.capyreader.app.ui.articles.toItem
import com.capyreader.app.ui.articles.FaviconBadge
import com.capyreader.app.ui.articles.StyleProviders
import com.capyreader.app.ui.articles.list.ArticleActionMenu
import com.capyreader.app.ui.articles.LocalArticleActions
import com.capyreader.app.ui.articles.LocalLabelsActions
import com.capyreader.app.ui.components.LocalSnackbarHost
import com.capyreader.app.ui.articles.rememberAccentColor
import com.capyreader.app.ui.articles.displayFeedName
import com.capyreader.app.ui.fixtures.PreviewKoinApplication
import com.capyreader.app.ui.theme.CapyTheme
import com.capyreader.app.ui.theme.LocalAppTheme
import com.jocmp.capy.Article
import com.jocmp.capy.EnclosureType
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.relativeTime
import com.capyreader.app.ui.LocalTimeFormats
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlinx.coroutines.launch

private val CARD_SHAPE = RoundedCornerShape(16.dp)

private const val READ_IMAGE_ALPHA = 0.6f

private val HERO_TITLE_STYLE = TextStyle(
    fontSize = 20.sp,
    lineHeight = 24.sp,
    fontWeight = FontWeight.Bold,
)

private val CARD_TITLE_STYLE = TextStyle(
    fontSize = 15.sp,
    lineHeight = 19.sp,
    fontWeight = FontWeight.Bold,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MagazineCoverCard(
    item: ArticleItem,
    index: Int,
    hero: Boolean,
    selected: Boolean,
    dim: Boolean,
    options: ArticleRowOptions,
    currentTime: LocalDateTime,
    onSelect: () -> Unit,
    onMarkAllRead: (MarkRead) -> Unit = {},
) {
    val article = item.article
    val isMonochrome = LocalAppTheme.current.value == AppTheme.MONOCHROME
    val haptics = LocalHapticFeedback.current
    val (isArticleMenuOpen, setArticleMenuOpen) = remember { mutableStateOf(false) }
    val labelsActions = LocalLabelsActions.current
    val snackbarHost = LocalSnackbarHost.current
    val scope = rememberCoroutineScope()
    val savedForLaterMessage = stringResource(R.string.saved_for_later_success)
    val openArticleMenu = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        setArticleMenuOpen(true)
    }
    val disabledColor = ListItemDefaults.colors().disabledContentColor
    val titleColor = if (dim) disabledColor else MaterialTheme.colorScheme.onSurface
    val metaColor = if (dim) disabledColor else MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = if (isMonochrome) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.primary
    }
    val titleMaxLines = if (options.shortenTitles) 3 else Int.MAX_VALUE

    StyleProviders(options) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CARD_SHAPE)
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = openArticleMenu,
                    onLongClickLabel = stringResource(R.string.article_actions_open_menu),
                )
                .drawWithContent {
                    drawContent()

                    if (selected) {
                        drawSelectedOutline(outlineColor)
                    }
                }
        ) {
            MagazineCardMedia(
                article = article,
                title = item.displayTitle,
                hero = hero,
                dim = dim,
                titleColor = titleColor,
                metaColor = metaColor,
                titleMaxLines = titleMaxLines,
                currentTime = currentTime,
            )

            if (!hero) {
                Column(
                    modifier = Modifier.padding(
                        start = 4.dp,
                        end = 4.dp,
                        top = 8.dp,
                        bottom = 4.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MagazineCardMeta(
                        article = article,
                        color = metaColor,
                        currentTime = currentTime,
                    )

                    MagazineCardTitle(
                        title = item.displayTitle,
                        style = CARD_TITLE_STYLE,
                        color = titleColor,
                        maxLines = titleMaxLines,
                    )
                }
            }

            // Same long-press menu as a list row; it is anchored at the card so it opens where
            // the finger was.
            val articleActions = LocalArticleActions.current

            ArticleActionMenu(
                expanded = isArticleMenuOpen,
                article = article,
                index = index,
                showLabels = labelsActions.showLabels,
                showSaveForLater = articleActions.showSaveForLater,
                onMarkAllRead = {
                    setArticleMenuOpen(false)
                    onMarkAllRead(it)
                },
                onOpenLabels = {
                    setArticleMenuOpen(false)
                    labelsActions.openSheet(article.id)
                },
                onSaveForLater = { url ->
                    setArticleMenuOpen(false)
                    articleActions.saveForLater(url) { result ->
                        if (result.isSuccess) {
                            scope.launch { snackbarHost.showSnackbar(savedForLaterMessage) }
                        }
                    }
                },
                onDismissRequest = {
                    setArticleMenuOpen(false)
                }
            )
        }
    }
}

@Composable
private fun MagazineCardMedia(
    article: Article,
    title: String,
    hero: Boolean,
    dim: Boolean,
    titleColor: Color,
    metaColor: Color,
    titleMaxLines: Int,
    currentTime: LocalDateTime,
) {
    val imageURL = article.imageURL
    // A hero card sets its text over the picture, so it always uses light text on the scrim
    // rather than the theme's content colour.
    val overImage = hero && imageURL != null
    val heroTitleColor = if (overImage) {
        Color.White.copy(alpha = if (dim) READ_IMAGE_ALPHA else 1f)
    } else {
        titleColor
    }
    val heroMetaColor = if (overImage) {
        Color.White.copy(alpha = if (dim) READ_IMAGE_ALPHA else 0.85f)
    } else {
        metaColor
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(magazineImageAspectRatio(hero))
            .clip(CARD_SHAPE)
    ) {
        if (imageURL != null) {
            AsyncImage(
                model = imageURL,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (dim) READ_IMAGE_ALPHA else 1f)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
            )
        } else {
            MagazineTypographicCover(article = article, hero = hero, dim = dim)
        }

        if (hero) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.35f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.45f),
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MagazineCardMeta(
                    article = article,
                    color = heroMetaColor,
                    currentTime = currentTime,
                )

                MagazineCardTitle(
                    title = title,
                    style = HERO_TITLE_STYLE,
                    color = heroTitleColor,
                    maxLines = titleMaxLines,
                )
            }
        }
    }
}

@Composable
private fun MagazineCardMeta(
    article: Article,
    color: Color,
    currentTime: LocalDateTime,
) {
    val context = LocalContext.current
    val metaStyle = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = article.displayFeedName(context).uppercase(),
            style = metaStyle,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )

        Text(
            text = relativeTime(
                time = article.publishedAt,
                currentTime = currentTime,
                formats = LocalTimeFormats.current,
            ),
            style = metaStyle,
            color = color,
            maxLines = 1,
        )

        if (article.starred) {
            Icon(
                Icons.Rounded.Star,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp),
            )
        }

        if (article.enclosureType == EnclosureType.AUDIO) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp),
            )
        }

        if (!article.read) {
            Box(
                Modifier
                    .size(6.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
    }
}

@Composable
private fun MagazineCardTitle(
    title: String,
    style: TextStyle,
    color: Color,
    maxLines: Int,
) {
    if (title.isNotBlank()) {
        Text(
            text = title,
            style = style,
            color = color,
            maxLines = maxLines,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun MagazineTypographicCover(article: Article, hero: Boolean, dim: Boolean) {
    val context = LocalContext.current
    val accentColor = rememberMagazineCoverColor(article.faviconURL)
    val ghostColor = MaterialTheme.colorScheme.onSurface
    val feedInitial = article.displayFeedName(context).trim().firstOrNull()?.uppercase() ?: "•"

    Box(
        Modifier
            .fillMaxSize()
            .alpha(if (dim) READ_IMAGE_ALPHA else 1f)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to accentColor.copy(alpha = 0.22f),
                        1f to Color.Transparent,
                    )
                )
        )

        Text(
            text = feedInitial,
            fontSize = 48.sp,
            fontWeight = FontWeight.Black,
            color = ghostColor.copy(alpha = 0.1f),
            modifier = Modifier.align(Alignment.Center),
        )

        Box(
            Modifier
                .align(if (hero) Alignment.TopStart else Alignment.TopEnd)
                .padding(8.dp)
        ) {
            FaviconBadge(url = article.faviconURL, size = 20.dp)
        }
    }
}

@Composable
private fun rememberMagazineCoverColor(faviconURL: String?): Color {
    val accentColor = rememberAccentColor(faviconURL)

    return accentColor ?: MaterialTheme.colorScheme.primaryContainer
}

@Composable
fun PlaceholderMagazineCard(hero: Boolean) {
    val blockColor = MaterialTheme.colorScheme.surfaceContainer

    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(magazineImageAspectRatio(hero))
                .clip(CARD_SHAPE)
                .background(blockColor)
        )

        Box(
            Modifier
                .padding(top = 8.dp)
                .fillMaxWidth(0.6f)
                .height(12.dp)
                .clip(MaterialTheme.shapes.small)
                .background(blockColor)
        )

        Box(
            Modifier
                .padding(top = 6.dp)
                .fillMaxWidth(0.9f)
                .height(14.dp)
                .clip(MaterialTheme.shapes.small)
                .background(blockColor)
        )

        Box(
            Modifier
                .padding(top = 4.dp)
                .fillMaxWidth(0.75f)
                .height(14.dp)
                .clip(MaterialTheme.shapes.small)
                .background(blockColor)
        )
    }
}

private fun DrawScope.drawSelectedOutline(color: Color) {
    val stroke = SELECTED_OUTLINE_WIDTH.toPx()
    val inset = SELECTED_OUTLINE_INSET.toPx() + stroke / 2

    drawRoundRect(
        color = color,
        topLeft = Offset(inset, inset),
        size = Size(size.width - inset * 2, size.height - inset * 2),
        cornerRadius = CornerRadius(SELECTED_OUTLINE_CORNER.toPx()),
        style = Stroke(width = stroke),
    )
}

private val SELECTED_OUTLINE_WIDTH = 2.dp
private val SELECTED_OUTLINE_INSET = 4.dp
private val SELECTED_OUTLINE_CORNER = 16.dp

private val PREVIEW_TIME = ZonedDateTime.of(2024, 2, 11, 8, 33, 0, 0, ZoneOffset.UTC)

private fun magazinePreviewArticle(withImage: Boolean, read: Boolean = false) = Article(
    id = "288",
    feedID = "123",
    title = "A headline set over the picture, two lines deep",
    author = "Andrew Romero",
    contentHTML = "<div>Test</div>",
    imageURL = if (withImage) "https://example.com/cover.jpg" else null,
    summary = "The Galaxy S24 series packs a lot of AI narrative.",
    url = URL("https://example.com/article"),
    updatedAt = PREVIEW_TIME,
    publishedAt = PREVIEW_TIME,
    read = read,
    starred = true,
    feedName = "The Verge",
    faviconURL = "https://example.com/favicon.ico",
    enclosureType = EnclosureType.AUDIO,
)

@Composable
private fun MagazineCardGallery(appTheme: AppTheme, themeMode: ThemeMode) {
    PreviewKoinApplication {
        CapyTheme(appTheme = appTheme, themeMode = themeMode, preview = true) {
            val currentTime = LocalDateTime.now()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                listOf(true, false).forEach { hero ->
                    listOf(true, false).forEach { withImage ->
                        listOf(false, true).forEach { read ->
                            listOf(false, true).forEach { selected ->
                                MagazineCoverCard(
                                    item = magazinePreviewArticle(
                                        withImage = withImage,
                                        read = read,
                                    ).toItem(translated = null),
                                    index = 0,
                                    hero = hero,
                                    selected = selected,
                                    dim = read,
                                    options = ArticleRowOptions(),
                                    currentTime = currentTime,
                                    onSelect = {},
                                )
                            }
                        }
                    }
                }

                PlaceholderMagazineCard(hero = true)
                PlaceholderMagazineCard(hero = false)
            }
        }
    }
}

@Preview(name = "Magazine card - light", widthDp = 400, heightDp = 2400)
@Composable
private fun MagazineCardPreviewLight() {
    MagazineCardGallery(appTheme = AppTheme.DEFAULT, themeMode = ThemeMode.LIGHT)
}

@Preview(name = "Magazine card - dark", widthDp = 400, heightDp = 2400)
@Composable
private fun MagazineCardPreviewDark() {
    MagazineCardGallery(appTheme = AppTheme.DEFAULT, themeMode = ThemeMode.DARK)
}

@Preview(name = "Magazine card - monochrome", widthDp = 400, heightDp = 2400)
@Composable
private fun MagazineCardPreviewMonochrome() {
    MagazineCardGallery(appTheme = AppTheme.MONOCHROME, themeMode = ThemeMode.LIGHT)
}

@Preview(name = "Magazine card - RTL", widthDp = 400, heightDp = 2400, locale = "ar")
@Composable
private fun MagazineCardPreviewRtl() {
    MagazineCardGallery(appTheme = AppTheme.DEFAULT, themeMode = ThemeMode.LIGHT)
}
