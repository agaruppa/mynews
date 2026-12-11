package com.capyreader.app.ui.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capyreader.app.R
import com.capyreader.app.common.ImagePreview
import com.capyreader.app.common.RowItem
import com.capyreader.app.preferences.AfterReadAllBehavior
import com.capyreader.app.preferences.AppTheme
import com.capyreader.app.preferences.ArticleListGrouping
import com.capyreader.app.preferences.ArticleListVerticalSwipe
import com.capyreader.app.preferences.BackAction
import com.capyreader.app.preferences.BadgeStyle
import com.capyreader.app.preferences.RowSwipeOption
import com.capyreader.app.ui.articles.ArticleListFontScale
import com.capyreader.app.ui.articles.ArticleRowOptions
import com.capyreader.app.ui.articles.FaviconBadge
import com.capyreader.app.ui.articles.MarkReadPosition
import com.capyreader.app.ui.articles.StyleProviders
import com.capyreader.app.ui.articles.list.ArticleListItem
import com.capyreader.app.ui.components.FormSection
import com.capyreader.app.ui.components.LabelStyle
import com.capyreader.app.ui.components.TextSwitch
import com.capyreader.app.ui.settings.PreferenceSelect
import com.capyreader.app.ui.settings.filters.FilterKeywords
import com.capyreader.app.ui.settings.filters.FiltersItem
import com.capyreader.app.ui.settings.filters.LocalFilterKeywords
import com.capyreader.app.ui.theme.LocalAppTheme
import java.lang.String.CASE_INSENSITIVE_ORDER
import kotlin.math.roundToInt
import org.koin.androidx.compose.koinViewModel
import com.capyreader.app.ui.articles.MarkReadOnOpen

@Composable
fun ArticleListPreviewRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    PreviewArticleRow(
        rowOptions = ArticleRowOptions(
            showIcon = viewModel.showFeedIcons,
            showSummary = viewModel.showSummary,
            showFeedName = viewModel.showFeedName,
            imagePreview = viewModel.imagePreview,
            fontScale = viewModel.fontScale,
            shortenTitles = viewModel.shortenTitles,
            dim = false,
        )
    )
}

@Composable
fun ArticleListFontSizeRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    val fontScales = ArticleListFontScale.entries

    FormSection(
        title = stringResource(R.string.article_font_scale_label),
        labelStyle = LabelStyle.COMPACT,
    ) {
        RowItem {
            Slider(
                steps = fontScales.size - 2,
                valueRange = 0f..(fontScales.size - 1).toFloat(),
                value = viewModel.fontScale.ordinal.toFloat(),
                onValueChange = {
                    viewModel.updateFontScale(fontScales[it.roundToInt()])
                }
            )
        }
    }
}

@Composable
fun UnreadBadgesRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.badgeStyle,
        update = viewModel::updateBadgeStyle,
        options = BadgeStyle.entries,
        label = R.string.settings_panel_unread_counts_title,
        optionText = { stringResource(it.translationKey) },
    )
}

@Composable
fun ShowFeedNameRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updateFeedName,
            checked = viewModel.showFeedName,
            title = stringResource(R.string.settings_article_list_feed_name)
        )
    }
}

@Composable
fun ShowFeedIconsRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updateFeedIcons,
            checked = viewModel.showFeedIcons,
            title = stringResource(R.string.settings_article_list_feed_icons)
        )
    }
}

@Composable
fun ShowSummaryRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updateSummary,
            checked = viewModel.showSummary,
            title = stringResource(R.string.settings_article_list_summary)
        )
    }
}

@Composable
fun ShortenTitlesRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updateShortenTitles,
            checked = viewModel.shortenTitles,
            title = stringResource(R.string.settings_article_list_shorten_titles)
        )
    }
}

@Composable
fun ImagePreviewRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.imagePreview,
        update = viewModel::updateImagePreview,
        options = ImagePreview.sorted,
        label = R.string.image_preview_label,
        disabledOption = ImagePreview.NONE,
        optionText = {
            stringResource(id = it.translationKey)
        }
    )
}

@Composable
fun ArticleListGroupingRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.articleListGrouping,
        update = viewModel::updateArticleListGrouping,
        options = ArticleListGrouping.entries,
        label = R.string.article_list_grouping_label,
        optionText = { stringResource(it.translationKey) },
    )
}

private val JournalPerFeedLimitSteps = listOf(0, 1, 2, 3, 5, 10, 20)

@Composable
fun JournalPerFeedLimitRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.journalPerFeedLimit,
        update = viewModel::updateJournalPerFeedLimit,
        options = JournalPerFeedLimitSteps,
        label = R.string.article_list_journal_limit_label,
        optionText = {
            if (it <= 0) {
                stringResource(R.string.article_list_journal_limit_none)
            } else {
                stringResource(R.string.article_list_journal_limit_one, it)
            }
        },
    )
}

@Composable
fun MagazineLayoutRow(viewModel: DisplaySettingsViewModel = koinViewModel()) {
    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updateMagazineLayout,
            checked = viewModel.magazineLayout,
            title = stringResource(R.string.magazine_layout_label),
            subtitle = stringResource(R.string.magazine_layout_subtitle),
        )
    }
}

@Composable
fun ListSwipeStartRow(viewModel: GesturesSettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.rowSwipeStart,
        update = viewModel::updateRowSwipeStart,
        options = RowSwipeOption.sorted,
        label = R.string.settings_gestures_list_row_swipe_start,
        disabledOption = RowSwipeOption.DISABLED,
        optionText = { stringResource(it.translationKey) }
    )
}

@Composable
fun ListSwipeEndRow(viewModel: GesturesSettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.rowSwipeEnd,
        update = viewModel::updateRowSwipeEnd,
        options = RowSwipeOption.sorted,
        label = R.string.settings_gestures_list_row_swipe_end,
        disabledOption = RowSwipeOption.DISABLED,
        optionText = { stringResource(it.translationKey) }
    )
}

@Composable
fun ListSwipeUpRow(viewModel: GesturesSettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.listSwipeBottom,
        update = viewModel::updateListSwipeBottom,
        options = ArticleListVerticalSwipe.entries,
        label = R.string.settings_gestures_list_swipe_up,
        disabledOption = ArticleListVerticalSwipe.DISABLED,
        optionText = { stringResource(it.translationKey) }
    )
}

@Composable
fun BackActionRow(viewModel: GesturesSettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.backAction,
        update = viewModel::updateBackAction,
        options = BackAction.entries,
        label = R.string.settings_gestures_list_back_navigation_action,
        optionText = { stringResource(it.translationKey) }
    )
}

@Composable
fun MarkReadOnScrollRow(viewModel: GeneralSettingsViewModel = koinViewModel()) {
    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updateMarkReadOnScroll,
            checked = viewModel.markReadOnScroll,
            title = stringResource(R.string.settings_mark_read_on_scroll),
        )
    }

    MarkReadOnOpenRow(viewModel)
}

/**
 * When opening an article marks it read. Separate from the scroll switch: one decides what a tap
 * on the list does, this one decides what the reader itself does.
 */
@Composable
fun MarkReadOnOpenRow(viewModel: GeneralSettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.markReadOnOpen,
        update = viewModel::updateMarkReadOnOpen,
        options = MarkReadOnOpen.entries,
        label = R.string.settings_mark_read_on_open,
        optionText = { stringResource(it.translationKey) }
    )
}

@Composable
fun ConfirmMarkAllReadRow(viewModel: GeneralSettingsViewModel = koinViewModel()) {
    RowItem {
        TextSwitch(
            onCheckedChange = viewModel::updateConfirmMarkAllRead,
            checked = viewModel.confirmMarkAllRead,
            title = stringResource(R.string.settings_confirm_mark_all_read),
        )
    }
}

@Composable
fun AfterReadAllRow(viewModel: GeneralSettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.afterReadAll,
        update = viewModel::updateAfterReadAll,
        options = AfterReadAllBehavior.entries,
        label = R.string.after_read_all_behavior_label,
        optionText = {
            stringResource(id = it.translationKey)
        }
    )
}

@Composable
fun MarkAllReadPositionRow(viewModel: GeneralSettingsViewModel = koinViewModel()) {
    PreferenceSelect(
        selected = viewModel.markReadButtonPosition,
        update = viewModel::updateMarkReadButtonPosition,
        options = MarkReadPosition.entries,
        label = R.string.mark_all_read_button_position,
        optionText = {
            stringResource(id = it.translationKey)
        }
    )
}

@Composable
fun FiltersRow(viewModel: GeneralSettingsViewModel = koinViewModel()) {
    val keywords by viewModel.filterKeywords.collectAsStateWithLifecycle()

    val filterKeywords = FilterKeywords(
        keywords = keywords.toList().sortedWith(compareBy(CASE_INSENSITIVE_ORDER) { it }),
        remove = viewModel::removeFilterKeyword,
        add = viewModel::addFilterKeyword,
    )

    // One root, because the registry renders a setting inside a Box: two roots would stack on top
    // of each other instead of one under the other.
    Column {
        CompositionLocalProvider(LocalFilterKeywords provides filterKeywords) {
            FiltersItem()
        }

        IncomingCleanerSection(
            viewModel = viewModel,
            modifier = Modifier.padding(top = 24.dp),
        )
    }
}

@Composable
fun IncomingCleanerSection(
    viewModel: GeneralSettingsViewModel = koinViewModel(),
    modifier: Modifier = Modifier,
) {
    // The section title gets its 16 dp from FormSection, the rows get theirs from RowItem: no
    // horizontal padding here, or the title would sit 32 dp in, unlike "Breaking news".
    FormSection(modifier = modifier, title = stringResource(R.string.settings_cleaner_title)) {
        RowItem {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextSwitch(
                    onCheckedChange = viewModel::updateCleanerEnabled,
                    checked = viewModel.cleanerEnabled,
                    title = stringResource(R.string.settings_cleaner_enabled)
                )
                TextSwitch(
                    onCheckedChange = viewModel::updateCleanerDefaultKeywords,
                    checked = viewModel.cleanerDefaultKeywords,
                    title = stringResource(R.string.settings_cleaner_default_keywords),
                    enabled = viewModel.cleanerEnabled
                )
                CleanerNumberField(
                    value = viewModel.cleanerMaxAgeDays,
                    onValueChange = viewModel::updateCleanerMaxAgeDays,
                    label = stringResource(R.string.settings_cleaner_max_age_days),
                    enabled = viewModel.cleanerEnabled
                )
                CleanerNumberField(
                    value = viewModel.cleanerMaxPerSync,
                    onValueChange = viewModel::updateCleanerMaxPerSync,
                    label = stringResource(R.string.settings_cleaner_max_per_sync),
                    enabled = viewModel.cleanerEnabled
                )
                CleanerNumberField(
                    value = viewModel.cleanerTitleMaxLength,
                    onValueChange = viewModel::updateCleanerTitleMaxLength,
                    label = stringResource(R.string.settings_cleaner_title_max_length),
                    enabled = viewModel.cleanerEnabled
                )
            }
        }
    }
}

@Composable
private fun CleanerNumberField(
    value: Int,
    onValueChange: (Int) -> Unit,
    label: String,
    enabled: Boolean,
) {
    var text by remember(value) { mutableStateOf(value.toString()) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            // No maxLines: a large font wraps the label instead of squeezing it next to the field.
            text = label,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
        )
        OutlinedTextField(
            value = text,
            onValueChange = { input ->
                text = input.filter { it.isDigit() }.take(4)
                text.toIntOrNull()?.let(onValueChange)
            },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .widthIn(min = 72.dp, max = 112.dp)
                .padding(vertical = 8.dp)
        )
    }
}

@Composable
private fun PreviewArticleRow(rowOptions: ArticleRowOptions) {
    val colors = ListItemDefaults.colors()
    val overlineColor = colors.overlineContentColor

    StyleProviders(options = rowOptions) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = MaterialTheme.shapes.medium,
                )
        ) {
        ArticleListItem(
            headlineContent = {
                Text(
                    text = PREVIEW_TITLE,
                    maxLines = if (rowOptions.shortenTitles) 3 else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold,
                )
            },
            overlineContent = {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 2.dp)
                ) {
                    if (rowOptions.showFeedName) {
                        Text(
                            text = PREVIEW_FEED_NAME,
                            color = overlineColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(16.dp))
                    }
                    Text(
                        text = PREVIEW_TIME,
                        color = overlineColor,
                        maxLines = 1,
                    )
                }
            },
            supportingContent = if (rowOptions.showSummary || rowOptions.imagePreview == ImagePreview.LARGE) {
                {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(vertical = 4.dp),
                    ) {
                        if (rowOptions.showSummary) {
                            Text(
                                text = PREVIEW_SUMMARY,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (rowOptions.imagePreview == ImagePreview.LARGE) {
                            PreviewImage(imagePreview = rowOptions.imagePreview)
                        }
                    }
                }
            } else {
                null
            },
            leadingContent = if (rowOptions.showIcon) {
                { FaviconBadge(url = null) }
            } else {
                null
            },
            trailingContent = if (rowOptions.imagePreview.showInline()) {
                { PreviewImage(imagePreview = rowOptions.imagePreview) }
            } else {
                null
            },
        )
        }
    }
}

@Composable
private fun PreviewImage(imagePreview: ImagePreview) {
    val sizeModifier = when (imagePreview) {
        ImagePreview.SMALL -> Modifier.size(56.dp)
        ImagePreview.MEDIUM -> Modifier.size(84.dp)
        else -> Modifier.fillMaxWidth().aspectRatio(3 / 2f)
    }

    val shape = MaterialTheme.shapes.small

    Box(
        contentAlignment = Alignment.Center,
        modifier = sizeModifier
            .monochromeBorder(shape)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Icon(
            painter = painterResource(R.drawable.icon_empty_list),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(
                when (imagePreview) {
                    ImagePreview.SMALL -> 48.dp
                    ImagePreview.MEDIUM -> 64.dp
                    else -> 80.dp
                }
            )
        )
    }
}

@Composable
private fun Modifier.monochromeBorder(shape: Shape): Modifier {
    val isMonochrome = LocalAppTheme.current.value == AppTheme.MONOCHROME

    return if (isMonochrome) {
        border(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline,
            shape = shape,
        )
    } else {
        this
    }
}

private const val PREVIEW_TITLE = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua"
private const val PREVIEW_FEED_NAME = "Lorem Ipsum"
private const val PREVIEW_TIME = "3h"
private const val PREVIEW_SUMMARY = "Sed do eiusmod tempor incididunt ut labore et dolore magna aliqua. Ut enim ad minim veniam."

@Preview
@Composable
private fun PreviewArticleRowPreview() {
    PreviewArticleRow(
        rowOptions = ArticleRowOptions(
            showIcon = true,
            showSummary = true,
            showFeedName = false,
            imagePreview = ImagePreview.default,
            fontScale = ArticleListFontScale.LARGE,
            shortenTitles = true,
            dim = false,
        )
    )
}
