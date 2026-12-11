package com.capyreader.app.translation

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.jocmp.capy.db.Database
import com.jocmp.capy.translation.SentenceChunker
import com.jocmp.capy.translation.TranslationError
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationSegment
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A clock a test moves: nothing sleeps, and every wait the engine asks for is written down.
 */
private class FakeTime {
    var now: Long = 1_000L
    val sleeps: MutableList<Long> = mutableListOf()

    val clock: () -> Long = { now }

    val sleep: suspend (Long) -> Unit = { millis ->
        sleeps += millis
        now += millis
    }
}

/**
 * The Google engine, checked where it can break without a network: the answer's shape, the pace of
 * the requests, the one retry after a refusal and the ten-minute fuse — all on a clock a test moves.
 */
@RunWith(RobolectricTestRunner::class)
class GoogleGtxTest {
    private lateinit var database: Database

    @Before
    fun setUp() {
        val application: Application = RuntimeEnvironment.getApplication()

        database = Database(
            AndroidSqliteDriver(
                schema = Database.Schema,
                context = application,
                name = "google-${UUID.randomUUID()}.db",
            )
        )
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `every piece of the first element joined is the translation`() {
        // The translated piece is element 0 of each entry; the source is element 1.
        val body = """[[["Привет ","Hello ",null,null,1],["мир","world",null,null,1]],null,"en"]"""

        assertEquals("Привет мир", parseGoogleTranslation(body))
    }

    @Test
    fun `an answer that carries no translation is no answer at all`() {
        assertNull(parseGoogleTranslation("[]"))
        assertNull(parseGoogleTranslation("[[]]"))
        assertNull(parseGoogleTranslation("""[[["","",null,null,1]]]"""))
        assertNull(parseGoogleTranslation("<html>not json</html>"))
        assertNull(parseGoogleTranslation(""))
    }

    @Test
    fun `a segment of one character or of numbers and punctuation is not sent`() {
        assertFalse(GoogleGtxEngine.isWorthSending("1"))
        assertFalse(GoogleGtxEngine.isWorthSending("12 — 15"))
        assertFalse(GoogleGtxEngine.isWorthSending("—"))
        assertTrue(GoogleGtxEngine.isWorthSending("Ok"))
        assertTrue(GoogleGtxEngine.isWorthSending("Hello world"))
    }

    @Test
    fun `requests are a quarter of a second apart and one at a time`() = runBlocking {
        val time = FakeTime()
        val throttle = GoogleThrottle(now = time.clock, sleep = time.sleep)
        val sentAt = mutableListOf<Long>()

        repeat(3) {
            throttle.run { sentAt += time.now }
        }

        assertEquals(3, sentAt.size)
        assertEquals(listOf(250L, 250L), time.sleeps)
        assertEquals(sentAt[0] + 250, sentAt[1])
        assertEquals(sentAt[1] + 250, sentAt[2])
    }

    @Test
    fun `the fuse stays open for ten minutes`() {
        val time = FakeTime()
        val breaker = GoogleBreaker(now = time.clock)

        assertFalse(breaker.isOpen())

        breaker.open()

        assertTrue(breaker.isOpen())

        time.now += 9 * 60 * 1_000L

        assertTrue(breaker.isOpen())

        time.now += 60 * 1_000L

        assertFalse(breaker.isOpen())
    }

    @Test
    fun `a refusal gets one retry three seconds later`() = runBlocking {
        val time = FakeTime()
        val calls = mutableListOf<String>()

        val engine = engine(
            time = time,
            answer = { query ->
                calls += query

                if (calls.size == 1) {
                    GoogleAnswer(code = 429)
                } else {
                    GoogleAnswer(code = 200, body = OK_BODY)
                }
            },
        )

        val result = engine.translate(request = request())

        assertEquals(2, calls.size)
        assertEquals(listOf(3_000L), time.sleeps)
        assertEquals(2, result.requests)
        assertNull(result.error)
        assertTrue(result.html.contains("Привет"))
    }

    @Test
    fun `the second refusal opens the fuse and no request goes out until it closes`() = runBlocking {
        val time = FakeTime()
        val calls = mutableListOf<String>()

        val engine = engine(
            time = time,
            answer = { query ->
                calls += query

                GoogleAnswer(code = 429)
            },
        )

        val first = engine.translate(request = request())

        assertEquals(TranslationError.NETWORK, first.error)
        assertEquals(2, calls.size)

        val second = engine.translate(request = request())

        assertEquals(TranslationError.NETWORK, second.error)
        // The fuse is open: not one request left the engine on the second pass.
        assertEquals(2, calls.size)
        assertEquals(0, second.requests)
    }

    @Test
    fun `neighbouring segments go out as one batch and come back in order`() = runBlocking {
        val time = FakeTime()
        val queries = mutableListOf<String>()

        val engine = engine(
            time = time,
            answer = { query ->
                queries += query

                GoogleAnswer(code = 200, body = googleBody(translateParts(query, separator = BATCH)))
            },
        )

        val result = engine.translate(request = request(html = THREE_PARAGRAPHS))

        // Three blocks, one request: the batch is what the engine sends, joined by the separator.
        assertEquals(1, queries.size)
        assertEquals("Hello${BATCH}World${BATCH}Again", queries.single())
        assertNull(result.error)
        assertEquals(3, result.total)
        assertEquals(3, result.translated)
        assertEquals(1, result.requests)

        // Every part landed in the block it came from, in the order of the article.
        assertInOrder(result.html, "П:Hello", "П:World", "П:Again")
    }

    @Test
    fun `a batch answered in another number of parts is translated one segment at a time`() = runBlocking {
        val time = FakeTime()
        val queries = mutableListOf<String>()

        val engine = engine(
            time = time,
            answer = { query ->
                queries += query

                // The answer glues the paragraphs back together: three segments went out, one
                // part came back, so the batch cannot be trusted and nothing is shifted.
                GoogleAnswer(code = 200, body = googleBody(translateParts(query, separator = " ")))
            },
        )

        val result = engine.translate(request = request(html = THREE_PARAGRAPHS))

        assertEquals(listOf("Hello${BATCH}World${BATCH}Again", "Hello", "World", "Again"), queries)
        assertNull(result.error)
        assertEquals(3, result.translated)
        assertEquals(4, result.requests)
        assertInOrder(result.html, "П:Hello", "П:World", "П:Again")
    }

    @Test
    fun `forty-five short segments go out as three batches of twenty, twenty and five`() {
        val segments = (0 until 45).map { index -> TranslationSegment(index = index, html = "Word $index") }

        val batches = googleBatches(segments)

        assertEquals(3, batches.size)
        assertEquals(listOf(20, 20, 5), batches.map { it.size })
        // Nothing is lost or reordered by the ceiling.
        assertEquals(segments, batches.flatten())
    }

    @Test
    fun `a batch of long segments still closes on the character ceiling before the segment one`() {
        // Two 1 200-character segments fit under 3 500, a third does not reach it: the ceiling of
        // characters closes the batch while it still holds two segments of the twenty allowed.
        val segments = (0 until 5).map { index ->
            TranslationSegment(index = index, html = "a".repeat(1_200))
        }

        val batches = googleBatches(segments)

        assertEquals(listOf(2, 2, 1), batches.map { it.size })
        assertTrue(batches.all { batch -> batch.sumOf { it.html.length } <= SentenceChunker.MAX_CHARS })
    }

    @Test
    fun `a segment longer than the character ceiling travels alone`() {
        val long = TranslationSegment(index = 1, html = "b".repeat(SentenceChunker.MAX_CHARS + 500))
        val segments = listOf(
            TranslationSegment(index = 0, html = "Hello"),
            long,
            TranslationSegment(index = 2, html = "Again"),
        )

        val batches = googleBatches(segments)

        assertEquals(listOf(listOf(segments[0]), listOf(long), listOf(segments[2])), batches)
    }

    @Test
    fun `a page of forty-five one-word blocks costs three requests, not forty-five`() = runBlocking {
        val time = FakeTime()
        val queries = mutableListOf<String>()

        val engine = engine(
            time = time,
            answer = { query ->
                queries += query

                GoogleAnswer(code = 200, body = googleBody(translateParts(query, separator = BATCH)))
            },
        )

        val html = (0 until 45).joinToString(separator = "") { index -> "<li>Word $index</li>" }

        val result = engine.translate(request = request(html = html))

        assertNull(result.error)
        assertEquals(45, result.total)
        assertEquals(45, result.translated)
        assertEquals(3, result.requests)
        assertEquals(3, queries.size)
    }

    @Test
    fun `the throttle lets the next request out while an answer is still in flight`() = runBlocking {
        val time = FakeTime()
        val throttle = GoogleThrottle(now = time.clock, sleep = time.sleep)

        val events = Channel<String>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()

        val first = launch(Dispatchers.Default) {
            throttle.run {
                events.send("first-in")
                release.await()
                events.send("first-out")
            }
        }

        assertEquals("first-in", withTimeout(WAIT_MILLIS) { events.receive() })

        val second = launch(Dispatchers.Default) {
            throttle.run { events.send("second-in") }
        }

        // The first call is still out and the second one still gets its slot. With the lock held
        // around the call this line never arrives, which is what the test is for.
        assertEquals("second-in", withTimeout(WAIT_MILLIS) { events.receive() })

        release.complete(Unit)

        first.join()
        second.join()
    }

    @Test
    fun `an open fuse is seen from another coroutine`() = runBlocking {
        val clock = AtomicLong(1_000L)
        val breaker = GoogleBreaker(now = { clock.get() })

        assertFalse(breaker.isOpen())

        // Opened on another thread, read on this one: the deadline has to be visible outside it.
        withContext(Dispatchers.Default) { breaker.open() }

        assertTrue(breaker.isOpen())
        assertTrue(withContext(Dispatchers.Default) { breaker.isOpen() })

        clock.addAndGet(9 * 60 * 1_000L)

        assertTrue(withContext(Dispatchers.Default) { breaker.isOpen() })

        withContext(Dispatchers.Default) { breaker.close() }

        assertFalse(breaker.isOpen())
    }

    @Test
    fun `one call to google gets its own ceiling, not the client's thirty seconds`() {
        val transport = OkHttpGoogleTransport(OkHttpClient())

        assertEquals(GoogleGtxEngine.REQUEST_TIMEOUT_MILLIS, transport.callTimeoutMillis)
        assertTrue(GoogleGtxEngine.REQUEST_TIMEOUT_MILLIS in 10_000L..15_000L)
    }

    private fun engine(
        time: FakeTime,
        answer: (String) -> GoogleAnswer,
    ): GoogleGtxEngine = GoogleGtxEngine(
        database = database,
        transport = GoogleTransport { query, _, _ -> answer(query) },
        throttle = GoogleThrottle(now = time.clock, sleep = time.sleep),
        breaker = GoogleBreaker(now = time.clock),
        retryDelay = time.sleep,
        now = { 1_700_000_000_000L },
    )

    private fun request(html: String = "<p>Hello world</p>") = TranslationRequest(
        articleID = "article-1",
        title = "",
        html = html,
        targetLanguage = "ru",
        detectedLanguage = "en",
    )

    /** What the endpoint would answer for a batch: every part translated, glued by [separator]. */
    private fun translateParts(query: String, separator: String): String =
        query.split(BATCH).joinToString(separator) { "П:$it" }

    /** The answer's own shape: `[[["<piece>",""]]],null,"en"]`, one piece, escaped. */
    private fun googleBody(piece: String): String {
        val escaped = piece
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")

        return "[[[\"$escaped\",\"\"]],null,\"en\"]"
    }

    private fun assertInOrder(haystack: String, vararg needles: String) {
        var from = 0

        needles.forEach { needle ->
            val at = haystack.indexOf(needle, from)

            assertTrue("$needle is missing or out of order in: $haystack", at >= 0)

            from = at + needle.length
        }
    }

    private companion object {
        const val OK_BODY = """[[["Привет ","Hello ",null,null,1],["мир","world",null,null,1]],null,"en"]"""

        const val BATCH = "\n\n"

        const val THREE_PARAGRAPHS = "<p>Hello</p><p>World</p><p>Again</p>"

        const val WAIT_MILLIS = 5_000L
    }
}
