package com.capyreader.app.ui.settings.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.ui.articles.EditFolderDialog
import com.capyreader.app.ui.articles.RemoveFolderDialog
import com.capyreader.app.ui.components.localSnackbarDisplay
import com.jocmp.capy.Feed
import com.jocmp.capy.Folder
import org.koin.androidx.compose.koinViewModel

/**
 * Settings → Folders: every folder in the account, plus a per-feed checklist
 * for the selected folder. The row that opens this screen lives in the
 * Account panel (see `FoldersRow`).
 */
@Composable
fun FoldersSettingsScreen(viewModel: FoldersSettingsViewModel = koinViewModel()) {
    val folders by viewModel.folders.collectAsStateWithLifecycle(emptyList())
    val feeds by viewModel.feeds.collectAsStateWithLifecycle(emptyList())
    val showSnackbar = localSnackbarDisplay()

    val assigned = remember(folders) { viewModel.assignedFolderTitles(folders) }

    var selectedFolder by rememberSaveable { mutableStateOf("") }
    var isNewFolderOpen by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf("") }
    var deletingFolder by remember { mutableStateOf("") }

    val errorMessage = stringResource(R.string.folder_action_edit_error)

    val onResult = { result: Result<Unit> ->
        if (result.isFailure) {
            showSnackbar(errorMessage)
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        if (selectedFolder.isBlank()) {
            if (folders.isEmpty()) {
                item {
                    EmptyFoldersView(
                        onCreate = { isNewFolderOpen = true },
                    )
                }
            } else {
                items(folders, key = { it.title }) { folder ->
                    FolderSettingsRow(
                        folder = folder,
                        onOpen = { selectedFolder = folder.title },
                        onRename = { renamingFolder = folder.title },
                        onDelete = { deletingFolder = folder.title },
                    )
                }

                item {
                    NewFolderButton(onClick = { isNewFolderOpen = true })
                }
            }
        } else {
            item {
                FolderDetailHeader(
                    title = selectedFolder,
                    onBack = { selectedFolder = "" },
                )
            }

            if (feeds.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.folders_settings_no_feeds),
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            items(feeds, key = { it.id }) { feed ->
                val titles = assigned[feed.id].orEmpty()

                FeedFolderRow(
                    feed = feed,
                    isInFolder = titles.contains(selectedFolder),
                    onToggle = { checked ->
                        viewModel.setFeedFolder(
                            feed = feed,
                            assignedTitles = titles,
                            folderTitle = selectedFolder,
                            isInFolder = checked,
                            completion = onResult,
                        )
                    },
                )
            }
        }
    }

    if (isNewFolderOpen) {
        NewFolderDialog(
            feeds = feeds,
            onDismiss = { isNewFolderOpen = false },
            onSubmit = { title, selectedFeeds ->
                isNewFolderOpen = false

                viewModel.createFolder(
                    title = title,
                    selectedFeeds = selectedFeeds,
                    assigned = assigned,
                    completion = onResult,
                )
            },
        )
    }

    EditFolderDialog(
        folderTitle = renamingFolder,
        isOpen = renamingFolder.isNotBlank(),
        onDismiss = { renamingFolder = "" },
        completion = { result ->
            renamingFolder = ""
            onResult(result)
        },
    )

    if (deletingFolder.isNotBlank()) {
        RemoveFolderDialog(
            folderTitle = deletingFolder,
            onConfirm = {
                val title = deletingFolder
                deletingFolder = ""
                viewModel.removeFolder(title, completion = onResult)
            },
            onDismissRequest = { deletingFolder = "" },
        )
    }
}

@Composable
fun FoldersRow(onClick: () -> Unit) {
    ListItem(
        headlineContent = {
            Text(stringResource(R.string.settings_folders_title))
        },
        supportingContent = {
            Text(stringResource(R.string.settings_folders_subtitle))
        },
        trailingContent = {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
            )
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun FolderSettingsRow(
    folder: Folder,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }

    Box {
        ListItem(
            headlineContent = {
                Text(
                    text = folder.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Text(
                    pluralStringResource(
                        R.plurals.folders_settings_feed_count,
                        folder.feeds.size,
                        folder.feeds.size,
                    )
                )
            },
            trailingContent = {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.folder_actions_menu),
                    )
                }
            },
            modifier = Modifier.clickable(onClick = onOpen),
        )

        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.folder_action_edit)) },
                onClick = {
                    showMenu = false
                    onRename()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.folder_action_delete_title)) },
                onClick = {
                    showMenu = false
                    onDelete()
                },
            )
        }
    }
}

@Composable
private fun FolderDetailHeader(
    title: String,
    onBack: () -> Unit,
) {
    ListItem(
        headlineContent = {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                )
            }
        },
    )
}

@Composable
private fun FeedFolderRow(
    feed: Feed,
    isInFolder: Boolean,
    onToggle: (checked: Boolean) -> Unit,
) {
    ListItem(
        headlineContent = {
            Text(
                text = feed.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Text(
                text = feed.feedURL,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Checkbox(
                checked = isInFolder,
                onCheckedChange = onToggle,
            )
        },
        modifier = Modifier.clickable { onToggle(!isInFolder) },
    )
}

@Composable
private fun EmptyFoldersView(onCreate: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 32.dp),
    ) {
        Text(stringResource(R.string.folders_settings_empty))

        FilledTonalButton(onClick = onCreate) {
            Text(stringResource(R.string.folders_settings_create))
        }
    }
}

@Composable
private fun NewFolderButton(onClick: () -> Unit) {
    RowItem {
        FilledTonalButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.folders_settings_create))
        }
    }
}

@Composable
private fun NewFolderDialog(
    feeds: List<Feed>,
    onDismiss: () -> Unit,
    onSubmit: (title: String, feeds: List<Feed>) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var selectedFeedIDs by remember { mutableStateOf(emptySet<String>()) }

    val canSubmit = title.isNotBlank() && selectedFeedIDs.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_feed_new_folder_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.folder_name_title)) },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )

                Text(stringResource(R.string.folders_settings_pick_feeds))

                feeds.forEach { feed ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedFeedIDs = if (selectedFeedIDs.contains(feed.id)) {
                                    selectedFeedIDs - feed.id
                                } else {
                                    selectedFeedIDs + feed.id
                                }
                            },
                    ) {
                        Checkbox(
                            checked = selectedFeedIDs.contains(feed.id),
                            onCheckedChange = { checked ->
                                selectedFeedIDs = if (checked) {
                                    selectedFeedIDs + feed.id
                                } else {
                                    selectedFeedIDs - feed.id
                                }
                            },
                        )
                        Text(
                            text = feed.title,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (selectedFeedIDs.isEmpty()) {
                    Text(stringResource(R.string.folders_settings_needs_feed))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSubmit(title.trim(), feeds.filter { selectedFeedIDs.contains(it.id) })
                },
                enabled = canSubmit,
            ) {
                Text(stringResource(R.string.folders_settings_create))
            }
        },
    )
}
