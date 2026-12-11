package com.capyreader.app.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class FileLoggingTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `writes one line in the documented format`() {
        val logging = logging()

        logging.info(
            "background_translation",
            mapOf("articles" to 5, "failed" to 0, "error" to null)
        )

        assertEquals(
            "2026-11-22T10:41:03Z event=background_translation articles=5 failed=0 error=null\n",
            logFile().readText()
        )
    }

    @Test
    fun `creates the diag directory on the first line`() {
        val diag = File(folder.root, FileLogging.DIRECTORY)

        assertFalse(diag.exists())

        logging().info("app_start", mapOf("version" to "0.5.6"))

        assertTrue(diag.isDirectory)
        assertTrue(logFile().isFile)
    }

    @Test
    fun `keeps the level in front of the event and adds one stack line for an error`() {
        val logging = logging()

        logging.warn("mlkit_translation", mapOf("stage" to "translate"))
        logging.error(
            "refresh_feeds_worker",
            IllegalStateException("boom\non two lines"),
            mapOf("attempt" to 1)
        )

        val lines = logFile().readLines()

        assertEquals("2026-11-22T10:41:03Z warn event=mlkit_translation stage=translate", lines[0])
        assertEquals("2026-11-22T10:41:03Z error event=refresh_feeds_worker attempt=1", lines[1])
        assertTrue(lines[2].startsWith("2026-11-22T10:41:03Z stack "))
        assertTrue(lines[2].contains("java.lang.IllegalStateException: boom | on two lines"))
        assertEquals(3, lines.size)
    }

    @Test
    fun `cuts the stack at 2000 characters`() {
        val logging = logging(maxBytes = 1_000_000L)

        logging.error("long", Throwable("x".repeat(10_000)))

        val stack = logFile().readLines().last()
        val payload = stack.substringAfter("Z stack ")

        assertTrue(payload.length <= 2000)
        assertTrue(payload.length > 1000)
    }

    @Test
    fun `rotates to capy dot log dot 1 when the cap is reached`() {
        val logging = logging(maxBytes = 100L)

        logging.info("first", mapOf("payload" to "a".repeat(40)))
        logging.info("second", mapOf("payload" to "b".repeat(40)))
        logging.info("third", mapOf("payload" to "c".repeat(40)))

        val diag = File(folder.root, FileLogging.DIRECTORY)
        val rotated = File(diag, "${FileLogging.FILE_NAME}.1")

        assertTrue(rotated.isFile)
        assertTrue(rotated.readText().contains("event=second"))
        assertEquals(1, logFile().readLines().size)
        assertTrue(logFile().readText().contains("event=third"))
        assertTrue(rotated.length() <= 100L)
        assertTrue(logFile().length() <= 100L)
    }

    @Test
    fun `does not throw when the journal cannot be written`() {
        val blocker = File(folder.root, FileLogging.DIRECTORY)
        blocker.createNewFile()

        logging().info("app_start", mapOf("version" to "0.5.6"))
        // The directory path is a plain file, so every write fails — and nothing escapes.
    }

    @Test
    fun `appends every line to the readable copy as well`() {
        val external = File(folder.root, "external")
        val logging = logging(externalDir = external)

        logging.info("app_start", mapOf("version" to "0.5.7"))
        logging.warn("mlkit_translation", mapOf("stage" to "translate"))

        val externalLog = File(File(external, FileLogging.DIRECTORY), FileLogging.FILE_NAME)

        assertEquals(
            listOf(
                "2026-11-22T10:41:03Z event=app_start version=0.5.7",
                "2026-11-22T10:41:03Z warn event=mlkit_translation stage=translate",
            ),
            externalLog.readLines(),
        )
        assertEquals(logFile().readText(), externalLog.readText())
    }

    @Test
    fun `caps and rotates the readable copy by the same rules`() {
        val external = File(folder.root, "external")
        val logging = logging(maxBytes = 100L, externalDir = external)

        logging.info("first", mapOf("payload" to "a".repeat(40)))
        logging.info("second", mapOf("payload" to "b".repeat(40)))
        logging.info("third", mapOf("payload" to "c".repeat(40)))

        val diag = File(external, FileLogging.DIRECTORY)
        val rotated = File(diag, "${FileLogging.FILE_NAME}.1")
        val live = File(diag, FileLogging.FILE_NAME)

        assertTrue(rotated.readText().contains("event=second"))
        assertTrue(live.readText().contains("event=third"))
        assertEquals(1, live.readLines().size)
        assertTrue(rotated.length() <= 100L)
        assertTrue(live.length() <= 100L)
    }

    @Test
    fun `keeps the private journal when there is no external directory`() {
        val logging = logging(externalDir = null)

        logging.info("app_start", mapOf("version" to "0.5.7"))

        assertEquals(
            "2026-11-22T10:41:03Z event=app_start version=0.5.7\n",
            logFile().readText(),
        )
    }

    /**
     * The cap the block's journal is read under: one megabyte per file, and the rotated copy is
     * dropped when the next overflow would add a third file.
     */
    @Test
    fun `keeps one megabyte per file by default`() {
        assertEquals(1024L * 1024L, FileLogging.MAX_BYTES)

        val logging = logging()
        val payload = "x".repeat(1_000)

        repeat(1_100) { index ->
            logging.info("line", mapOf("n" to index, "payload" to payload))
        }

        val diag = File(folder.root, FileLogging.DIRECTORY)
        val rotated = File(diag, "${FileLogging.FILE_NAME}.1")

        assertTrue(logFile().length() <= FileLogging.MAX_BYTES)
        assertTrue(rotated.length() <= FileLogging.MAX_BYTES)
        assertTrue(logFile().readText().contains("n=1099"))
        assertTrue(rotated.readText().contains("event=line"))
    }

    private fun logging(
        maxBytes: Long = FileLogging.MAX_BYTES,
        externalDir: File? = null,
    ) = FileLogging(
        filesDir = folder.root,
        maxBytes = maxBytes,
        now = { Instant.parse("2026-11-22T10:41:03Z") },
        scope = CoroutineScope(Dispatchers.Unconfined),
        externalDir = externalDir,
    )

    private fun logFile() = File(File(folder.root, FileLogging.DIRECTORY), FileLogging.FILE_NAME)
}
