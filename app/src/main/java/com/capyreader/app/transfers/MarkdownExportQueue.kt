package com.capyreader.app.transfers

import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.ui.articles.ArticleMarkdownProvider
import com.jocmp.capy.Account
import com.jocmp.capy.logging.CapyLog

/** What one batch did: how many files were written out of how many articles were queued. */
data class MarkdownExportOutcome(
    val written: Int,
    val total: Int,
    val missingFolder: Boolean = false,
    val permissionLost: Boolean = false,
)

/**
 * The queue behind "Save to folder" (M3): article ids live in the preferences, so a batch survives
 * leaving the screen and a revoked folder permission. A `SecurityException` resets the folder and
 * keeps the queue — the export resumes as soon as a folder is picked again.
 */
class MarkdownExportQueue(
    private val preferences: AppPreferences,
    private val account: Account,
    private val documents: ArticleMarkdownProvider,
    private val exporter: MarkdownExporter,
) {
    fun queuedIDs(): List<String> = preferences.markdownExportQueue.get().toList()

    fun enqueue(articleIDs: Collection<String>) {
        if (articleIDs.isEmpty()) {
            return
        }

        preferences.markdownExportQueue.set(preferences.markdownExportQueue.get() + articleIDs)
    }

    fun forgetFolder() {
        preferences.markdownExportTree.set("")
    }

    fun hasFolder(): Boolean = preferences.markdownExportTree.get().isNotBlank()

    suspend fun exportPending(treeUri: String = preferences.markdownExportTree.get()): MarkdownExportOutcome {
        val ids = queuedIDs()

        if (ids.isEmpty()) {
            return MarkdownExportOutcome(written = 0, total = 0)
        }

        if (treeUri.isBlank()) {
            return MarkdownExportOutcome(written = 0, total = ids.size, missingFolder = true)
        }

        val remaining = ids.toMutableList()
        var written = 0

        for (id in ids) {
            val article = account.findArticle(id)

            if (article == null) {
                // The article was deleted (retention, cleanup) while it waited: nothing to write.
                remaining.remove(id)
                continue
            }

            val result = exporter.export(documents.item(article), treeUri)

            if (result.isSuccess) {
                written += 1
                remaining.remove(id)
                continue
            }

            val error = result.exceptionOrNull()
            remaining.remove(id)

            if (error is SecurityException) {
                CapyLog.warn("markdown_export_permission", mapOf("error_type" to "SecurityException"))
                forgetFolder()
                remaining.addAll(ids.dropWhile { it != id }.drop(1))
                preferences.markdownExportQueue.set(remaining.toSet())

                return MarkdownExportOutcome(
                    written = written,
                    total = ids.size,
                    permissionLost = true,
                )
            }

            // One unreadable article must not stop the batch; it is dropped from the queue.
            CapyLog.warn("markdown_export_article", mapOf("error_type" to error?.let { it::class.simpleName }))
        }

        preferences.markdownExportQueue.set(remaining.toSet())

        return MarkdownExportOutcome(written = written, total = ids.size)
    }
}
