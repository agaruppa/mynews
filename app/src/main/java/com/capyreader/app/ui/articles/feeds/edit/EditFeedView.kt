package com.capyreader.app.ui.articles.feeds.edit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import com.capyreader.app.ui.components.DialogHorizontalDivider
import com.capyreader.app.ui.components.FormSection
import com.capyreader.app.ui.fixtures.FeedSample
import com.capyreader.app.ui.theme.CapyTheme
import com.jocmp.capy.EditFeedFormEntry
import com.jocmp.capy.Feed
import com.jocmp.capy.FeedPriority
import com.jocmp.capy.Folder
import com.jocmp.capy.MaxDailyQuota
import com.jocmp.capy.QuotaPresets
import com.jocmp.capy.parseQuota

@Composable
fun EditFeedView(
    feed: Feed,
    folders: List<Folder>,
    showMultiselect: Boolean,
    onSubmit: (feed: EditFeedFormEntry) -> Unit,
    onCancel: () -> Unit
) {
    val priority = feed.priority

    val feedFolderTitles = folders
        .filter { folder -> folder.feeds.any { it.id == feed.id } }
        .map { it.title }

    fun defaultFolder(): String {
        return if (showMultiselect) {
            return ""
        } else {
            feed.folderName
        }
    }

    val scrollState = rememberScrollState()
    val (name, setName) = remember { mutableStateOf(feed.title) }
    val (dailyQuota, setDailyQuota) = remember { mutableStateOf(feed.dailyQuota) }
    val (showQuotaDialog, setShowQuotaDialog) = remember { mutableStateOf(false) }
    val (selectedFolder, setSelectedFolder) = remember { mutableStateOf(defaultFolder()) }
    val switchFolders = remember(folders) {
        folders
            .map { it.title to feedFolderTitles.contains(it.title) }
            .toMutableStateMap()
    }

    fun submitFeed() {
        val folderNames = if (showMultiselect) {
            val existingFolderNames = switchFolders.filter { it.value }.keys

            collectFolders(existingFolderNames, selectedFolder)
        } else {
            listOf(selectedFolder)
        }

        onSubmit(
            EditFeedFormEntry(
                feedID = feed.id,
                title = name,
                folderTitles = folderNames,
                dailyQuota = dailyQuota.takeIf { it != feed.dailyQuota },
            )
        )
    }

    Column {
        Column(
            Modifier
                .weight(0.1f, fill = false)
                .heightIn(max = 500.dp)
                .verticalScroll(scrollState)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .padding(vertical = 16.dp)
            ) {
                Column {
                    EditFeedURLDisplay(url = feed.feedURL)
                    if (priority != null) {
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = CardDefaults.cardColors().containerColor),
                            headlineContent = {
                                Text(stringResource(R.string.freshrss_visibility))
                            },
                            supportingContent = {
                                Text(stringResource(priority.translationKey))
                            },
                        )
                    }
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = CardDefaults.cardColors().containerColor),
                        headlineContent = {
                            Text(stringResource(R.string.edit_feed_quota_title))
                        },
                        supportingContent = {
                            Text(
                                if (dailyQuota == 0) {
                                    stringResource(R.string.edit_feed_quota_unlimited)
                                } else {
                                    stringResource(R.string.edit_feed_quota_value, dailyQuota)
                                }
                            )
                        },
                        modifier = Modifier.clickable { setShowQuotaDialog(true) },
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = setName,
                    placeholder = { Text(feed.title) },
                    label = {
                        Text(stringResource(id = R.string.add_feed_name_title))
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )
            }

            if (showMultiselect) {
                FormSection(
                    modifier = Modifier.padding(bottom = 16.dp),
                    title = stringResource(R.string.edit_feed_folders_section)
                ) {
                    FolderMultiselect(
                        folders,
                        onUpdateNewFolder = setSelectedFolder,
                        newFolder = selectedFolder,
                        switchFolders = switchFolders,
                        onAddFolder = {
                            if (selectedFolder.isNotBlank()) {
                                switchFolders[selectedFolder] = true
                                setSelectedFolder("")
                            }
                        }
                    )
                }
            } else {
                FormSection(
                    modifier = Modifier.padding(bottom = 16.dp),
                    title = stringResource(R.string.edit_feed_folders_section)
                ) {
                    FolderRadioSelect(
                        folders = folders,
                        selectedFolder = selectedFolder,
                        onSelectFolder = setSelectedFolder,
                    )
                }
            }
        }
    }

    DialogHorizontalDivider()
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp, alignment = Alignment.End),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        TextButton(onClick = onCancel) {
            Text(stringResource(R.string.feed_form_cancel))
        }
        TextButton(onClick = { submitFeed() }) {
            Text(stringResource(R.string.edit_feed_submit))
        }
    }

    if (showQuotaDialog) {
        QuotaDialog(
            selected = dailyQuota,
            onSave = {
                setDailyQuota(it)
                setShowQuotaDialog(false)
            },
            onDismiss = { setShowQuotaDialog(false) },
        )
    }
}

@Composable
private fun QuotaDialog(
    selected: Int,
    onSave: (quota: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(selected) { mutableStateOf(selected.toString()) }
    val parsed = parseQuota(text)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_feed_quota_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        text = input.filter { it.isDigit() }.take(MAX_QUOTA_DIGITS)
                    },
                    label = { Text(stringResource(R.string.edit_feed_quota_input_label)) },
                    supportingText = { Text(stringResource(R.string.edit_feed_quota_zero_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuotaPresets.forEach { preset ->
                        // A shortcut only fills the field: the owner can still correct it.
                        FilterChip(
                            selected = parsed == preset,
                            onClick = { text = preset.toString() },
                            label = { Text(preset.toString()) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsed?.let(onSave) },
                enabled = parsed != null,
            ) {
                Text(stringResource(R.string.edit_feed_quota_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.feed_form_cancel))
            }
        },
    )
}

@Composable
private fun FolderRadioSelect(
    folders: List<Folder>,
    selectedFolder: String,
    onSelectFolder: (String) -> Unit,
) {
    val (newFolderText, setNewFolderText) = remember { mutableStateOf("") }
    val (isFocused, setFocused) = remember { mutableStateOf(false) }
    val previousFolder = remember { mutableStateOf(selectedFolder) }
    val focusManager = LocalFocusManager.current

    Column {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = newFolderText,
                onValueChange = { value ->
                    setNewFolderText(value)
                    if (value.isNotBlank()) {
                        onSelectFolder(value)
                    } else {
                        onSelectFolder(previousFolder.value)
                    }
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.filters_add_keyword)
                    )
                },
                label = { Text(stringResource(id = R.string.add_feed_new_folder_title)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp)
                    .fillMaxWidth()
                    .onFocusChanged { state ->
                        if (state.isFocused && !isFocused) {
                            previousFolder.value = selectedFolder
                        }
                        setFocused(state.isFocused)
                    }
            )
        }

        folders.forEach { folder ->
            RadioRow(
                title = folder.title,
                selected = !isFocused && selectedFolder == folder.title,
                onClick = {
                    focusManager.clearFocus()
                    setNewFolderText("")
                    previousFolder.value = folder.title
                    onSelectFolder(folder.title)
                }
            )
        }
    }
}

@Composable
private fun FolderMultiselect(
    folders: List<Folder>,
    onUpdateNewFolder: (title: String) -> Unit,
    newFolder: String,
    onAddFolder: () -> Unit,
    switchFolders: MutableMap<String, Boolean>,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = newFolder,
            onValueChange = onUpdateNewFolder,
            label = { Text(stringResource(id = R.string.add_feed_new_folder_title)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = { onAddFolder() }
            ),
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp)
                .fillMaxWidth()
        )
        IconButton(
            modifier = Modifier.padding(top = 8.dp, end = 8.dp),
            onClick = {
                onAddFolder()
            }
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.filters_add_keyword)
            )
        }
    }
    Column {
        val addedFolders =
            switchFolders
                .filter { switch -> folders.find { it.title == switch.key } == null }
                .map { it.key }

        addedFolders.forEach { title ->
            val checked = switchFolders.getOrDefault(title, false)

            CheckboxRow(title, checked = checked) { value ->
                switchFolders[title] = value
            }
        }

        folders.forEach { folder ->
            val checked = switchFolders.getOrDefault(folder.title, false)

            CheckboxRow(folder.title, checked = checked) { value ->
                switchFolders[folder.title] = value
            }
        }
    }
}

@Composable
private fun RadioRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            modifier = Modifier.padding(start = 8.dp)
        )
        Text(
            text = title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 16.dp)
        )
    }
}

@Composable
private fun CheckboxRow(title: String, checked: Boolean, onCheck: (value: Boolean) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                onCheck(!checked)
            }
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = { onCheck(it) },
            modifier = Modifier.padding(start = 8.dp)
        )
        Text(
            text = title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 16.dp)
        )
    }
}

private fun collectFolders(
    existingFolders: Set<String>,
    addedFolder: String,
): List<String> {
    val folderNames = existingFolders.toMutableList()

    if (addedFolder.isNotBlank()) {
        folderNames.add(addedFolder)
    }

    return folderNames
}

@Preview
@Composable
fun EditFeedViewPreview() {
    val folders = listOf(
        "Tech",
        "Really Long Title With Some Spaces Between Words",
        "ReallyLongTitleWithoutAnyBreaksInTheWords",
        "News",
    ).map {
        Folder(it)
    }

    CapyTheme {
        Card(Modifier.height(600.dp)) {
            EditFeedView(
                feed = FeedSample().values.first().copy(priority = FeedPriority.CATEGORY),
                folders = folders,
                showMultiselect = true,
                onSubmit = {},
                onCancel = {}
            )
        }
    }
}

@Preview
@Composable
fun EditFeedViewPreview_SingleSelect() {
    val folders = listOf(
        "Tech",
        "Really Long Title With Some Spaces Between Words",
        "ReallyLongTitleWithoutAnyBreaksInTheWords",
        "News",
    ).map {
        Folder(it)
    }

    CapyTheme {
        Card(Modifier.height(600.dp)) {
            EditFeedView(
                feed = FeedSample().values.first(),
                folders = folders,
                showMultiselect = false,
                onSubmit = {},
                onCancel = {}
            )
        }
    }
}

private val FeedPriority.translationKey: Int
    get() = when (this) {
        FeedPriority.MAIN_STREAM -> R.string.freshrss_visibility_option_main
        FeedPriority.IMPORTANT -> R.string.freshrss_visibility_option_important
        FeedPriority.CATEGORY -> R.string.freshrss_visibility_option_folder
        FeedPriority.FEED -> R.string.freshrss_visibility_option_feed
    }

/**
 * The quota field accepts any number from 0 to [MaxDailyQuota]; three digits is its whole width.
 */
private const val MAX_QUOTA_DIGITS = 3
