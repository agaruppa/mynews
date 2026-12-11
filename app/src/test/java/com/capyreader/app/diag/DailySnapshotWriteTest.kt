package com.capyreader.app.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/**
 * 0.5.7: the snapshot is written twice — `filesDir/diag` and `getExternalFilesDir(null)/diag` —
 * through one [DailySnapshotWorker.writeTo] call per directory. These tests drive that call with
 * two plain JVM directories, the way the worker drives it on a device.
 */
class DailySnapshotWriteTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val date = LocalDate.of(2026, 11, 22)
    private val text = "{\n  \"takenAt\": \"2026-11-22T10:41:03Z\"\n}"

    @Test
    fun `writes the dated file and latest into the private directory and the readable one`() {
        val privateDir = File(folder.root, "files/diag")
        val externalDir = File(folder.root, "Android/data/com.agaruppa.mynews/files/diag")

        DailySnapshotWorker.writeTo(privateDir, text, date)
        DailySnapshotWorker.writeTo(externalDir, text, date)

        listOf(privateDir, externalDir).forEach { directory ->
            assertEquals(
                text,
                File(directory, "snapshot-20261122.json").readText(),
            )
            assertEquals(
                text,
                File(directory, DailySnapshotWorker.LATEST_FILE_NAME).readText(),
            )
        }
    }

    @Test
    fun `creates a directory that is not there yet`() {
        val directory = File(folder.root, "external/diag")

        assertFalse(directory.exists())

        DailySnapshotWorker.writeTo(directory, text, date)

        assertTrue(directory.isDirectory)
        assertTrue(File(directory, DailySnapshotWorker.LATEST_FILE_NAME).isFile)
    }

    @Test
    fun `a directory that cannot be written neither throws nor stops the other one`() {
        val blocked = File(folder.root, "blocked")
        blocked.createNewFile()

        val unwritable = File(blocked, "diag")
        val healthy = File(folder.root, "healthy/diag")

        DailySnapshotWorker.writeTo(unwritable, text, date)
        DailySnapshotWorker.writeTo(healthy, text, date)

        assertFalse(unwritable.isDirectory)
        assertEquals(text, File(healthy, "snapshot-20261122.json").readText())
        assertEquals(text, File(healthy, DailySnapshotWorker.LATEST_FILE_NAME).readText())
    }
}
