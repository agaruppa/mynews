package com.capyreader.app.ui.articles

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.capyreader.app.R
import com.capyreader.app.common.shareArticleMarkdown
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.transfers.MarkdownExportQueue
import com.capyreader.app.transfers.MarkdownExportWorker
import com.jocmp.capy.Article
import com.jocmp.capy.articles.MarkdownDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * The two M3 actions of the article screen: share the article as Markdown and save it as a file in
 * the folder picked once (SAF). The folder permission is persisted where it is chosen, so it
 * survives a restart; when the folder is missing or was revoked the user is asked for one and the
 * queue keeps the article until the folder is back.
 */
@Stable
class MarkdownExportActions internal constructor(
    private val scope: CoroutineScope,
    private val documents: ArticleMarkdownProvider,
    private val queue: MarkdownExportQueue,
    private val shareDocument: (MarkdownDocument) -> Unit,
    private val startWorker: () -> Unit,
    private val missingFolder: MutableState<Boolean>,
) {
    fun share(article: Article) {
        scope.launch {
            shareDocument(documents.document(article))
        }
    }

    fun save(article: Article) {
        queue.enqueue(listOf(article.id))

        if (!queue.hasFolder()) {
            missingFolder.value = true
            return
        }

        startWorker()
    }

    /** The starred batch goes through the same queue; the worker writes every file. */
    fun saveBatch(articleIDs: Collection<String>) {
        queue.enqueue(articleIDs)

        if (!queue.hasFolder()) {
            missingFolder.value = true
            return
        }

        startWorker()
    }
}

@Composable
fun rememberMarkdownExportActions(
    documents: ArticleMarkdownProvider = koinInject(),
    queue: MarkdownExportQueue = koinInject(),
    preferences: AppPreferences = koinInject(),
): MarkdownExportActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val missingFolder = remember { mutableStateOf(false) }

    val actions = remember(documents, queue, scope, context) {
        MarkdownExportActions(
            scope = scope,
            documents = documents,
            queue = queue,
            shareDocument = { document -> context.shareArticleMarkdown(document) },
            startWorker = { MarkdownExportWorker.performAsync(context) },
            missingFolder = missingFolder,
        )
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            context.persistFolderPermission(uri, preferences)
        }
    }

    if (missingFolder.value) {
        AlertDialog(
            onDismissRequest = { missingFolder.value = false },
            title = { Text(stringResource(R.string.markdown_folder_missing_title)) },
            text = { Text(stringResource(R.string.markdown_folder_missing_message)) },
            dismissButton = {
                TextButton(onClick = { missingFolder.value = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        missingFolder.value = false
                        picker.launch(null)
                    }
                ) {
                    Text(stringResource(R.string.markdown_folder_choose))
                }
            },
        )
    }

    return actions
}

/**
 * Takes the persistable grant and starts the worker, so a queued export resumes right after the
 * folder is chosen — for a single article and for the starred batch alike.
 */
internal fun Context.persistFolderPermission(
    uri: Uri,
    preferences: AppPreferences,
) {
    runCatching {
        contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    preferences.markdownExportTree.set(uri.toString())
    MarkdownExportWorker.performAsync(this)
}
