package com.jocmp.capy.translation

import java.text.BreakIterator
import java.util.Locale

/**
 * One chunker for every engine that has to send a long text in pieces: the cut lands on a sentence
 * boundary of [locale], never in the middle of a word when the text offers one, and no piece is
 * longer than [limit] characters.
 *
 * The pieces put back together are the text itself — every piece is a substring of the source, taken
 * in order — so an engine that joins its answers with the separators of its chunks never loses a
 * word and never glues two together.
 */
object SentenceChunker {
    /** The ceiling of one Google request: the unofficial endpoint refuses a longer `q`. */
    const val MAX_CHARS = 3_500

    /**
     * Cuts [text] into pieces of at most [limit] characters. A sentence that is longer than [limit]
     * on its own is cut at a space or, when there is no space, at the limit.
     */
    fun chunk(
        text: String,
        limit: Int = MAX_CHARS,
        locale: Locale = Locale.ROOT,
    ): List<String> {
        if (text.isEmpty() || limit <= 0 || text.length <= limit) {
            return listOf(text)
        }

        val iterator = BreakIterator.getSentenceInstance(locale)
        iterator.setText(text)

        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        var start = iterator.first()
        var end = iterator.next()

        while (end != BreakIterator.DONE) {
            val sentence = text.substring(start, end)

            when {
                sentence.length > limit -> {
                    if (current.isNotEmpty()) {
                        chunks += current.toString()
                        current.setLength(0)
                    }

                    chunks += splitLong(sentence = sentence, limit = limit)
                }

                current.length + sentence.length > limit -> {
                    chunks += current.toString()
                    current.setLength(0)
                    current.append(sentence)
                }

                else -> current.append(sentence)
            }

            start = end
            end = iterator.next()
        }

        if (current.isNotEmpty()) {
            chunks += current.toString()
        }

        return if (chunks.isEmpty()) listOf(text) else chunks
    }

    /** A sentence past the limit: cut at the last space of the window, else at the limit. */
    private fun splitLong(sentence: String, limit: Int): List<String> {
        val pieces = mutableListOf<String>()
        var start = 0

        while (start < sentence.length) {
            val end = minOf(start + limit, sentence.length)

            if (end == sentence.length) {
                pieces += sentence.substring(start)
                break
            }

            val window = sentence.substring(start, end)
            val space = window.lastIndexOf(' ')
            val cut = if (space > 0) start + space + 1 else end

            pieces += sentence.substring(start, cut)
            start = cut
        }

        return pieces
    }
}
