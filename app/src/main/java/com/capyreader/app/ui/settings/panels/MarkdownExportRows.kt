package com.capyreader.app.ui.settings.panels

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.transfers.MarkdownExportQueue
import com.capyreader.app.ui.articles.ArticleMarkdownProvider
import com.capyreader.app.ui.collectChangesWithCurrent
import com.capyreader.app.ui.articles.rememberMarkdownExportActions
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * M3 settings: the one folder Markdown files are written into, and the starred batch. The folder is
 * picked through SAF and its permission persisted, so saving works after a restart without asking.
 */
@Composable
fun MarkdownExportFolderRow(
    preferences: AppPreferences = koinInject(),
) {
    val context = LocalContext.current
    val tree by preferences.markdownExportTree.collectChangesWithCurrent()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            preferences.markdownExportTree.set(uri.toString())
        }
    }

    ListItem(
        modifier = Modifier.clickable { picker.launch(null) },
        headlineContent = { Text(stringResource(R.string.settings_markdown_folder_title)) },
        supportingContent = {
            Text(
                text = folderLabel(tree) ?: stringResource(R.string.settings_markdown_folder_unset),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = if (tree.isBlank()) {
            null
        } else {
            {
                TextButton(
                    onClick = {
                        runCatching {
                            context.contentResolver.releasePersistableUriPermission(
                                Uri.parse(tree),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                            )
                        }
                        preferences.markdownExportTree.set("")
                    }
                ) {
                    Text(stringResource(R.string.settings_markdown_folder_forget))
                }
            }
        },
    )
}

@Composable
fun MarkdownExportStarredRow(
    documents: ArticleMarkdownProvider = koinInject(),
    queue: MarkdownExportQueue = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val actions = rememberMarkdownExportActions(documents = documents, queue = queue)

    RowItem {
        Button(
            onClick = {
                scope.launch {
                    actions.saveBatch(documents.starredItems().map { it.articleID })
                }
            },
        ) {
            Text(stringResource(R.string.settings_markdown_export_starred))
        }
    }
}

/** `content://…/tree/primary%3ADownload%2FMyNews` reads as `Download/MyNews`. */
internal fun folderLabel(treeUri: String): String? {
    if (treeUri.isBlank()) {
        return null
    }

    return runCatching {
        val documentID = DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))
        documentID.substringAfter(':').ifBlank { documentID }
    }.getOrDefault(treeUri)
}
