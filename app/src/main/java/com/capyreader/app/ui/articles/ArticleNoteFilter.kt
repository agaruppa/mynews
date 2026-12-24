package com.capyreader.app.ui.articles

import com.jocmp.capy.Article

/**
 * The notes the article list may hide: a note with no text at all (a picture, a video, a bare
 * link, a caption) and a note shorter than the picked length.
 *
 * Both switches start off — nothing is forced on the owner. The switches in the settings panel and
 * the "hide notes like this" row of the article menu write to the same store ([NoteFilterStore]),
 * so they can never disagree.
 */
enum class ShortNoteThreshold(val length: Int) {
    TWO_HUNDRED(200),
    FOUR_HUNDRED(400),
    EIGHT_HUNDRED(800);

    companion object {
        val default = TWO_HUNDRED

        fun fromLength(length: Int): ShortNoteThreshold =
            entries.firstOrNull { it.length == length } ?: default
    }
}

data class NoteFilterSettings(
    val hideWithoutText: Boolean = false,
    val hideShort: Boolean = false,
    val threshold: ShortNoteThreshold = ShortNoteThreshold.default,
) {
    val isOn: Boolean
        get() = hideWithoutText || hideShort

    /** The shortest offered length that does hide a note of [length] characters. */
    fun thresholdHiding(length: Int): ShortNoteThreshold? =
        ShortNoteThreshold.entries.firstOrNull { length < it.length }

    fun hides(article: Article): Boolean = hides(length = article.noteTextLength())

    fun hides(length: Int): Boolean {
        if (hideWithoutText && length == 0) return true

        if (hideShort && length < threshold.length) return true

        return false
    }

    companion object {
        val default = NoteFilterSettings()
    }
}

/** The one place the two switches and the picked length are kept. */
interface NoteFilterStore {
    fun read(): NoteFilterSettings

    fun write(settings: NoteFilterSettings)
}

/**
 * The plain text of a note: markup, pictures, videos, links and photo captions are dropped before
 * anything is counted, so a note made of a picture and a bare URL counts as empty.
 */
object NoteText {
    private val comments = Regex("(?s)<!--.*?-->")

    private val scriptOrStyle = Regex("(?is)<(script|style|noscript)\\b[^>]*>.*?</(script|style|noscript)>")

    private val captions = Regex("(?is)<figcaption\\b[^>]*>.*?</figcaption>")

    private val media = Regex(
        "(?is)<(video|audio|iframe|svg|picture|object|embed|canvas)\\b[^>]*>.*?" +
            "</(video|audio|iframe|svg|picture|object|embed|canvas)>"
    )

    private val mediaTags = Regex("(?is)<(video|audio|iframe|svg|picture|embed|source|track)\\b[^>]*/?>")

    private val images = Regex("(?is)<img\\b[^>]*>")

    private val lineBreaks = Regex("(?i)<br\\s*/?>")

    private val blockEnds = Regex("(?i)</(p|div|li|h[1-6]|blockquote|tr|td|section|article)>")

    private val tags = Regex("(?s)<[^>]*>")

    private val links = Regex("(?i)\\b(https?://\\S+|ftp://\\S+|www\\.\\S+)")

    private val entities = Regex("&(nbsp|amp|lt|gt|quot|apos|#\\d{1,6}|#[xX][0-9a-fA-F]{1,5});")

    private val whitespace = Regex("[\\s\\u00a0\\u200b]+")

    fun plainText(html: String?): String {
        if (html.isNullOrBlank()) return ""

        var text = html

        text = comments.replace(text, " ")
        text = scriptOrStyle.replace(text, " ")
        text = captions.replace(text, " ")
        text = media.replace(text, " ")
        text = mediaTags.replace(text, " ")
        text = images.replace(text, " ")
        text = lineBreaks.replace(text, " ")
        text = blockEnds.replace(text, " ")
        text = tags.replace(text, " ")
        text = links.replace(text, " ")
        text = entities.replace(text) { decode(it.value) }

        return whitespace.replace(text, " ").trim()
    }

    /**
     * Counted only when the text says something: punctuation, spaces or a lone caption are not a
     * note, so they count as zero characters.
     */
    fun length(html: String?): Int {
        val text = plainText(html)

        return if (text.any { it.isLetterOrDigit() }) text.length else 0
    }

    private fun decode(entity: String): String = when (entity.lowercase()) {
        "&nbsp;" -> " "
        "&amp;" -> "&"
        "&lt;" -> "<"
        "&gt;" -> ">"
        "&quot;" -> "\""
        "&apos;" -> "'"
        else -> " "
    }
}

/**
 * The length the filter counts: the text the note already carries in the list — the loaded full
 * text, otherwise the summary. Nothing is fetched over the network.
 */
fun Article.noteTextLength(): Int =
    NoteText.length(listOfNotNull(summary, contentHTML).firstOrNull { !it.isNullOrBlank() } ?: "")

/** Kept notes of a load; when the filter would empty the list, the plain list comes back. */
fun List<Article>.filterHiddenNotes(settings: NoteFilterSettings): List<Article> =
    filterHiddenNotes(settings) { it }

/**
 * Kept rows of a load, the note of a row told by [note]; when the filter would empty the list, the
 * plain list comes back — the brief's check says an empty result must not make the list empty.
 *
 * This is what the screen draws: the rows themselves are filtered here, not skipped one by one while
 * being laid out, so a hidden note leaves neither a row nor the gap of one.
 */
fun <T> List<T>.filterHiddenNotes(settings: NoteFilterSettings, note: (T) -> Article): List<T> {
    if (!settings.isOn) return this

    val kept = filterNot { settings.hides(note(it)) }

    return kept.ifEmpty { this }
}

/**
 * The positions of a paged load that the filter lets through.
 *
 * A placeholder (a page not loaded yet) keeps its position: the filter says nothing about an article
 * it has not seen. When every loaded note is hidden, every position comes back — the list is then
 * shown as it is, exactly as [filterHiddenNotes] does for a plain list.
 */
fun visibleNotePositions(items: List<Article?>, settings: NoteFilterSettings): List<Int> {
    val all = items.indices.toList()

    if (!settings.isOn) return all

    val kept = all.filter { index -> items[index]?.let { !settings.hides(it) } ?: true }

    val anyLoaded = items.any { it != null }
    val anyShown = kept.any { items[it] != null }

    return if (anyLoaded && !anyShown) all else kept
}

/** The one row a note-filter menu offers for a note. */
enum class NoteFilterMenuEntry {
    HIDE_LIKE_THIS,
    SHOW_AGAIN,
}

/**
 * Which note-filter row a menu shows for [article]: "show notes like this again" when the switches in
 * force already hide it, "hide notes like this" when they can hide it at all, nothing otherwise.
 *
 * Both the row menu of the list and the menu of the reader ask this one function, so the way back
 * cannot exist in one of them only — the row that offers it may already be filtered out of the list,
 * while the reader always has the article in hand.
 */
fun noteFilterMenuEntry(settings: NoteFilterSettings, article: Article): NoteFilterMenuEntry? {
    if (settings.hides(article)) return NoteFilterMenuEntry.SHOW_AGAIN

    val length = article.noteTextLength()

    if (length > 0 && settings.thresholdHiding(length) == null) return null

    return NoteFilterMenuEntry.HIDE_LIKE_THIS
}

/**
 * The answers of the article menu. Every answer is written to the store before it is reported, so
 * a tap and the settings switch match at once; the previous settings come back for undo.
 */
class NoteFilterActions(private val store: NoteFilterStore) {
    fun settings(): NoteFilterSettings = store.read()

    fun hides(article: Article): Boolean = store.read().hides(article)

    /**
     * The switch that hides this note: the "no text" one for a note without text, the length one
     * with the shortest offered length above this note for a short one. Null when no switch can
     * hide it (a long note, or a note already hidden by the length switch that is on).
     */
    fun hideLikeThis(article: Article): NoteFilterSettings? {
        val current = store.read()
        val length = article.noteTextLength()

        val next = if (length == 0) {
            current.copy(hideWithoutText = true)
        } else {
            val threshold = current.thresholdHiding(length) ?: return null

            if (current.hideShort && current.threshold == threshold) return null

            current.copy(hideShort = true, threshold = threshold)
        }

        if (next == current) return null

        store.write(next)

        return current
    }

    /** Puts a note back on the list by turning off the switch that hides it. */
    fun showAgain(article: Article): NoteFilterSettings? {
        val current = store.read()
        val length = article.noteTextLength()

        val next = when {
            current.hideWithoutText && length == 0 -> current.copy(hideWithoutText = false)
            current.hideShort && length < current.threshold.length -> current.copy(hideShort = false)
            else -> current
        }

        if (next == current) return null

        store.write(next)

        return current
    }

    /** Undo: exactly the settings that were in force before the tap. */
    fun undo(previous: NoteFilterSettings) {
        store.write(previous)
    }
}
