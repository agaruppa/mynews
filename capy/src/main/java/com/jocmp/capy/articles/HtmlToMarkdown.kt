package com.jocmp.capy.articles

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.net.URI

/**
 * HTML to Markdown, written here because the project has no converter and no library is allowed
 * (mercuryparser's `Mercury` throws `NotImplementedError` for `ContentType.MARKDOWN`).
 *
 * Covers what an article body actually contains: h1–h6, paragraphs, line breaks, links, images,
 * ordered and unordered lists (nested), blockquotes, pre/code, strong/em, hr, figure/figcaption and
 * GFM tables. Anything else is walked for its text, so unknown tags degrade to unformatted text
 * instead of disappearing. Images keep their source as an **absolute** URL against [baseUrl]:
 * the owner's decision on 20.11 is external `https://` images, no downloading into a vault.
 *
 * Not supported on purpose (TODO): `<picture srcset>` (the `<img>` fallback is used) and tables
 * nested in tables.
 */
object HtmlToMarkdown {
    fun convert(html: String, baseUrl: String? = null): String = Renderer(baseUrl).convert(html)
}

private class Renderer(private val baseUrl: String?) {
    private val blockTags = setOf(
        "address", "article", "aside", "blockquote", "div", "dl", "fieldset", "figcaption",
        "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "li",
        "main", "nav", "ol", "p", "pre", "section", "table", "ul",
    )

    fun convert(html: String): String {
        if (html.isBlank()) {
            return ""
        }

        val document = Jsoup.parse(html, baseUrl.orEmpty())

        document.select("script, style, noscript, template, iframe").remove()

        val root = document.body() ?: return ""

        return root
            .childNodes()
            .mapNotNull { node -> block(node, depth = 0) }
            .joinToString(BLOCK_SEPARATOR) { it.trim('\n', ' ') }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    /** Renders any node to a Markdown block: a heading, a paragraph, a list, a table or text. */
    private fun block(node: Node, depth: Int): String? {
        if (node is TextNode) {
            return normalizeInline(node.text()).ifBlank { null }
        }

        if (node !is Element) {
            return null
        }

        return when (node.tagName().lowercase()) {
            "h1" -> heading(node, 1, depth)
            "h2" -> heading(node, 2, depth)
            "h3" -> heading(node, 3, depth)
            "h4" -> heading(node, 4, depth)
            "h5" -> heading(node, 5, depth)
            "h6" -> heading(node, 6, depth)
            "p" -> paragraph(node, depth)
            "br" -> "\n"
            "hr" -> "---"
            "blockquote" -> quote(node, depth)
            "pre" -> code(node)
            "ul" -> list(node, ordered = false, depth = depth)
            "ol" -> list(node, ordered = true, depth = depth)
            "li" -> bullet(node, marker = "-", depth = depth)
            "table" -> table(node, depth)
            "img" -> image(node)
            "a" -> inline(node, depth).ifBlank { null }
            "figure", "figcaption" -> children(node, depth).ifBlank { null }
            else -> if (blockTags.contains(node.tagName().lowercase())) {
                children(node, depth).ifBlank { null }
            } else {
                inline(node, depth).ifBlank { null }
            }
        }
    }

    /** Inline rendering of an element and everything below it. */
    private fun inline(node: Node, depth: Int): String {
        if (node is TextNode) {
            return normalizeInline(node.text())
        }

        if (node !is Element) {
            return ""
        }

        val children = node.childNodes().joinToString("") { inline(it, depth) }

        return when (node.tagName().lowercase()) {
            "strong", "b" -> children.wrap("**")
            "em", "i" -> children.wrap("_")
            "del", "s", "strike" -> children.wrap("~~")
            "code" -> "`${node.wholeText()}`"
            "br" -> "\n"
            "a" -> link(node, label = children.ifBlank { normalizeInline(node.text()) })
            "img" -> image(node).orEmpty()
            else -> children
        }
    }

    private fun heading(node: Element, level: Int, depth: Int): String {
        val text = inlineChildren(node, depth).replace("\n", " ").trim()

        return if (text.isBlank()) "" else "${"#".repeat(level)} $text"
    }

    private fun paragraph(node: Element, depth: Int): String {
        // A paragraph holding only an image has no useful inline text of its own.
        val text = node.childNodes().joinToString("") { child ->
            if (child is Element && child.tagName().equals("img", ignoreCase = true)) {
                image(child).orEmpty()
            } else {
                inline(child, depth)
            }
        }

        return text.trim()
    }

    private fun quote(node: Element, depth: Int): String {
        val inner = children(node, depth + 1).trim()

        if (inner.isBlank()) {
            return ""
        }

        return inner.lines().joinToString("\n") { line -> if (line.isBlank()) ">" else "> $line" }
    }

    private fun code(node: Element): String {
        val codeElement = node.selectFirst("code")
        val language = codeElement
            ?.className()
            ?.split(" ")
            ?.firstOrNull { it.startsWith("language-") || it.startsWith("lang-") }
            ?.substringAfter('-')
            .orEmpty()
        val text = (codeElement ?: node).wholeText().trim('\n')

        if (text.isBlank()) {
            return ""
        }

        return "```$language\n$text\n```"
    }

    private fun list(node: Element, ordered: Boolean, depth: Int): String =
        node.children()
            .filter { it.tagName().equals("li", ignoreCase = true) }
            .mapIndexedNotNull { index, item ->
                bullet(item, marker = if (ordered) "${index + 1}." else "-", depth = depth)
                    .ifBlank { null }
            }
            .joinToString("\n")

    private fun bullet(node: Element, marker: String, depth: Int): String {
        val indent = "  ".repeat(depth.coerceAtLeast(0))
        val nested = mutableListOf<String>()
        val inlineParts = mutableListOf<String>()

        node.childNodes().forEach { child ->
            val name = (child as? Element)?.tagName()?.lowercase()

            when (name) {
                "ul" -> nested.add(list(child as Element, ordered = false, depth = depth + 1))
                "ol" -> nested.add(list(child as Element, ordered = true, depth = depth + 1))
                else -> inlineParts.add(inline(child, depth))
            }
        }

        val text = inlineParts
            .joinToString("")
            .replace(Regex("[ \t]*\n[ \t]*"), " ")
            .trim()

        val head = if (text.isBlank()) "$indent$marker" else "$indent$marker $text"

        return (listOf(head) + nested.filter { it.isNotBlank() }).joinToString("\n")
    }

    private fun table(node: Element, depth: Int): String {
        val rows = node.select("tr").map { row ->
            row.children()
                .filter {
                    it.tagName().equals("td", ignoreCase = true) ||
                        it.tagName().equals("th", ignoreCase = true)
                }
                .map { cell ->
                    inlineChildren(cell, depth).replace("\n", " ").replace("|", "\\|").trim()
                }
        }.filter { it.isNotEmpty() }

        if (rows.isEmpty()) {
            return ""
        }

        val width = rows.maxOf { it.size }
        val header = rows.first() + List(width - rows.first().size) { "" }
        val headerLine = "| " + header.joinToString(" | ") + " |"
        val separator = "| " + List(width) { "---" }.joinToString(" | ") + " |"
        val bodyLines = rows.drop(1).map { cells ->
            val padded = cells + List(width - cells.size) { "" }

            "| " + padded.joinToString(" | ") + " |"
        }

        return (listOf(headerLine, separator) + bodyLines).joinToString("\n")
    }

    private fun link(node: Element, label: String): String {
        val href = absolute(node.attr("href")) ?: return label
        val text = label.ifBlank { href }

        return "[$text]($href)"
    }

    private fun image(node: Element): String? {
        val source = absolute(node.attr("src")) ?: absolute(node.attr("data-src")) ?: return null
        val alt = node.attr("alt").replace("[", "").replace("]", "")

        return "![$alt]($source)"
    }

    private fun children(node: Element, depth: Int): String =
        node.childNodes().mapNotNull { block(it, depth) }.joinToString(BLOCK_SEPARATOR)

    private fun inlineChildren(node: Element, depth: Int): String =
        node.childNodes().joinToString("") { inline(it, depth) }

    /** Relative `src`/`href` resolved against the article URL; `null` for unusable links. */
    private fun absolute(value: String): String? {
        val trimmed = value.trim()

        if (trimmed.isBlank() || trimmed.startsWith("#") || trimmed.startsWith("javascript:") ||
            trimmed.startsWith("mailto:") || trimmed.startsWith("tel:")
        ) {
            return null
        }

        return try {
            val uri = URI(trimmed)

            if (uri.isAbsolute) {
                trimmed
            } else {
                val base = baseUrl ?: return null

                URI(base).resolve(trimmed).toString()
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun normalizeInline(text: String): String = text.replace(Regex("[ \t\r\n]+"), " ")

    private fun String.wrap(marker: String): String =
        if (isBlank()) this else "$marker${trim()}$marker"

    private companion object {
        const val BLOCK_SEPARATOR = "\n\n"
    }
}
