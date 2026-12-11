package com.jocmp.capy.translation

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.security.MessageDigest

data class TranslationSegment(
    /** `-1` is the title, `0…` the body's text nodes in the order they appear in the article. */
    val index: Int,
    /** The text of one text node: plain text, no tags, no attributes. */
    val html: String,
)

data class MergedTranslation(
    val html: String,
    val title: String,
)

/**
 * Splits article HTML into the pieces an engine translates: the title ([TITLE_INDEX]) and one piece
 * per visible text node of the body.
 *
 * P8a: the body was selected by block tags (`p, h1–h6, li, blockquote, figcaption, td, th`), so an
 * article whose text sits in `div`s, is cut by `<br>`, or arrives as a plain-text summary had no
 * body segments at all; only the title was translated and the reader still called the article
 * translated. Walking the text nodes instead translates every visible word of the body whatever
 * markup carries it, and each answer goes back into the text node it came from, so links, images and
 * every attribute stay exactly as the feed wrote them.
 *
 * Left alone: `script`, `style`, `noscript`, `code`, `pre`, `svg`, `template`, `textarea`, hidden
 * elements, and nodes without a single letter — whitespace, numbers, stray punctuation, and the
 * text of icon links, which is a glyph rather than a word.
 *
 * The key of a body segment is its position among the collected nodes — the node's ordinal path in
 * the tree — so the same article always yields the same segments; the cache itself is keyed by the
 * text of the node (`fragmentHash`).
 */
class HtmlSegments private constructor(
    private val document: Document,
    private val nodes: List<TextNode>,
    private val sourceTitle: String,
) {
    val segments: List<TranslationSegment> by lazy {
        buildList {
            if (sourceTitle.isNotBlank()) {
                add(TranslationSegment(TITLE_INDEX, sourceTitle))
            }

            nodes.forEachIndexed { position, node ->
                add(TranslationSegment(position, node.wholeText.trim()))
            }
        }
    }

    /**
     * Puts the translations back into the document, each into the text node it was taken from. A
     * node without a translation keeps its original words, and a blank answer never empties a node.
     */
    fun merge(translations: Map<Int, String>): MergedTranslation {
        nodes.forEachIndexed { position, node ->
            val translated = translations[position]?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
            val original = node.wholeText

            // The whitespace around a node is what keeps its words apart from the next element's;
            // the engine's answer replaces the words only.
            val leading = original.takeWhile { it.isWhitespace() }
            val trailing = original.takeLastWhile { it.isWhitespace() }

            node.text(leading + plainText(translated) + trailing)
        }

        val title = translations[TITLE_INDEX]
            ?.let { Jsoup.parse(it).text() }
            ?.takeIf { it.isNotBlank() }
            ?: sourceTitle

        return MergedTranslation(html = document.body().html(), title = title)
    }

    companion object {
        const val TITLE_INDEX = -1

        /** Subtrees that are never article text: page scripts, code samples, drawings. */
        private val SKIP_TAGS = setOf(
            "script", "style", "noscript", "code", "pre", "svg", "template", "textarea",
        )

        fun parse(html: String, title: String = "", baseURL: String = ""): HtmlSegments {
            val document = Jsoup.parseBodyFragment(html, baseURL)
            // Keep the article markup byte-for-byte what the reader would otherwise render.
            document.outputSettings().prettyPrint(false)

            val nodes = mutableListOf<TextNode>()

            collect(element = document.body(), nodes = nodes)

            return HtmlSegments(
                document = document,
                nodes = nodes,
                sourceTitle = title,
            )
        }

        /** Every visible text node of [element], in document order. */
        private fun collect(element: Element, nodes: MutableList<TextNode>) {
            if (element.isSkipped()) return

            element.childNodes().forEach { child ->
                when (child) {
                    is TextNode -> if (child.isTranslatable()) nodes += child
                    is Element -> collect(element = child, nodes = nodes)
                    else -> Unit
                }
            }
        }

        private fun TextNode.isTranslatable(): Boolean {
            // Whitespace, numbers, punctuation and the glyphs of icon links: nothing to translate.
            if (wholeText.none { it.isLetter() }) return false

            val parent = parentElement() ?: return false

            return parent.closest(SKIP_SELECTOR) == null && !parent.isHidden()
        }

        private fun Element.isSkipped(): Boolean = tagName() in SKIP_TAGS || isHidden()

        private fun Element.isHidden(): Boolean {
            if (hasAttr("hidden")) return true

            val style = attr("style").lowercase().replace(" ", "")

            return style.contains("display:none") || style.contains("visibility:hidden")
        }

        private val SKIP_SELECTOR = SKIP_TAGS.joinToString(separator = ", ")

        /**
         * A text node holds text, so an answer that brings markup — a chat model likes to — keeps
         * its words and loses its tags. Entities are unescaped: `&amp;` is `&`.
         */
        internal fun plainText(translated: String): String =
            if (translated.contains('<') || translated.contains('&')) {
                Jsoup.parseBodyFragment(translated).body().text().trim()
            } else {
                translated.trim()
            }

        /**
         * Keeps the source markup authoritative when an answer is taken as HTML: the model may
         * reorder words, never tags or attributes. A response that adds or drops tags falls back to
         * its plain text.
         */
        internal fun sanitize(sourceHtml: String, translatedHtml: String): String {
            val source = Jsoup.parseBodyFragment(sourceHtml).body()
            val translated = Jsoup.parseBodyFragment(translatedHtml).body()

            if (source.tagNames() != translated.tagNames()) {
                return translated.text()
            }

            if (source.linkTargets() != translated.linkTargets()) {
                return translated.text()
            }

            translated.copyAttributesFrom(source)

            return translated.html()
        }

        private fun Element.tagNames(): List<String> =
            getAllElements().drop(1).map { it.tagName() }.sorted()

        private fun Element.linkTargets(): List<String> = getAllElements()
            .flatMap { element ->
                listOfNotNull(
                    element.attr("href").takeIf { it.isNotEmpty() },
                    element.attr("src").takeIf { it.isNotEmpty() },
                )
            }
            .sorted()

        private fun Element.copyAttributesFrom(source: Element) {
            val sourceByTag = source.getAllElements().drop(1).groupBy { it.tagName() }
            val seen = mutableMapOf<String, Int>()

            getAllElements().drop(1).forEach { element ->
                val tag = element.tagName()
                val position = seen.getOrDefault(tag, 0)

                seen[tag] = position + 1

                val sourceElement = sourceByTag[tag]?.getOrNull(position) ?: return@forEach

                element.attributes().map { it.key }.toList().forEach(element::removeAttr)
                element.attributes().addAll(sourceElement.attributes())
            }
        }
    }
}

/**
 * Stable cache key for a block: whitespace-insensitive, attribute-order-independent HTML.
 */
fun fragmentHash(html: String): String = sha256(normalizeHtml(html))

fun normalizeHtml(html: String): String = Jsoup.parseBodyFragment(html).body().html().trim()

/**
 * A translated title as the engine answered it — markup from a chat model, plain text from an
 * on-device one — reduced to the line the list and the reader show.
 */
fun translationTitle(html: String): String = Jsoup.parse(html).text().trim()

fun sha256(value: String): String = MessageDigest
    .getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString(separator = "") { "%02x".format(it) }
