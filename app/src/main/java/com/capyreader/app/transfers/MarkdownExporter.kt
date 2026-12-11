package com.capyreader.app.transfers

import com.jocmp.capy.articles.ArticleSlug
import com.jocmp.capy.articles.MarkdownDocument

/** One article waiting for the folder: its id is only the fallback for an empty title. */
data class MarkdownExportItem(
    val articleID: String,
    val document: MarkdownDocument,
)

/**
 * A single write into a SAF folder. Abstracted so the exporter itself stays on the JVM and can be
 * tested without Robolectric: the Android implementation owns `DocumentsContract` and the resolver.
 */
fun interface MarkdownFileWriter {
    /**
     * Writes [content] as [name] inside the folder at [treeUri] and returns the document URI.
     * A file with that name is overwritten, never duplicated. Throws what the provider throws,
     * `SecurityException` in particular when the permission is gone.
     */
    fun write(treeUri: String, name: String, content: String): String
}

/**
 * Markdown export of M3. Article text leaves the app as a file in a folder the user picked once
 * (SAF, the permission persists); the same document goes to the system share sheet as plain text.
 */
class MarkdownExporter(private val writer: MarkdownFileWriter) {
    fun export(item: MarkdownExportItem, treeUri: String): Result<String> {
        if (treeUri.isBlank()) {
            return Result.failure(MissingMarkdownFolderException())
        }

        return runCatching {
            writer.write(
                treeUri,
                ArticleSlug.fileName(item.document.title, item.articleID),
                item.document.render(),
            )
        }
    }

    /**
     * The batch: every item is attempted, the successes are counted. A `SecurityException` on the
     * first write aborts with failure — the caller then resets the folder and keeps the queue, so
     * the batch resumes once a folder is chosen again.
     */
    fun exportMany(items: List<MarkdownExportItem>, treeUri: String): Result<Int> {
        if (treeUri.isBlank()) {
            return Result.failure(MissingMarkdownFolderException())
        }

        var written = 0

        for (item in items) {
            try {
                export(item, treeUri).getOrThrow()
                written += 1
            } catch (e: SecurityException) {
                return Result.failure(e)
            } catch (e: Exception) {
                // One unreadable article must not stop the batch.
                continue
            }
        }

        return Result.success(written)
    }
}

/** The user has not picked a folder yet (or forgot it): nothing to write to. */
class MissingMarkdownFolderException : Exception("No Markdown folder selected")
