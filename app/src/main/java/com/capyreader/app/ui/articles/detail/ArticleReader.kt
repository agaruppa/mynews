package com.capyreader.app.ui.articles.detail

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.capyreader.app.R
import com.capyreader.app.common.AudioEnclosure
import com.capyreader.app.common.Media
import com.capyreader.app.common.shareImage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.ReaderImageVisibility
import com.capyreader.app.ui.ConnectivityType
import com.capyreader.app.ui.LocalConnectivity
import com.capyreader.app.ui.LocalLinkOpener
import com.capyreader.app.ui.articles.ColumnScrollbar
import com.capyreader.app.ui.articles.media.ImageSaver
import com.capyreader.app.ui.articles.reader.AnchorRegistry
import com.capyreader.app.ui.articles.reader.ArticleReaderContent
import com.capyreader.app.ui.articles.reader.LocalReaderPageHeight
import com.capyreader.app.ui.articles.reader.PageDirection
import com.capyreader.app.ui.articles.reader.LocalReaderStyle
import com.capyreader.app.ui.articles.reader.ReaderActions
import com.capyreader.app.ui.articles.reader.RestoreReadingPositionEffect
import com.capyreader.app.ui.articles.reader.galleryItems
import com.capyreader.app.ui.articles.reader.largestSource
import com.capyreader.app.ui.articles.reader.rememberReaderStyle
import com.capyreader.app.preferences.ArticleListLayout
import com.capyreader.app.ui.collectChangesWithCurrent
import com.capyreader.app.ui.components.LocalSnackbarHost
import com.capyreader.app.ui.components.rememberSaveableShareLink
import com.jocmp.capy.Article
import com.jocmp.capy.articles.ArticleContent.BlockedBySite
import com.jocmp.capy.common.launchIO
import com.jocmp.capy.common.launchUI
import com.jocmp.capy.common.withUIContext
import com.jocmp.mallet.LinearArticle
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun ArticleReader(
    article: Article,
    flattened: LinearArticle?,
    blockedBySite: BlockedBySite? = null,
    scrollState: ScrollState,
    pinToolbars: Boolean,
    showToolbars: Boolean,
    onHideToolbars: () -> Unit,
    onToggleToolbars: () -> Unit,
    onTurnPastArticle: (PageDirection) -> Unit,
    openAtEnd: Boolean,
    onOpenedAtEnd: () -> Unit,
    onReadThrough: () -> Unit = {},
    onSelectMedia: (media: Media) -> Unit,
    onFullscreenVideo: (uri: String) -> Unit,
    onSelectAudio: (audio: AudioEnclosure) -> Unit = {},
    onPauseAudio: () -> Unit = {},
    currentAudioUrl: String? = null,
    isAudioPlaying: Boolean = false,
    isAudioBuffering: Boolean = false,
    appPreferences: AppPreferences = koinInject(),
) {
    val (shareLink, setShareLink) = rememberSaveableShareLink()
    val (shareImageUrl, setImageUrl) = rememberSaveable { mutableStateOf<String?>(null) }
    val linkOpener = LocalLinkOpener.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbarHost.current
    val successMessage = stringResource(R.string.media_save_success)
    val failureMessage = stringResource(R.string.media_save_failure)
    val shareFailureMessage = stringResource(R.string.media_share_failure)

    fun showSnackbar(message: String) {
        scope.launchUI {
            snackbar.showSnackbar(message)
        }
    }

    fun saveImage(imageUrl: String) {
        scope.launchIO {
            val result = ImageSaver.saveImage(imageUrl, context = context)

            withUIContext {
                result.fold(
                    onSuccess = {
                        showSnackbar(successMessage)
                    },
                    onFailure = {
                        showSnackbar(failureMessage)
                    }
                )

            }
        }

        setImageUrl(null)
    }

    fun shareImage(imageUrl: String) {
        scope.launchIO {
            ImageSaver.shareImage(imageUrl, context = context)
                .fold(
                    onSuccess = { uri ->
                        context.shareImage(uri)
                    },
                    onFailure = {
                        showSnackbar(shareFailureMessage)
                    }
                )
        }

        setImageUrl(null)
    }

    val anchors = remember(scrollState) { AnchorRegistry(scrollState) }

    val isRestored = RestoreReadingPositionEffect(
        articleID = article.id,
        anchors = anchors,
        scrollState = scrollState,
    )

    // Keep the initial intent after ArticleView clears its one-shot openAtEnd signal.
    var openedAtEnd by remember(article.id) { mutableStateOf(openAtEnd) }
    var userProgress by remember(article.id, flattened) { mutableStateOf(false) }
    val recordUserProgress by rememberUpdatedState { userProgress = true }
    val clearUserProgress by rememberUpdatedState { userProgress = false }
    val userScroll = remember(article.id) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) recordUserProgress()
                return Offset.Zero
            }
        }
    }

    // Observe the vertical scroller's own gesture source as well. An outer nested-scroll
    // parent may consume a drag or Compose may report no consumed delta at the boundary.
    LaunchedEffect(article.id, flattened, scrollState) {
        scrollState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start || interaction is DragInteraction.Stop) {
                recordUserProgress()
            }
        }
    }

    val currentOpenAtEnd by rememberUpdatedState(openAtEnd)
    LaunchedEffect(article.id, openAtEnd) {
        if (openAtEnd) openedAtEnd = true
    }

    LaunchedEffect(article.id, openedAtEnd) {
        if (!openedAtEnd) {
            return@LaunchedEffect
        }

        clearUserProgress()
        onOpenedAtEnd()

        var pinnedEnd = 0

        snapshotFlow { scrollState.maxValue }.collect { end ->
            if (end != Int.MAX_VALUE && !userProgress && scrollState.value >= pinnedEnd) {
                scrollState.scrollTo(end)
                pinnedEnd = end
            }
        }
    }

    val currentOnReadThrough by rememberUpdatedState(onReadThrough)

    // Only report a real end after layout. Short articles count when fully laid out;
    // do not count an excerpt while the full article is loading.
    var laidOut by remember(article.id, flattened) { mutableStateOf(false) }
    var reported by remember(article.id) { mutableStateOf(false) }
    LaunchedEffect(article.id, flattened, article.fullContent) {
        snapshotFlow {
            val max = scrollState.maxValue
            val hasMeasuredScrollRange = max > 0 && max != Int.MAX_VALUE
            shouldReportReadThrough(
                value = scrollState.value,
                max = max,
                laidOut = scrollState.viewportSize > 0 && (laidOut || hasMeasuredScrollRange),
                contentReady = flattened != null && article.fullContent != Article.FullContentState.LOADING,
                initiallyProgrammatic = currentOpenAtEnd || openedAtEnd || isRestored,
                userProgress = userProgress,
            )
        }.collect { shouldReport ->
                if (!reported && shouldReport) {
                    reported = true
                    currentOnReadThrough()
                }
            }
    }

    val currentFlattened by rememberUpdatedState(flattened)
    val currentOnSelectMedia by rememberUpdatedState(onSelectMedia)
    val currentOnFullscreenVideo by rememberUpdatedState(onFullscreenVideo)
    val currentOnSelectAudio by rememberUpdatedState(onSelectAudio)
    val currentArticle by rememberUpdatedState(article)

    val externalUrl = article.url?.toString() ?: article.siteURL
    val openExternalLink = {
        externalUrl?.let { linkOpener.open(it.toUri()) }
        Unit
    }

    val actions = remember(article.id, linkOpener) {
        ReaderActions(
            onLinkClick = { url, elementIndex ->
                scope.launch {
                    if (elementIndex != null) clearUserProgress()
                    val scrolled = elementIndex != null && anchors.scrollTo(elementIndex)

                    if (!scrolled) {
                        linkOpener.open(url.toUri())
                    }
                }
            },
            onLinkLongPress = { link -> setShareLink(link) },
            onImageClick = { image ->
                val items = currentFlattened?.galleryItems().orEmpty()
                val clickedUrl = image.largestSource()?.imgUri
                val index = items.indexOfFirst { it.url == clickedUrl }.coerceAtLeast(0)

                if (items.isNotEmpty()) {
                    currentOnSelectMedia(Media(images = items, startIndex = index))
                }
            },
            onImageLongPress = { url -> setImageUrl(url) },
            onAudioClick = { url ->
                currentOnSelectAudio(
                    AudioEnclosure(
                        articleID = currentArticle.id,
                        url = url,
                        title = currentArticle.title,
                        feedName = currentArticle.feedName,
                        durationSeconds = null,
                        artworkUrl = null,
                    )
                )
            },
            onFullscreenVideo = { uri -> currentOnFullscreenVideo(uri) },
        )
    }

    val showImages = rememberImageVisibility()
    val readerStyle = rememberReaderStyle(showImages = showImages)
    val articleListLayout by appPreferences.articleListOptions.layout.collectChangesWithCurrent()

    CompositionLocalProvider(
        LocalReaderStyle provides readerStyle,
    ) {
        ScrollableArticle(
            scrollState = scrollState,
            pinToolbars = pinToolbars,
            showToolbars = showToolbars,
            onHideToolbars = onHideToolbars,
            onToggleToolbars = onToggleToolbars,
            onTurnPastArticle = onTurnPastArticle,
            onUserPageForward = recordUserProgress,
            onContentPositioned = {
                anchors.contentCoordinates = it
                laidOut = true
            },
            userScroll = userScroll,
        ) {
            ArticleReaderContent(
                article = article,
                flattened = flattened,
                blockedBySite = blockedBySite,
                actions = actions,
                onOpenExternalLink = openExternalLink,
                currentAudioUrl = currentAudioUrl,
                isAudioPlaying = isAudioPlaying,
                isAudioBuffering = isAudioBuffering,
                onSelectAudio = onSelectAudio,
                onPauseAudio = onPauseAudio,
                showMagazineHero = articleListLayout == ArticleListLayout.MAGAZINE,
                onElementPositioned = { index, coordinates -> anchors.register(index, coordinates) },
            )
        }
    }

    if (shareLink != null) {
        ShareLinkDialog(
            onClose = {
                setShareLink(null)
            },
            link = shareLink,
        )
    }

    if (shareImageUrl != null) {
        ShareImageDialog(
            onClose = {
                setImageUrl(null)
            },
            imageUrl = shareImageUrl,
            onSave = { saveImage(shareImageUrl) },
            onShare = { shareImage(shareImageUrl) },
        )
    }
}

@Composable
private fun ScrollableArticle(
    scrollState: ScrollState,
    pinToolbars: Boolean,
    showToolbars: Boolean,
    onHideToolbars: () -> Unit,
    onToggleToolbars: () -> Unit,
    onTurnPastArticle: (PageDirection) -> Unit,
    onContentPositioned: (coordinates: androidx.compose.ui.layout.LayoutCoordinates) -> Unit,
    userScroll: NestedScrollConnection,
    onUserPageForward: () -> Unit,
    content: @Composable () -> Unit,
) {
    PageTurnGestures(
        scrollState = scrollState,
        pinToolbars = pinToolbars,
        showToolbars = showToolbars,
        onHideToolbars = onHideToolbars,
        onToggleToolbars = onToggleToolbars,
        onTurnPastArticle = onTurnPastArticle,
        onUserPageForward = onUserPageForward,
    ) {
        BoxWithConstraints {
            val pageHeight = maxHeight - WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

            ColumnScrollbar(state = scrollState) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(userScroll)
                        .verticalScroll(scrollState)
                        .onGloballyPositioned { coordinates ->
                            onContentPositioned(coordinates)
                        }
                ) {
                    if (!pinToolbars) {
                        Spacer(Modifier.height(ArticleBarDefaults.topBarOffset))
                    }
                    CompositionLocalProvider(LocalReaderPageHeight provides pageHeight) {
                        content()
                    }
                }
            }
        }
    }
}

@Composable
fun rememberImageVisibility(appPreferences: AppPreferences = koinInject()): Boolean {
    val imagePreference by appPreferences.readerOptions
        .imageVisibility
        .changes()
        .collectAsState(appPreferences.readerOptions.imageVisibility.get())

    val connectivity = LocalConnectivity.current

    return imagePreference == ReaderImageVisibility.ALWAYS_SHOW ||
            (imagePreference == ReaderImageVisibility.SHOW_ON_WIFI && connectivity.isOnWifi)
}

private val ConnectivityType.isOnWifi
    get() = this == ConnectivityType.WIFI || this == ConnectivityType.ETHERNET
