package com.capyreader.app.common

import com.jocmp.capy.logging.Logging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * M13: the journal is a file, not logcat.
 *
 * Android 15+ does not let a process read its own logcat, so a ring file under
 * `filesDir/diag/capy.log` is what is left after a restart. One line per event:
 *
 * ```
 * 2026-11-22T10:41:03Z event=background_translation articles=5 failed=0 error=null
 * ```
 *
 * The same `event=… key=value` shape as [AndroidLogging], one space between fields and no padding,
 * so a line can be read by eye and by `grep`. `debug`/`warn`/`error` carry their level in front of
 * the event, and an error adds one `stack` line with the first [STACK_LIMIT] characters of the
 * trace with its line breaks folded to ` | `.
 *
 * The file is capped at [maxBytes] (1 MB): when the next line would cross the cap the file is moved
 * to `capy.log.1` and started again, so two files and at most 2 MB are kept. Writes go through one
 * `Dispatchers.IO` scope and a `synchronized` block, and a failing write is swallowed — a journal
 * must never take the app down.
 *
 * M13/0.5.7: when [externalDir] is given (`getExternalFilesDir(null)`), every line is appended to a
 * second copy under `Android/data/<package>/files/diag/capy.log` with the same cap and the same
 * rotation. The private file stays the truth and its write is tried first; the external copy is a
 * convenience for a plain `adb shell`, which cannot read `/data/data` on a release build, and every
 * failure of it is swallowed. Appending one line is cheaper than copying a 1 MB file, so the flash
 * sees two appends per line and nothing more.
 */
class FileLogging(
    filesDir: File,
    private val maxBytes: Long = MAX_BYTES,
    private val now: () -> Instant = { Instant.now() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    externalDir: File? = null,
) : Logging {
    private val directory = File(filesDir, DIRECTORY)
    private val logFile = File(directory, FILE_NAME)
    private val rotatedFile = File(directory, "$FILE_NAME.1")

    /** The readable copy, or `null` when the device has no external storage. */
    private val externalDirectory = externalDir?.let { File(it, DIRECTORY) }
    private val lock = Any()

    /** The live file, for the diagnostics panel and the tests. */
    val file: File
        get() = logFile

    override fun debug(event: String, data: Map<String, Any?>) {
        write(line(level = "debug", event = event, data = data))
    }

    override fun info(event: String, data: Map<String, Any?>) {
        write(line(level = null, event = event, data = data))
    }

    override fun warn(event: String, data: Map<String, String?>) {
        write(line(level = "warn", event = event, data = data))
    }

    override fun error(event: String, error: Throwable, data: Map<String, Any?>) {
        write(
            line(level = "error", event = event, data = data) + "\n" + stackLine(error)
        )
    }

    private fun write(text: String) {
        scope.launch { append(text) }
    }

    /**
     * The whole write path: create the directory, rotate at the cap, append one line. Runs on the
     * IO dispatcher through [write]; the tests call it directly so the file is there to read.
     */
    internal fun append(text: String) {
        val line = text + "\n"
        val incoming = text.toByteArray().size + 1L

        synchronized(lock) {
            try {
                if (!directory.exists()) {
                    directory.mkdirs()
                }

                if (logFile.length() > 0 && logFile.length() + incoming > maxBytes) {
                    rotate()
                }

                logFile.appendText(line)
            } catch (_: Throwable) {
                // A journal that throws is worse than a journal with a hole.
            }

            appendExternal(line = line, incoming = incoming)
        }
    }

    /**
     * The same line into `getExternalFilesDir(null)/diag/capy.log`, capped and rotated by the same
     * rules. Its own `try`/`catch`: a missing or full external volume costs the copy, never the line.
     */
    private fun appendExternal(line: String, incoming: Long) {
        val directory = externalDirectory ?: return
        val file = File(directory, FILE_NAME)
        val rotated = File(directory, "$FILE_NAME.1")

        try {
            if (!directory.exists()) {
                directory.mkdirs()
            }

            if (file.length() > 0 && file.length() + incoming > maxBytes) {
                rotate(file = file, rotated = rotated)
            }

            file.appendText(line)
        } catch (_: Throwable) {
            // The private journal already has the line; the readable copy is best effort.
        }
    }

    private fun rotate() = rotate(file = logFile, rotated = rotatedFile)

    private fun rotate(file: File, rotated: File) {
        if (rotated.exists()) {
            rotated.delete()
        }

        file.renameTo(rotated)

        // renameTo can fail (a permission or a full disk): the cap still has to hold, so the file
        // is dropped instead of growing past it.
        if (file.exists()) {
            file.delete()
        }
    }

    private fun line(level: String?, event: String, data: Map<String, *>): String {
        val stamp = TIMESTAMP.format(now())
        val body = serializeData(event = event, data = data)
        val head = level?.let { "$stamp $it $body" } ?: "$stamp $body"

        return head
    }

    private fun stackLine(error: Throwable): String {
        val trace = error.stackTraceToString()
            .replace("\r\n", " | ")
            .replace("\n", " | ")
            .take(STACK_LIMIT)

        return "${TIMESTAMP.format(now())} stack $trace"
    }

    private fun serializeData(event: String, data: Map<String, *>): String {
        val fields = data.map { (key, value) -> "$key=$value" }.joinToString(" ")

        return if (fields.isEmpty()) "event=$event" else "event=$event $fields"
    }

    companion object {
        const val DIRECTORY = "diag"
        const val FILE_NAME = "capy.log"

        /** The cap on one file; the rotated copy is bounded by it too, so 2 MB in total. */
        const val MAX_BYTES = 1L * 1024L * 1024L

        private const val STACK_LIMIT = 2000

        private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter
            .ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneOffset.UTC)
    }
}
