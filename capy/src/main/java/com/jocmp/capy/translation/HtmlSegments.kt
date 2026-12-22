package com.jocmp.capy.translation

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.security.MessageDigest

data class TranslationSegment(
    /** `-1` is the title, `0…` the blocks of the body in the order they appear in the article. */
    val index: Int,
    /**
     * One block of the body: its words with the inline markup inside them kept
     * (`See <b>this</b> page`), never the block tag itself and never anything outside the block.
     */
    val html: String,
)

data class MergedTranslation(
    val html: String,
    val title: String,
)

/**
 * Splits article HTML into the pieces an engine translates: the title ([TITLE_INDEX]) and one piece
 * per block of the body.
 *
 * 0.5.36: a segment used to be one visible text node, so a sentence cut by inline markup — a link, a
 * bold word, an italic aside — went to the engine as three unrelated fragments and came back with its
 * agreement broken; a headline of the body went on its own, without the paragraph it belongs to. A
 * segment is now the whole content of a block: a `p`, `li`, `h1–h6`, `blockquote`, `td`, `figcaption`,
 * `dd`, `dt`, a `div` or any other container without block children of its own. The inline markup
 * inside the block stays in the segment, so the engine translates one sentence as one sentence, and
 * the answer goes back into the same block: `merge` puts the translated words back with the source
 * markup authoritative (see [sanitize]) — the source tags, links and attributes win over whatever the
 * engine wrote.
 *
 * Blocks are never mixed: two paragraphs are two segments, a nested list has a segment per item, and
 * the inline content a container holds between its block children (a `div` that says a line and then
 * holds paragraphs) is a segment of its own, so no text is lost and no two blocks share a segment.
 *
 * Left alone, exactly as before: `script`, `style`, `noscript`, `code`, `pre`, `svg`, `template`,
 * `textarea`, hidden elements, nodes without a single letter, and — because a segment carries inline
 * markup now — the elements that cannot be represented as words in a sentence: images, line breaks,
 * media and form controls split a block instead of entering a segment, and an inline element that
 * contains one of them (`<a><img></a>`, an icon link) is left untouched as a whole. The article keeps
 * every image, every `<br>` and every link target exactly as the feed wrote them.
 *
 * A body with no markup at all (a plain-text summary) is one segment, as it was.
 *
 * The key of a body segment is its position among the collected blocks, so the same article always
 * yields the same segments; the cache itself is keyed by the text of the block ([fragmentHash]).
 * 0.5.36 changed what a segment is, so hashes of blocks that carry inline markup differ from the
 * ones the old segmentation wrote: those rows are simply not found again and the block is translated
 * once more. The table, its keys and its columns are untouched.
 */
class HtmlSegments private constructor(
    private val document: Document,
    private val blocks: List<Block>,
    private val sourceTitle: String,
) {
    val segments: List<TranslationSegment> by lazy {
        buildList {
            if (sourceTitle.isNotBlank()) {
                add(TranslationSegment(TITLE_INDEX, sourceTitle))
            }

            blocks.forEachIndexed { position, block ->
                add(TranslationSegment(position, block.html))
            }
        }
    }

    /**
     * Puts the translations back into the document, each into the block it was taken from. A block
     * without a translation keeps its original words, and a blank answer never empties a block.
     *
     * 0.5.42: an answer that is exactly the empty string is not a blank answer — it is the model
     * saying "this block is not part of the article" (an advert, a "subscribe" box, a cookie
     * notice, "read also"). Such a block is taken out of the article ([Block.remove]) and its
     * neighbours stay where they are. The headline ([TITLE_INDEX]) is never taken out: an empty
     * answer for it leaves the source title, exactly as a blank answer always has. Whitespace
     * that is not empty (`"  "`) is still a blank answer and keeps the original words.
     */
    fun merge(translations: Map<Int, String>): MergedTranslation {
        blocks.forEachIndexed { position, block ->
            val translated = translations[position] ?: return@forEachIndexed

            when {
                translated.isEmpty() -> block.remove()
                translated.isBlank() -> return@forEachIndexed
                else -> block.replace(restore(sourceHtml = block.html, translatedHtml = translated))
            }
        }

        val title = translations[TITLE_INDEX]
            ?.let { Jsoup.parse(it).text() }
            ?.takeIf { it.isNotBlank() }
            ?: sourceTitle

        return MergedTranslation(html = document.body().html(), title = title)
    }

    /** One block of the body: the nodes it was made of, and the HTML an engine sees. */
    private class Block(
        private val parent: Element,
        private val nodes: List<Node>,
        private val leading: String,
        private val trailing: String,
        val html: String,
    ) {
        /**
         * Replaces the nodes of this block with [translatedHtml] — the answer after [restore] — keeping
         * the whitespace that stood before and after the block, which is what keeps its words apart
         * from its neighbours.
         */
        fun replace(translatedHtml: String) {
            val first = nodes.firstOrNull() ?: return
            val index = parent.childNodes().indexOf(first)

            if (index < 0) return

            val fragment = Jsoup.parseBodyFragment(leading + translatedHtml + trailing).body()
            val replacement = fragment.childNodes().toList()

            nodes.forEach(Node::remove)

            parent.insertChildren(index, replacement)
        }

        /**
         * 0.5.42: takes this block out of the article — the model answered with an empty `h`, which
         * is "this is not part of the article".
         *
         * A hidden, empty placeholder takes the place of the block, and a wrapper that held nothing
         * else (the `<p>` of a dropped line, the `<div>` of a dropped box) goes with it, the
         * placeholder moving up in its place. Two reasons, both about what comes after: an emptied
         * wrapper box is not left standing where the advert was, and the placeholder keeps the
         * blocks on either side of the dropped one apart — a reader of the finished HTML (the
         * translation chain lays the answer out again block by block) must count the same blocks
         * minus one, not two neighbours glued into one. A wrapper that still holds anything — a
         * picture, another block, a line break, another block's words — stays untouched.
         */
        fun remove() {
            val first = nodes.firstOrNull() ?: return
            val index = parent.childNodes().indexOf(first)

            nodes.forEach(Node::remove)

            if (index < 0) return

            val marker = Element("span").attr("hidden", true)

            parent.insertChildren(index, listOf(marker))

            var wrapper = parent

            while (wrapper.tagName() != "body" &&
                wrapper.children().size == 1 &&
                wrapper.text().isBlank()
            ) {
                val container = wrapper.parent() ?: break
                val position = container.childNodes().indexOf(wrapper)

                if (position < 0) break

                wrapper.remove()
                container.insertChildren(position, listOf(marker))
                wrapper = container
            }
        }
    }

    companion object {
        const val TITLE_INDEX = -1

        /** Subtrees that are never article text: page scripts, code samples, drawings. */
        private val SKIP_TAGS = setOf(
            "script", "style", "noscript", "code", "pre", "svg", "template", "textarea",
        )

        /**
         * Elements a block is made of: one segment each, never mixed with a neighbour.
         */
        private val BLOCK_TAGS = setOf(
            "address", "article", "aside", "blockquote", "caption", "center", "dd", "details",
            "dialog", "div", "dl", "dt", "fieldset", "figcaption", "figure", "footer", "form",
            "h1", "h2", "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "li", "main", "menu",
            "nav", "ol", "p", "section", "summary", "table", "tbody", "td", "tfoot", "th", "thead",
            "tr", "ul",
        )

        /**
         * Elements that are not words of a sentence but things of their own — a picture, a line
         * break, a player, a control. They never enter a segment: they split the block, and the
         * article keeps them exactly as the feed wrote them.
         */
        private val ATOMIC_TAGS = setOf(
            "img", "picture", "source", "br", "hr", "wbr", "video", "audio", "track", "iframe",
            "object", "embed", "canvas", "input", "button", "select", "option", "label", "map",
            "area", "meter", "progress", "math",
        )

        fun parse(html: String, title: String = "", baseURL: String = ""): HtmlSegments {
            val document = Jsoup.parseBodyFragment(html, baseURL)
            // Keep the article markup byte-for-byte what the reader would otherwise render.
            document.outputSettings().prettyPrint(false)

            val blocks = mutableListOf<Block>()

            collectContainer(element = document.body(), blocks = blocks)

            return HtmlSegments(
                document = document,
                blocks = blocks,
                sourceTitle = title,
            )
        }

        /**
         * Walks the children of a container — the body, or an element that holds block children of its
         * own. A block-level child becomes a block (or, when it holds blocks of its own, is walked as
         * a container); the inline content around it is a block of its own; anything that is left
         * alone ([isOpaque]) ends the run in progress and stays untouched.
         */
        private fun collectContainer(element: Element, blocks: MutableList<Block>) {
            if (element.isSkipped()) return

            var run = mutableListOf<Node>()

            fun flush() {
                if (run.isNotEmpty()) {
                    run.asBlock(element)?.let(blocks::add)
                    run = mutableListOf()
                }
            }

            element.childNodes().forEach { child ->
                when {
                    // A block of its own, whatever it holds: it is walked as a block, never cut by
                    // the walk of its parent (a paragraph with a picture inside is still a block).
                    child is Element && child.isBlockLevel() && !child.isSkipped() -> {
                        flush()

                        if (child.hasBlockChildren()) {
                            collectContainer(element = child, blocks = blocks)
                        } else {
                            collectContent(element = child, blocks = blocks)
                        }
                    }

                    // Anything left alone inside a sentence — code, a script, a hidden span, a
                    // picture — ends the run in progress and stays where it is.
                    child is Element && child.isOpaque() -> flush()

                    else -> run += child
                }
            }

            flush()
        }

        /**
         * The content of a block that holds no block children: its inline nodes are the block, cut at
         * everything that is left alone (an image, a line break, inline `code`), so each run becomes
         * a segment of its own and nothing skipped ends up inside one.
         */
        private fun collectContent(element: Element, blocks: MutableList<Block>) {
            if (element.isSkipped()) return

            var run = mutableListOf<Node>()

            fun flush() {
                if (run.isNotEmpty()) {
                    run.asBlock(element)?.let(blocks::add)
                    run = mutableListOf()
                }
            }

            element.childNodes().forEach { child ->
                if (child is Element && child.isOpaque()) flush() else run += child
            }

            flush()
        }

        /**
         * A run of inline nodes as a block, or `null` when it carries nothing to translate —
         * whitespace, numbers, stray punctuation, the glyph of an icon link.
         */
        private fun List<Node>.asBlock(parent: Element): Block? {
            val raw = joinToString(separator = "") { node -> node.outerHtml() }

            if (raw.none { it.isLetter() }) return null

            val leading = raw.takeWhile { it.isWhitespace() }
            val trailing = raw.takeLastWhile { it.isWhitespace() }
            val html = raw.trim()

            if (html.isEmpty()) return null

            return Block(
                parent = parent,
                nodes = toList(),
                leading = leading,
                trailing = trailing,
                html = html,
            )
        }

        private fun Element.isBlockLevel(): Boolean = tagName() in BLOCK_TAGS

        private fun Element.hasBlockChildren(): Boolean =
            children().any { child -> !child.isSkipped() && child.isBlockLevel() }

        /**
         * True when this element is not part of the sentence around it: it is skipped (code, script,
         * an element with nothing to translate and nothing to keep), it is an atomic thing (image,
         * line break), or it contains either of those — an inline wrapper around a picture is left
         * where it is, whole, instead of being cut in half by the walk.
         */
        private fun Element.isOpaque(): Boolean =
            isSkipped() || tagName() in ATOMIC_TAGS || children().any { child -> child.isOpaque() }

        private fun Element.isSkipped(): Boolean = tagName() in SKIP_TAGS || isHidden()

        private fun Element.isHidden(): Boolean {
            if (hasAttr("hidden")) return true

            val style = attr("style").lowercase().replace(" ", "")

            return style.contains("display:none") || style.contains("visibility:hidden")
        }

        /**
         * Takes an engine's answer as the content of [sourceHtml]'s block. When the answer keeps the
         * markup of the block — the tags it was given, the links it was given — its words are used
         * with the source attributes copied back over them ([sanitize]); when it does not (a plain
         * text answer, or a chat model that dropped, added or rewrote a tag), its words are used as
         * plain text, so no tag of an answer ever reaches the article. Entities are unescaped, and a
         * block of plain text, which has no markup to lose, always ends up as plain text.
         */
        internal fun restore(sourceHtml: String, translatedHtml: String): String =
            if (sourceHtml.contains('<') && translatedHtml.contains('<')) {
                sanitize(sourceHtml = sourceHtml, translatedHtml = translatedHtml)
            } else {
                plainText(translatedHtml)
            }

        /**
         * The text of a block as plain words: for the engines that translate text only (the on-device
         * one) and for an answer taken as plain text. Entities are unescaped: `&amp;` is `&`.
         */
        fun blockText(html: String): String =
            if (html.contains('<') || html.contains('&')) {
                Jsoup.parseBodyFragment(html).body().text().trim()
            } else {
                html.trim()
            }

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
