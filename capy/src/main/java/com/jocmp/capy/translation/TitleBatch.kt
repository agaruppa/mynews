package com.jocmp.capy.translation

import org.jsoup.Jsoup

/**
 * 0.5.31: several list lines in one request to the engines that can carry more than one text per
 * call. The headline pass used to ask for every headline and every excerpt on its own — a hundred
 * and eight headlines were a hundred and eight round trips — while both the online engine and the
 * chat model already cut a request into segments: the title field is one segment, every text node
 * of the body is another, each answer goes back into the node it came from, and each one is cached
 * under the hash of its own text.
 *
 * A batch therefore uses exactly that shape: the first line travels in the title field and every
 * other line is one paragraph of the body. Nothing of the engines changes — the cache keys, the
 * budget accounting, the retries and the fuse are the ones a body already goes through — and a
 * batch of one line is byte for byte the request the pass has always sent.
 *
 * The answer is read back the same way: one paragraph per line, in order. A count that does not
 * match is no answer at all ([parts] returns `null`), and the caller asks for those lines one by
 * one instead of shifting an answer onto its neighbour.
 */
object TitleBatch {
    /**
     * The body of a batch request: one paragraph per line after the first. The text is escaped as
     * HTML so that a `&` or a `<` in a headline comes back as the character it was, and the hash the
     * engine caches the line by is the hash of the text itself — the same key the list looks its
     * translated headline up by.
     */
    fun html(lines: List<String>): String =
        lines.joinToString(separator = "") { line -> "<p>${escape(line)}</p>" }

    /**
     * The answers of a batch in the order they were sent, or `null` when the answer did not carry
     * exactly [expected] paragraphs — a different count means the engine or the text put a
     * paragraph where this build did not, and the lines are then asked for one by one.
     */
    fun parts(html: String, expected: Int): List<String>? {
        if (expected <= 0) return emptyList()

        val paragraphs = Jsoup.parseBodyFragment(html).body().select("p")

        if (paragraphs.size != expected) return null

        return paragraphs.map { paragraph -> paragraph.text() }
    }

    /** `&`, `<` and `>` are the three characters that would stop being text inside a paragraph. */
    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
