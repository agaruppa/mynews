package com.capyreader.app.transfers

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/**
 * The Android half of [MarkdownFileWriter]: a document inside the SAF tree the user picked once.
 * The permission for that tree was persisted when it was chosen, so a later export works without
 * asking again — and throws `SecurityException` when the folder was removed or the grant revoked.
 */
class AndroidMarkdownFileWriter(private val context: Context) : MarkdownFileWriter {
    override fun write(treeUri: String, name: String, content: String): String {
        val tree = Uri.parse(treeUri)
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            tree,
            DocumentsContract.getTreeDocumentId(tree),
        )

        val target = findChild(parent, name)
            ?: DocumentsContract.createDocument(context.contentResolver, parent, MIME_TYPE, name)
            ?: throw IOException("Cannot create $name")

        val stream = context.contentResolver.openOutputStream(target, "wt")
            ?: throw IOException("Cannot open $name")

        stream.use { it.write(content.toByteArray()) }

        return target.toString()
    }

    /** Overwrite, never duplicate: an existing `slug.md` is written again instead of `slug-2.md`. */
    private fun findChild(parent: Uri, name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            parent,
            DocumentsContract.getDocumentId(parent),
        )

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )

        context.contentResolver.query(children, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val displayName = cursor.getString(1)

                if (displayName == name) {
                    return DocumentsContract.buildDocumentUriUsingTree(parent, cursor.getString(0))
                }
            }
        }

        return null
    }

    companion object {
        const val MIME_TYPE = "text/markdown"
    }
}
