package com.jocmp.capy.articles

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * P8b: the markup half of the readable view.
 *
 * Feed and full-content HTML arrives as a mess of `<br>`-separated runs and bare `<div>`s, so the
 * reader used to draw one wall of text, or one paragraph per line break. [readableHtml] rebuilds
 * paragraphs before the HTML is linearized for the screen:
 *
 *  - every `<br>` that breaks a block becomes a paragraph boundary;
 *  - a block without `<p>` (a `div` holding text, a list item, a table cell) has its text wrapped
 *    into `<p>`;
 *  - a paragraph that was torn in two is glued back when the next piece starts with a lowercase
 *    letter or the previous piece does not end a sentence;
 *  - empty paragraphs, and a paragraph that repeats the one above it, are dropped;
 *  - headings, lists, quotes, tables and pictures keep their own tags and their place.
 *
 * Text is normalized on the way through: no-break and zero-width spaces become ordinary ones, runs
 * of spaces collapse, dashes of every width become an em dash (an en dash between two digits is a
 * range and stays one), and quote marks of every shape become the `«…»` / `'` pair the interface
 * itself uses.
 *
 * None of this touches `<pre>` and `<code>`: verbatim text keeps its spacing.
 */
fun String.readableHtml(): String = ReadableHtml.rewrite(this)

private object ReadableHtml {
    /** Blocks that keep their own tag and are never turned into paragraphs. */
    private val KEPT_BLOCKS = setOf(
        "h1", "h2", "h3", "h4", "h5", "h6",
        "ul", "ol", "dl", "dt", "dd", "blockquote",
        "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption",
        "figure", "figcaption", "pre", "img", "picture", "video", "audio", "iframe",
        "hr", "aside", "svg", "form", "select", "textarea", "button",
    )

    /** Blocks whose text is rewritten as paragraphs; the container itself disappears. */
    private val RENAMED_TO_PARAGRAPH = setOf(
        "div", "section", "article", "main", "header", "footer", "center", "address", "nav",
    )

    /** Text that must not be touched: its spacing is part of its meaning. */
    private val VERBATIM = setOf("pre", "code", "textarea", "script", "style")

    private val INLINE = setOf(
        "a", "abbr", "b", "bdi", "bdo", "big", "br", "cite", "code", "data", "del", "dfn", "em",
        "font", "i", "ins", "kbd", "label", "mark", "q", "s", "samp", "small", "span", "strike",
        "strong", "sub", "sup", "time", "tt", "u", "var", "wbr",
    )

    private val DOUBLE_QUOTES = setOf('"', '\u201C', '\u201D', '\u201E', '\u201F', '\uFF02')
    private val SINGLE_QUOTES = setOf('\u2018', '\u2019', '\u201A', '\u201B')
    private val REMOVED = setOf('\u200B', '\u200C', '\u200D', '\uFEFF', '\u2060')
    private val DASHES = setOf('\u2013', '\u2014', '\u2015', '\u2012')

    private val TERMINAL = ".!?…:;"
    private val CLOSERS = "\"'»)]”’"
    private val SPACES = Regex("[ \\t\\r\\n\\u000C]+")
    private val SPACED_HYPHEN = Regex("\\s-\\s")

    fun rewrite(html: String): String {
        if (html.isBlank()) return html

        val body = Jsoup.parseBodyFragment(html).body()

        normalizeText(body)
        splitBreaks(body)
        wrapLooseContent(body)
        mergeSplitParagraphs(body)
        trimParagraphs(body)
        dropEmptyAndRepeated(body)

        return body.html()
    }

    // --- 1. text ----------------------------------------------------------------

    /**
     * Normalizes text block by block, not node by node: a quote pair that straddles an inline tag
     * (`"<b>…</b>"`) still opens and closes in the right order.
     */
    private fun normalizeText(root: Element) {
        val blocks = mutableListOf<Element>()
        collectBlocks(root, blocks)

        for (block in blocks) {
            var opening = true

            for (text in textNodesOf(block)) {
                val cleaned = normalize(text.wholeText) { opening.also { opening = !opening } }

                if (cleaned.isEmpty()) text.remove() else text.text(cleaned)
            }
        }
    }

    private fun collectBlocks(element: Element, out: MutableList<Element>) {
        if (element.tagName() in VERBATIM) return

        if (element.tagName() !in INLINE) out.add(element)

        for (child in element.children()) collectBlocks(child, out)
    }

    /** Text nodes of one block, stopping at the blocks nested inside it. */
    private fun textNodesOf(element: Element): List<TextNode> {
        val out = mutableListOf<TextNode>()
        collectTextNodes(element, out)

        return out
    }

    private fun collectTextNodes(element: Element, out: MutableList<TextNode>) {
        for (node in element.childNodes()) {
            when (node) {
                is TextNode -> out.add(node)
                // A nested block is normalized on its own pass.
                is Element -> if (node.tagName() in INLINE) collectTextNodes(node, out)
            }
        }
    }

    private fun normalize(text: String, isOpeningQuote: () -> Boolean): String {
        val result = StringBuilder(text.length)

        for (character in text) {
            when (character) {
                '\u00A0', '\u202F', '\u2007', '\u2009', '\u2028', '\u000B' -> result.append(' ')
                in REMOVED -> Unit
                in DOUBLE_QUOTES -> result.append(if (isOpeningQuote()) '«' else '»')
                in SINGLE_QUOTES -> result.append('\'')
                else -> result.append(character)
            }
        }

        var collapsed = SPACES.replace(result.toString(), " ")
        collapsed = collapsed.replace(SPACED_HYPHEN, " — ")
        collapsed = collapsed.replace("--", "—")

        return normalizeDashes(collapsed)
    }

    private fun normalizeDashes(text: String): String {
        val result = StringBuilder(text.length)

        text.forEachIndexed { index, character ->
            if (character !in DASHES) {
                result.append(character)
                return@forEachIndexed
            }

            val previous = text.getOrNull(index - 1)
            val next = text.getOrNull(index + 1)
            val isRange = character == '\u2013' && previous?.isDigit() == true && next?.isDigit() == true

            result.append(if (isRange) '\u2013' else '\u2014')
        }

        return result.toString()
    }

    // --- 2. <br> as a paragraph boundary ---------------------------------------

    private fun splitBreaks(root: Element) {
        for (br in root.select("br").toList()) {
            val parent = br.parent() ?: continue

            if (parent.tagName() in INLINE || parent.tagName() in KEPT_BLOCKS || parent.tagName() in VERBATIM) {
                // A line break inside a word, a heading or a list item stays a line break.
                br.replaceWith(TextNode(" "))
                continue
            }

            val next = Element(parent.tagName())

            if (parent.className().isNotBlank()) next.attr("class", parent.className())
            var node = br.nextSibling()

            while (node != null) {
                val following = node.nextSibling()
                next.appendChild(node)
                node = following
            }

            br.remove()
            parent.after(next)
        }
    }

    // --- 3. blocks without <p> --------------------------------------------------

    private fun wrapLooseContent(element: Element) {
        if (element.tagName() in VERBATIM) return

        for (child in element.children().toList()) {
            if (child.tagName() in KEPT_BLOCKS || child.tagName() in VERBATIM) continue
            if (child.tagName() in INLINE) continue
            wrapLooseContent(child)
        }

        // A paragraph is already a paragraph: its text is not wrapped a second time.
        if (element.tagName() == "p") return

        if (element.tagName() == "body") {
            wrapInlineRuns(element)
            return
        }

        if (element.tagName() in RENAMED_TO_PARAGRAPH) {
            if (!hasBlockChild(element) && holdsContent(element)) {
                element.tagName("p")
            } else {
                wrapInlineRuns(element)
            }

            return
        }

        wrapInlineRuns(element)
    }

    private fun wrapInlineRuns(element: Element) {
        val nodes = element.childNodes().toList()
        val rebuilt = mutableListOf<Node>()
        var run: Element? = null

        for (node in nodes) {
            val inline = when (node) {
                is TextNode -> true
                is Element -> node.tagName() in INLINE
                else -> false
            }

            if (inline) {
                if (run == null) {
                    run = Element("p")
                    rebuilt.add(run)
                }
                run?.appendChild(node)
            } else {
                run = null
                rebuilt.add(node)
            }
        }

        element.empty()
        rebuilt.forEach(element::appendChild)
    }

    private fun hasBlockChild(element: Element): Boolean {
        return element.children().any { it.tagName() !in INLINE }
    }

    private fun holdsContent(element: Element): Boolean {
        return element.text().isNotBlank() || hasMedia(element)
    }

    private fun hasMedia(element: Element): Boolean {
        return element.select("img, picture, video, audio, iframe, svg, canvas, table").isNotEmpty()
    }

    // --- 4. glue a paragraph that was torn in two -------------------------------

    private fun mergeSplitParagraphs(element: Element) {
        if (element.tagName() in VERBATIM) return

        for (child in element.children().toList()) {
            if (child.tagName() in KEPT_BLOCKS || child.tagName() in VERBATIM) continue
            mergeSplitParagraphs(child)
        }

        var child = element.firstElementChild()

        while (child != null) {
            val next = child.nextElementSibling()

            if (next != null && child.tagName() == "p" && next.tagName() == "p" && shouldMerge(child, next)) {
                child.appendChild(TextNode(" "))
                for (node in next.childNodes().toList()) child.appendChild(node)
                next.remove()
                continue
            }

            child = next
        }
    }

    private fun shouldMerge(previous: Element, next: Element): Boolean {
        val previousText = previous.text().trimEnd()
        val nextText = next.text().trimStart()

        if (previousText.isEmpty() || nextText.isEmpty()) return false

        val startsLowercase = nextText.first().isLowerCase()

        return startsLowercase || !endsSentence(previousText)
    }

    private fun endsSentence(text: String): Boolean {
        val trimmed = text.trimEnd { it in CLOSERS }.trimEnd()

        return trimmed.isNotEmpty() && trimmed.last() in TERMINAL
    }

    // --- 5. edges, empty and repeated paragraphs --------------------------------

    private fun trimParagraphs(root: Element) {
        for (paragraph in root.select("p").toList()) {
            trimStart(paragraph)
            trimEnd(paragraph)
        }
    }

    private fun trimStart(paragraph: Element) {
        while (true) {
            val first = paragraph.childNodes().firstOrNull()

            if (first is TextNode) {
                val text = first.wholeText
                val trimmed = text.trimStart()

                if (trimmed.isEmpty()) {
                    first.remove()
                    continue
                }

                if (trimmed != text) first.text(trimmed)
            }

            return
        }
    }

    private fun trimEnd(paragraph: Element) {
        while (true) {
            val last = paragraph.childNodes().lastOrNull()

            if (last is TextNode) {
                val text = last.wholeText
                val trimmed = text.trimEnd()

                if (trimmed.isEmpty()) {
                    last.remove()
                    continue
                }

                if (trimmed != text) last.text(trimmed)
            }

            return
        }
    }

    private fun dropEmptyAndRepeated(root: Element) {
        if (root.tagName() in VERBATIM) return

        for (child in root.children().toList()) {
            if (child.tagName() in KEPT_BLOCKS || child.tagName() in VERBATIM) continue
            dropEmptyAndRepeated(child)
        }

        var previousText: String? = null
        var child = root.firstElementChild()

        while (child != null) {
            val next = child.nextElementSibling()

            if (child.tagName() == "p") {
                val text = child.text().trim()
                val media = hasMedia(child)

                val empty = text.isEmpty() && !media
                val repeated = !media && previousText != null && text.equals(previousText, ignoreCase = true)

                if (empty || repeated) {
                    child.remove()
                } else {
                    previousText = text
                }
            } else {
                previousText = null
            }

            child = next
        }
    }
}
