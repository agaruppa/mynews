package com.jocmp.mercury.audit

import com.jocmp.mercury.ContentType
import com.jocmp.mercury.Mercury
import com.jocmp.mercury.ParseOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test

/**
 * Test-only audit tool: runs a list of feed article URLs through the same
 * mercuryparser path the app uses (see capy's MercuryParser.kt) and reports
 * whether the extracted text looks like the post or like page junk.
 *
 * Active only when the AUDIT_TSV environment variable points at a TSV with
 * columns `feed`, `title`, `url`. Without it the test body is empty.
 */
class FeedAuditTest {
    private val userAgent = "Mozilla/5.0 (Linux; Android 14)"

    private val junkMarkers =
        listOf(
            "Понравился пост",
            "читают эту тему",
            "Только зарегистрированные",
            "Читайте также",
            "Подписывайтесь",
            "Мы используем cookie",
            "Все комментарии",
            "Реклама",
        )

    private val client: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private data class Row(val feed: String, val title: String, val url: String, val index: Int)

    private data class Outcome(
        val index: Int,
        val line: String,
        val error: String?,
    )

    @Test
    fun `audits feed article pages with mercury parser`() {
        val tsvPath = System.getenv("AUDIT_TSV") ?: System.getProperty("AUDIT_TSV") ?: return

        val input = File(tsvPath)
        if (!input.isFile) return

        val rows = readRows(input)
        if (rows.isEmpty()) return

        val outDir = input.absoluteFile.parentFile
        val outFile = File(outDir, "audit.tsv")
        val errFile = File(outDir, "audit_errors.tsv")
        val dumpDir = System.getenv("AUDIT_DUMP")?.let { File(it).also { d -> d.mkdirs() } }

        val startedAt = System.currentTimeMillis()
        val semaphore = Semaphore(8)

        val outcomes =
            runBlocking {
                coroutineScope {
                    rows
                        .map { row ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit { auditOne(row, dumpDir) }
                            }
                        }.awaitAll()
                }
            }.sortedBy { it.index }

        outFile.writeText(buildString {
            append("feed\turl\thttp\tpage_visible_len\textracted_visible_len\tratio\tjunk_hits\tjunk_list\texcerpt\n")
            outcomes.forEach { append(it.line).append('\n') }
        })

        errFile.writeText(buildString {
            append("url\tstage\tdetail\n")
            outcomes.filter { it.error != null }.forEach { append(it.error).append('\n') }
        })

        val failed = outcomes.count { it.error != null }
        val elapsed = (System.currentTimeMillis() - startedAt) / 1000
        println("AUDIT: pages=${rows.size} ok=${rows.size - failed} failed=$failed elapsed=${elapsed}s")
        println("AUDIT: audit.tsv=${outFile.absolutePath}")
        println("AUDIT: audit_errors.tsv=${errFile.absolutePath}")
    }

    private fun readRows(input: File): List<Row> {
        val lines = input.readLines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()

        val header = lines.first().split('\t').map { it.trim().lowercase() }
        val feedIdx = header.indexOf("feed")
        val titleIdx = header.indexOf("title")
        val urlIdx = header.indexOf("url")
        if (feedIdx < 0 || urlIdx < 0) return emptyList()

        return lines
            .drop(1)
            .mapIndexedNotNull { index, line ->
                val cells = line.split('\t')
                val url = cells.getOrNull(urlIdx)?.trim().orEmpty()
                if (url.isEmpty()) {
                    null
                } else {
                    Row(
                        feed = cells.getOrNull(feedIdx)?.trim().orEmpty(),
                        title = if (titleIdx >= 0) cells.getOrNull(titleIdx)?.trim().orEmpty() else "",
                        url = url,
                        index = index,
                    )
                }
            }
    }

    private suspend fun auditOne(row: Row, dumpDir: File?): Outcome {
        var http = 0
        val html: String =
            try {
                withContext(Dispatchers.IO) { fetch(row.url) }.let {
                    http = it.first
                    it.second
                }
            } catch (e: Throwable) {
                return Outcome(
                    index = row.index,
                    line = baseLine(row, http = 0),
                    error = "${row.url}\tdownload\t${shortError(e)}",
                )
            }

        if (html.isEmpty()) {
            return Outcome(
                index = row.index,
                line = baseLine(row, http),
                error = "${row.url}\tdownload\thttp=$http empty body",
            )
        }

        val pageVisibleLen =
            try {
                Jsoup.parse(html, row.url).text().trim().length
            } catch (e: Throwable) {
                0
            }

        val content =
            try {
                val result =
                    Mercury.parse(
                        url = row.url,
                        options = ParseOptions(
                            html = html,
                            contentType = ContentType.HTML,
                        ),
                    )

                val body = result.content
                if (result.error || body.isNullOrBlank()) {
                    throw IllegalStateException(result.message ?: "empty content")
                }
                body
            } catch (e: Throwable) {
                return Outcome(
                    index = row.index,
                    line = baseLine(row, http, pageVisibleLen),
                    error = "${row.url}\tparse\t${shortError(e)}",
                )
            }

        val extracted = Jsoup.parse(content).text().trim()
        dumpDir?.let { d ->
            File(d, "p%03d.txt".format(row.index)).writeText(row.url + "\n" + extracted)
        }
        val extractedLen = extracted.length
        val ratio = if (pageVisibleLen > 0) extractedLen.toDouble() / pageVisibleLen else 0.0
        val hits = junkMarkers.filter { extracted.contains(it, ignoreCase = true) }
        val excerpt = extracted.replace(Regex("\\s+"), " ").trim().take(160)

        val line =
            listOf(
                row.feed,
                row.url,
                http.toString(),
                pageVisibleLen.toString(),
                extractedLen.toString(),
                String.format(java.util.Locale.US, "%.4f", ratio),
                hits.size.toString(),
                hits.joinToString(","),
                excerpt,
            ).joinToString("\t")

        return Outcome(index = row.index, line = line, error = null)
    }

    private fun baseLine(row: Row, http: Int, pageVisibleLen: Int = 0): String =
        listOf(
            row.feed,
            row.url,
            http.toString(),
            pageVisibleLen.toString(),
            "0",
            "0.0000",
            "0",
            "",
            "",
        ).joinToString("\t")

    private fun fetch(url: String): Pair<Int, String> {
        val request =
            Request
                .Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
                .build()

        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            return response.code to body
        }
    }

    private fun shortError(e: Throwable): String =
        (e::class.simpleName + ": " + (e.message ?: "")).replace(Regex("\\s+"), " ").take(200)
}
