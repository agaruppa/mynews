package com.capyreader.app.ui.articles

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.capyreader.app.R
import com.capyreader.app.preferences.ThemeMode
import com.capyreader.app.ui.components.LocalSnackbarHost
import com.capyreader.app.ui.articles.list.ArticleActionMenu
import com.capyreader.app.ui.fixtures.PreviewKoinApplication
import com.capyreader.app.ui.theme.CapyTheme
import com.jocmp.capy.logging.CapyLog
import com.jocmp.capy.Account
import com.jocmp.capy.Article
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.EnclosureType
import com.jocmp.capy.Folder
import com.jocmp.capy.MarkRead
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.persistence.ArticleRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.net.URL
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.TimeZone

/**
 * How many articles one source may put into a journal issue, per refresh. Three is the default the
 * brief asks for: a channel that publishes ten items between two refreshes fills three places in
 * the issue. Zero means no limit at all — the issue is then one chronology over the whole window
 * and nothing is counted out of it. When a limit is set, the rest of a source's articles are not
 * dropped: they stay in the database and show up in the feed's own list.
 */
const val DefaultJournalPerFeedLimit: Int = 3

/** How many of the newest articles an issue is built from — the window, not the issue itself. */
const val JournalWindowLimit: Long = 500

/**
 * Journal mode: ONE issue, mixed.
 *
 * The order is the publication date of the article as the feed gave it — one chronology over every
 * source, so a busy feed cannot push the others down the list. Nothing is grouped by source and
 * there are no theme headings: a heading for a theme with nothing left under the current filter
 * would be an empty strip, and this list never draws one.
 *
 * Rule against one talkative feed filling the issue: a feed puts at most [perFeedLimit] articles
 * into the issue. The extras are counted out here, not deleted — they keep their place in the
 * database and in the feed's own list, and a later issue picks them up again.
 *
 * An article without a publication date takes its place by the moment it arrived: the brief puts
 * such an article into the limit on equal terms, ordered by arrival with the identifier breaking a
 * tie, so a zero publication stamp is filled in with the arrival stamp of the current pass instead
 * of pushing the article under every dated one (see [journalStamp]).
 */
@Composable
fun ArticleListJournal(
    filter: ArticleFilter,
    since: OffsetDateTime,
    selectedArticleKey: String?,
    listState: LazyListState,
    onSelect: (article: Article) -> Unit,
    onMarkAllRead: (range: MarkRead) -> Unit = {},
    onIssueChange: (issue: List<JournalRow>) -> Unit = {},
    /** The one substitution point of the app: the screen's view model turns an article into a row. */
    itemFor: suspend (Article) -> ArticleItem = { it.toItem(translated = null) },
    /**
     * 0.5.40: how many times the translation cache has moved. The issue is read once, the cards are
     * rebuilt whenever this changes — the journal is the layout of the unread list, and it used to
     * build its cards in the same read as the issue and never look at the cache again: a pass that
     * translated the headlines wrote them down and the cards on the screen kept the English ones
     * until the filter changed or the app restarted. The paged list has always followed the cache
     * (`withTranslatedItems`); this is the same rule for the issue.
     */
    translationVersion: Long = 0L,
    perFeedLimit: Int = DefaultJournalPerFeedLimit,
    noteFilter: NoteFilterSettings = NoteFilterSettings(),
    dimReadArticles: Boolean = true,
    /** The rows this scroll marked read: the issue is a snapshot, so it dims them itself. */
    readArticleIDs: Set<String> = emptySet(),
    contentPadding: PaddingValues = PaddingValues(),
) {
    val account: Account = koinInject()
    val folders by account.folders.collectAsState(initial = emptyList())

    var issue by remember { mutableStateOf(emptyList<JournalRow>()) }
    // The card drawn for each row, built in the same read as the issue itself: the journal comes
    // from the database rather than from the pager, and its lines are substituted on the same rule.
    var issueItems by remember { mutableStateOf(emptyMap<String, ArticleItem>()) }

    LaunchedEffect(filter, since, perFeedLimit, folders) {
        issue = withContext(Dispatchers.IO) {
            loadJournalIssue(
                account = account,
                filter = filter,
                since = since,
                perFeedLimit = perFeedLimit,
                folders = folders,
            )
        }
    }

    // 0.5.40: the cards are built from the issue and from the translation cache, and rebuilt when
    // the cache moves. Nothing is loaded from the database again here — the issue is a snapshot,
    // only the two lines of each row follow the translations the pass stored.
    LaunchedEffect(issue, translationVersion) {
        if (issue.isEmpty()) {
            issueItems = emptyMap()

            return@LaunchedEffect
        }

        issueItems = withContext(Dispatchers.IO) {
            issue.associate { row -> row.article.id to itemFor(row.article) }
        }
    }

    // The unread counter the screen draws is the issue's own: an article the limit kept out of the
    // issue is not counted, so the badge and the list can never disagree.
    LaunchedEffect(issue) {
        onIssueChange(issue)
    }

    val currentTime = rememberCurrentTime()

    // The issue the screen draws: the note filter drops whole rows, so a hidden note leaves neither
    // a card nor the spacing around it. When every note of the issue is hidden the issue comes back
    // whole — the brief's check: an empty result must not make the list empty.
    val visibleIssue = remember(issue, noteFilter) {
        issue.filterHiddenNotes(noteFilter) { row: JournalRow -> row.article }
    }

    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(
            count = visibleIssue.size,
            key = { index -> visibleIssue[index].article.id },
            // 0.5.46: every row of the issue is the same kind of card, so the list can reuse the
            // subcompose slot instead of treating each row as a new content type.
            contentType = { "journal_card" },
        ) { index ->
            val row = visibleIssue[index]

            ArticleJournalCard(
                item = issueItems[row.article.id] ?: return@items,
                index = index,
                selected = selectedArticleKey == row.article.id,
                dim = dimReadArticles && (row.article.read || row.article.id in readArticleIDs),
                currentTime = currentTime,
                onSelect = { onSelect(row.article) },
                onMarkAllRead = onMarkAllRead,
                // 0.5.46: no .animateItem() here — an appearing card was animated on every pass
                // and the animation is what the scroll could not afford.
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

/**
 * The issue itself: one list, newest publication date first, at most [perFeedLimit] articles from
 * one feed, every article once.
 *
 * The boundary is arrival, not the calendar: an article is a candidate for the current issue only
 * when it came into the database at its feed's last refresh that brought articles, which is what
 * [currentBatch] holds (article id to the stamp it arrived with). A refresh that found no news
 * leaves that boundary where it was, so the issue stays as it was instead of turning empty; a
 * channel that never brought anything is in the issue with its whole history, capped by the limit.
 * Whatever the limit keeps out stays in the database and in the channel's own list — nothing is
 * deleted, and the next issue starts from the next refresh that brings something.
 *
 * [perFeedLimit] of zero means the limit takes no part at all: no arrival filter, no per-feed
 * counting, the same list as without it.
 */
fun journalIssue(
    articles: List<Article>,
    perFeedLimit: Int,
    currentBatch: Map<String, Long> = emptyMap(),
    themeNames: Map<String, String> = emptyMap(),
): List<JournalRow> {
    val seen = HashSet<String>(articles.size)
    val perFeed = HashMap<String, Int>(articles.size)
    val issue = ArrayList<JournalRow>(articles.size)
    val limited = perFeedLimit > 0

    for (article in articles.sortedWith(journalOrder(currentBatch))) {
        if (!seen.add(article.id)) continue

        // An article from an earlier refresh is not part of this issue, but it is not lost either.
        if (limited && article.id !in currentBatch) continue

        val taken = perFeed[article.feedID] ?: 0

        if (limited && taken >= perFeedLimit) continue

        perFeed[article.feedID] = taken + 1
        issue += JournalRow(
            article = article,
            themeName = themeNames[article.feedID].orEmpty(),
        )
    }

    return issue
}

/**
 * The unread number under the same rule as the list: an article the limit kept out of the issue is
 * not in the badge either.
 */
fun journalUnreadCount(issue: List<JournalRow>): Long {
    return issue.count { !it.article.read }.toLong()
}

/**
 * One chronology, newest first. An article takes its place by the publication date the feed gave
 * it; an article the feed gave no date takes it by the moment it arrived (see [journalStamp]). That
 * is the brief's "on equal terms, ordered by arrival, the identifier breaking a tie": a dateless
 * article is not counted out of the limit just because the feed gave no date, and it is not pushed
 * under every dated article of its channel either. The identifier breaks a tie for both.
 */
private fun journalOrder(arrivals: Map<String, Long>): Comparator<Article> = Comparator { left, right ->
    val byDate = journalStamp(right, arrivals).compareTo(journalStamp(left, arrivals))

    if (byDate != 0) byDate else right.id.compareTo(left.id)
}

/**
 * Where an article takes its place: its publication date, or — when the feed gave none (a zero
 * stamp) — the arrival stamp of the current pass ([arrivals], epoch milliseconds). Both are
 * compared in milliseconds, so the two never tie by accident of units; an article with neither a
 * date nor an arrival stamp stays at the very end.
 */
private fun journalStamp(article: Article, arrivals: Map<String, Long>): Long {
    val published = article.publishedAt.toEpochSecond()

    if (published > 0L) return published * 1000L

    return arrivals[article.id] ?: 0L
}

/**
 * One row of the issue: the article, and the theme it comes from. [themeName] is kept for the data
 * layer; the card draws the channel name instead, so an issue stays one mixed chronology with no
 * theme headings.
 */
data class JournalRow(
    val article: Article,
    val themeName: String,
)

private fun loadJournalIssue(
    account: Account,
    filter: ArticleFilter,
    since: OffsetDateTime,
    perFeedLimit: Int,
    folders: List<Folder>,
): List<JournalRow> {
    val themeNames = LinkedHashMap<String, String>()

    folders.forEach { folder ->
        folder.feeds.forEach { feed -> themeNames[feed.id] = folder.title }
    }

    val records = ArticleRecords(account.database)

    val articles = when (filter) {
        is ArticleFilter.Articles -> records.byStatus.all(
            status = filter.status,
            query = null,
            limit = JournalWindowLimit,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            since = since,
        )

        is ArticleFilter.Today -> records.byToday.all(
            status = filter.status,
            query = null,
            limit = JournalWindowLimit,
            offset = 0,
            sortOrder = SortOrder.NEWEST_FIRST,
            since = since,
        )

        // 0.5.36: the journal reads only the two article filters; a folder or a saved search used to
        // come back as a silent empty list. Nothing is drawn for them — the screen does not ask —
        // and the journal now says so instead of hiding a path that went nowhere.
        else -> {
            CapyLog.warn(
                "article_journal",
                mapOf("stage" to "unsupported_filter", "filter" to filter::class.simpleName.orEmpty())
            )

            return emptyList()
        }
    }.executeAsList()

    // Only a real limit needs the arrival boundary; at zero the query is not even run. The
    // boundary is the start of the last pass that brought articles to each channel, so a pass that
    // found no news leaves the batch — and the issue — exactly as it was, and a channel that never
    // brought anything contributes its whole history, capped by the limit. 0.5.44: a mark that no
    // article backs counts as no mark, so a stamp 0.5.42 left behind for an empty pass no longer
    // empties the issue either — the query settles that for every channel at once.
    val currentBatch = if (perFeedLimit > 0) records.journalCurrentBatch() else emptyMap()

    return journalIssue(
        articles = articles,
        perFeedLimit = perFeedLimit,
        currentBatch = currentBatch,
        themeNames = themeNames,
    )
}

private val CARD_SHAPE = RoundedCornerShape(12.dp)
private val CARD_MEDIA_SHAPE = RoundedCornerShape(12.dp)
private const val READ_IMAGE_ALPHA = 0.6f

/** How much of the screen's width the list padding and the card padding take from a cover. */
private val CARD_MEDIA_SIDE_PADDING = 32.dp

/**
 * The Flipboard-style card the journal uses for every article. The source (channel) is a line at
 * the top of the card, not a strip above it: a circle with the channel's first letter, coloured
 * from the channel name so it stays stable between launches, then the channel name in small text.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArticleJournalCard(
    item: ArticleItem,
    index: Int,
    selected: Boolean,
    dim: Boolean,
    currentTime: LocalDateTime,
    onSelect: () -> Unit,
    onMarkAllRead: (MarkRead) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val article = item.article
    val imageURL = article.imageURL
    val context = LocalContext.current
    val feedName = article.displayFeedName(context)
    val feedInitial = feedName.trim().firstOrNull()?.uppercase() ?: "•"
    val channelColor = channelColor(feedName)
    // The lines this card draws were decided before it was built — the same rule as a row in the
    // regular list, and the same one point in the view model.
    val title = item.displayTitle
    val summary = item.displaySummary.orEmpty()

    val disabledColor = ListItemDefaults.colors().disabledContentColor
    val titleColor = if (dim) disabledColor else MaterialTheme.colorScheme.onSurface
    val metaColor = if (dim) disabledColor else MaterialTheme.colorScheme.onSurfaceVariant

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

    // 0.5.46: the size the cover is decoded at — the width the card draws its picture at (the
    // screen minus the list padding and the card padding) and the 16:9 height that goes with it.
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val (mediaWidthPx, mediaHeightPx) = remember(configuration.screenWidthDp, density) {
        val width = with(density) {
            (configuration.screenWidthDp.dp - CARD_MEDIA_SIDE_PADDING * 2).toPx()
        }.toInt().coerceAtLeast(1)

        width to (width * 9 / 16).coerceAtLeast(1)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(
                onClick = onSelect,
                onLongClick = openArticleMenu,
                onLongClickLabel = stringResource(R.string.article_actions_open_menu),
            )
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(channelColor),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = feedInitial,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Text(
                text = feedName,
                color = metaColor,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))

        if (imageURL != null) {
            // 0.5.46: one layer for the whole media block. The cover, the scrim and the headline
            // used to be three nodes: a clip on the box, an alpha layer on the image alone and a
            // full-size gradient Box on top of it. That is the drawing cost a long issue paid for
            // on every card. The shape and the dim are now one graphicsLayer on the box itself,
            // and the scrim is drawn by the image's own node — one pass, no extra layout node.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .graphicsLayer(
                        shape = CARD_MEDIA_SHAPE,
                        clip = true,
                        alpha = if (dim) READ_IMAGE_ALPHA else 1f,
                    )
                    .background(MaterialTheme.colorScheme.surfaceContainer)
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(imageURL)
                        // The cover is decoded at the size the card draws it: a picture decoded at
                        // its own full resolution was scaled down on every frame.
                        .size(mediaWidthPx, mediaHeightPx)
                        .crossfade(false)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            // The headline sits over the lower part of the cover, in white over a
                            // scrim that fades from transparent to black at 75% so the light theme
                            // and the dark theme read the same over a picture.
                            val scrim = Brush.verticalGradient(
                                0.35f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.75f),
                            )

                            onDrawWithContent {
                                drawContent()
                                drawRect(brush = scrim)
                            }
                        },
                )

                if (title.isNotBlank()) {
                    // The dim is the box's layer now, so the headline is the plain white it was:
                    // the alpha of the whole block takes it down together with the cover.
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(12.dp),
                    )
                }
            }
        } else if (title.isNotBlank()) {
            // No cover: the title moves right under the source line in the normal content colour,
            // and no blank box is left where the picture would have been.
            Text(
                text = title,
                color = titleColor,
                fontSize = 20.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (summary.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = summary,
                color = metaColor,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = journalRelativeTime(article.publishedAt, currentTime),
                color = metaColor,
                fontSize = 12.sp,
                maxLines = 1,
            )

            Spacer(Modifier.weight(1f))

            if (article.starred) {
                Icon(
                    Icons.Rounded.Star,
                    contentDescription = null,
                    tint = metaColor,
                    modifier = Modifier.size(12.dp),
                )
            }

            if (article.enclosureType == EnclosureType.AUDIO) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = metaColor,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }

    val articleActions = LocalArticleActions.current

    // 0.5.46: the menu is built only while it is open. It used to be composed for every card in
    // the issue — a DropdownMenu per row, on screen or not.
    if (isArticleMenuOpen) {
        ArticleActionMenu(
            expanded = true,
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

/**
 * A stable colour for a channel, taken from its name only: the same name maps to the same colour
 * on every launch, on every device, in both themes.
 */
private fun channelColor(name: String): Color {
    if (name.isBlank()) return CHANNEL_PALETTE.first()

    return CHANNEL_PALETTE[Math.floorMod(name.hashCode(), CHANNEL_PALETTE.size)]
}

/**
 * The publication time in the compact relative form the card's footer uses: minutes and hours on
 * the same day, "yesterday" for the day before, and a short numeric date for anything older.
 */
@Composable
private fun journalRelativeTime(
    time: ZonedDateTime,
    currentTime: LocalDateTime,
): String {
    val local = time.withZoneSameInstant(TimeZone.getDefault().toZoneId()).toLocalDateTime()
    val today = currentTime.toLocalDate()
    val day = local.toLocalDate()

    return when {
        day == today -> {
            val minutes = ChronoUnit.MINUTES.between(local, currentTime).coerceAtLeast(1)

            if (minutes < 60) {
                stringResource(R.string.article_journal_minutes_ago, minutes)
            } else {
                val hours = ChronoUnit.HOURS.between(local, currentTime).coerceAtLeast(1)
                stringResource(R.string.article_journal_hours_ago, hours)
            }
        }

        day == today.minusDays(1) -> stringResource(R.string.article_journal_yesterday)

        else -> SHORT_NUMERIC_DATE.format(local)
    }
}

private val SHORT_NUMERIC_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM")

private val CHANNEL_PALETTE = listOf(
    Color(0xFFEF5350),
    Color(0xFFEC407A),
    Color(0xFFAB47BC),
    Color(0xFF7E57C2),
    Color(0xFF5C6BC0),
    Color(0xFF42A5F5),
    Color(0xFF29B6F6),
    Color(0xFF26A69A),
    Color(0xFF66BB6A),
    Color(0xFFFFA726),
    Color(0xFFFF7043),
    Color(0xFF8D6E63),
)

private val PREVIEW_TIME = ZonedDateTime.of(2024, 2, 11, 8, 33, 0, 0, ZoneOffset.UTC)

private fun journalPreviewArticle(
    id: String,
    feedName: String,
    withImage: Boolean,
    title: String,
) = Article(
    id = id,
    feedID = "feed-$id",
    title = title,
    author = null,
    contentHTML = "<div>Test</div>",
    url = URL("https://example.com/$id"),
    summary = "A two line excerpt shown under the headline in grey, cut with an ellipsis.",
    imageURL = if (withImage) "https://example.com/cover.jpg" else null,
    updatedAt = PREVIEW_TIME,
    publishedAt = PREVIEW_TIME,
    read = false,
    starred = true,
    feedName = feedName,
    faviconURL = "https://example.com/favicon.ico",
    enclosureType = EnclosureType.AUDIO,
)

@Composable
private fun JournalCardGallery(themeMode: ThemeMode) {
    PreviewKoinApplication {
        CapyTheme(themeMode = themeMode, preview = true) {
            val currentTime = LocalDateTime.now()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ArticleJournalCard(
                    item = journalPreviewArticle(
                        id = "1",
                        feedName = "The Verge",
                        withImage = true,
                        title = "A headline set over the picture, two lines deep",
                    ).toItem(translated = null),
                    index = 0,
                    selected = false,
                    dim = false,
                    currentTime = currentTime,
                    onSelect = {},
                )
                ArticleJournalCard(
                    item = journalPreviewArticle(
                        id = "2",
                        feedName = "Roofing Digest",
                        withImage = false,
                        title = "No picture: the headline moves under the source line",
                    ).toItem(translated = null),
                    index = 1,
                    selected = false,
                    dim = false,
                    currentTime = currentTime,
                    onSelect = {},
                )
                ArticleJournalCard(
                    item = journalPreviewArticle(
                        id = "3",
                        feedName = "Example Channel",
                        withImage = true,
                        title = "A headline long enough to wrap onto a fourth line is cut at three with an ellipsis",
                    ).toItem(translated = null),
                    index = 2,
                    selected = false,
                    dim = false,
                    currentTime = currentTime,
                    onSelect = {},
                )
            }
        }
    }
}

@Preview
@Composable
private fun JournalCardGalleryLight() {
    JournalCardGallery(ThemeMode.LIGHT)
}

@Preview
@Composable
private fun JournalCardGalleryDark() {
    JournalCardGallery(ThemeMode.DARK)
}
