package com.capyreader.app.transfers

import com.jocmp.capy.articles.MarkdownDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class MarkdownExporterTest {
    private val writes = mutableListOf<Pair<String, String>>()
    private val files = linkedMapOf<String, String>()
    private var throwSecurity = false

    private val writer = MarkdownFileWriter { treeUri, name, content ->
        if (throwSecurity) {
            throw SecurityException("permission gone")
        }

        writes.add(name to treeUri)
        files[name] = content
        "content://tree/$name"
    }

    private val exporter = MarkdownExporter(writer)

    private fun item(title: String = "Roof test 2026", id: String = "abc12345-rest") =
        MarkdownExportItem(
            articleID = id,
            document = MarkdownDocument(
                title = title,
                url = "https://example.com/roof",
                author = "John Writer",
                publishedAt = ZonedDateTime.parse("2026-11-20T09:30:00-05:00"),
                feedTitle = "Roofing Weekly",
                labels = emptyList(),
                savedAt = ZonedDateTime.parse("2026-11-20T10:00:00-05:00"),
                lang = "ru",
                body = "Body",
            ),
        )

    @Test
    fun theFileIsNamedAfterTheTitle() {
        val result = exporter.export(item(), "content://tree/folder")

        assertTrue(result.isSuccess)
        assertEquals(listOf("roof-test-2026.md" to "content://tree/folder"), writes)
    }

    @Test
    fun savingTheSameArticleTwiceOverwritesTheFile() {
        exporter.export(item(), "content://tree/folder")
        exporter.export(item(), "content://tree/folder")

        assertEquals(1, files.size)
        assertEquals(2, writes.size)
    }

    @Test
    fun noFolderMeansFailureWithoutWriting() {
        val result = exporter.export(item(), "")

        assertTrue(result.isFailure)
        assertEquals(emptyList<Pair<String, String>>(), writes)
    }

    @Test
    fun aLostPermissionFailsTheBatchAndKeepsTheCallerInformed() {
        throwSecurity = true

        val result = exporter.exportMany(listOf(item(), item(title = "Second")), "content://tree/folder")

        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(emptyList<Pair<String, String>>(), writes)
    }

    @Test
    fun theBatchCountsEveryWrittenFile() {
        val result = exporter.exportMany(
            listOf(item(), item(title = "Second"), item(title = "Third")),
            "content://tree/folder",
        )

        assertEquals(3, result.getOrNull())
        assertEquals(3, files.size)
    }

    @Test
    fun anUntitledArticleFallsBackToItsID() {
        exporter.export(item(title = "  ", id = "12345678-90ab"), "content://tree/folder")

        assertEquals("article-12345678.md", writes.first().first)
    }
}
