package com.jocmp.capy.articles

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI

/**
 * A-strip: advertising taken out of the article body before anyone reads it.
 *
 * The body of a feed article — and the full text fetched from the site — arrives with the banners
 * the page carries: `erid=` links, sponsored anchors, tracking pixels, ad-network iframes, and
 * containers whose class or id names them (`promo`, `ad-banner`, `AdBanner`). The reader draws the
 * body as it comes and the translator cuts the same HTML into segments, so one pass here covers
 * both of them: [ArticleFlattenExt] calls it before [readableHtml], the two translation engines
 * call it before [com.jocmp.capy.translation.HtmlSegments].
 *
 * The rules are deliberately narrow, because a wrong rule costs the article itself:
 *
 *  - nodes are removed by exact markers — an `erid=` href, a sponsored `rel`, an ad-network host, a
 *    1×1 tracking pixel, an `ins.adsbygoogle`, a `data-ad` attribute — never by a bare substring;
 *  - class and id are matched token by token, on token boundaries and on camelCase boundaries, so
 *    `has-ads` and `AdBanner` are advertising and `addButton`, `header`, `thread`, `shadow`,
 *    `loading`, `download`, `adaptive`, `read`, `badge` are not;
 *  - a container found by class or id is removed only when it holds a caption's worth of text and
 *    fewer than two paragraphs; a bigger one is the article, not a banner;
 *  - `article`, `main`, `body`, `header`, `footer`, `nav`, and any node holding a heading, are
 *    never removed;
 *  - after the removals only the emptied parents of what was removed are tidied up, and only
 *    block tags — a table cell, a rule, a line break or a picture keeps its place;
 *  - the result is idempotent: a second pass changes nothing.
 *
 * Parsing goes through [Jsoup.parseBodyFragment], so the body comes back as a fragment and no
 * `<html><head></head><body>` wrapper is added around the article.
 */
object AdStrip {
    /** Hosts that serve advertising. Matched against the host of an href or a frame, never the path. */
    private val AD_HOSTS = listOf(
        "an.yandex.ru",
        "yabs.yandex",
        "adfox",
        "doubleclick.net",
        "googlesyndication",
        "taboola",
        "outbrain",
    )

    /**
     * A class or id token that means advertising, on a token boundary and nowhere else.
     * `IGNORE_CASE` is the whole point of it: `Promo`, `AdBanner` and `SPONSOR` are the same word.
     */
    private val AD_TOKEN = Regex(
        "(^|[-_ ])(ad|ads|adv|advert|advertisement|banner|promo|sponsored|sponsor|adfox|dfp|adsense)([-_ ]|$)",
        RegexOption.IGNORE_CASE,
    )

    /** Markup that is advertising whatever it says. */
    private const val AD_MARKERS = "[data-ad], [data-ad-slot], [id^=div-gpt-ad], ins.adsbygoogle"

    /** Tags that are never removed whole: the page's own frame. */
    private val NEVER_REMOVED = setOf("html", "body", "article", "main", "header", "footer", "nav")

    /** Tags a removal may empty, and only then take away. */
    private val EMPTIED_CONTAINERS = setOf("p", "div", "figure", "aside", "section", "span", "a")

    /** Anything inside that is content even without text: an emptied `<div>` may still be a picture. */
    private const val KEEPS_CONTENT = "img, video, iframe, svg, br, hr, td, th, table"

    /** The word a container may not hold more of and still be a banner. */
    private const val CONTAINER_TEXT_LIMIT = 300

    /** The most paragraphs a container may hold and still be a banner. */
    private const val CONTAINER_PARAGRAPH_LIMIT = 2

    /** The largest side of an image that is a tracking pixel rather than a picture. */
    private const val PIXEL_LIMIT = 2

    fun String.stripAds(): String {
        if (isBlank() || '<' !in this) return this

        val document = Jsoup.parseBodyFragment(this)

        // The article keeps its own line breaks: the default pretty printer would re-indent the
        // whole body, and a second pass would then format it differently — the clean-up has to be
        // idempotent, and the body is not ours to reformat.
        document.outputSettings().prettyPrint(false)

        val body = document.body()
        val emptied = mutableListOf<Element>()

        // 1. Exact markers, whatever their container says about itself.
        for (element in body.select(AD_MARKERS)) remove(element, emptied)

        for (frame in body.select("iframe")) {
            val source = frame.attr("src")

            if (source.isNotBlank() && AD_HOSTS.any { source.contains(it, ignoreCase = true) }) {
                remove(frame, emptied)
            }
        }

        for (image in body.select("img")) {
            if (isTrackingPixel(image)) remove(image, emptied)
        }

        for (link in body.select("a[href]")) {
            if (isAdvertisingLink(link)) remove(link, emptied)
        }

        // 2. Class and id, token by token, behind the article guard of rule 3.
        for (element in body.select("*")) {
            if (!hasAdvertisingToken(element)) continue
            if (!isBannerSized(element)) continue

            remove(element, emptied)
        }

        // 5. Tidy up only what the removals emptied, walking up from each removed node.
        dropEmptiedParents(emptied)

        return body.html()
    }

    private fun remove(element: Element, emptied: MutableList<Element>) {
        if (!canRemove(element)) return

        // The parent is noted before the node goes: removal detaches the node and takes its
        // parent reference with it.
        element.parent()?.let(emptied::add)

        element.remove()
    }

    /** Rule 4: the page's frame and any node holding a heading are never removed. */
    private fun canRemove(element: Element): Boolean {
        if (element.tagName().lowercase() in NEVER_REMOVED) return false
        if (element === element.ownerDocument()?.body()) return false

        return element.select("h1, h2, h3").isEmpty()
    }

    // --- rule 1: exact markers ---------------------------------------------------

    private fun isAdvertisingLink(link: Element): Boolean {
        val rel = link.attr("rel")

        if (rel.isNotBlank() && tokens(rel).any { it.equals("sponsored", ignoreCase = true) }) {
            return true
        }

        val href = link.attr("href")

        if (href.isBlank()) return false
        if (href.contains("erid=", ignoreCase = true)) return true

        val host = hostOf(href) ?: return false

        return AD_HOSTS.any { host.contains(it, ignoreCase = true) }
    }

    private fun hostOf(href: String): String? {
        val absolute = if (href.startsWith("//")) "https:$href" else href

        return try {
            URI(absolute).host
        } catch (e: Exception) {
            null
        }
    }

    /**
     * An `img` is a tracking pixel only when both sizes are there and both are tiny. A missing
     * size, one size alone, or a `width="0"` without a height says nothing, and the picture stays.
     */
    private fun isTrackingPixel(image: Element): Boolean {
        val width = dimension(image, "width") ?: return false
        val height = dimension(image, "height") ?: return false

        return width <= PIXEL_LIMIT && height <= PIXEL_LIMIT
    }

    private fun dimension(element: Element, name: String): Int? {
        sizeOf(element.attr(name))?.let { return it }

        val style = element.attr("style")

        if (style.isBlank()) return null

        for (declaration in style.split(';')) {
            val parts = declaration.split(':', limit = 2)

            if (parts.size != 2) continue
            if (!parts[0].trim().equals(name, ignoreCase = true)) continue

            sizeOf(parts[1])?.let { return it }
        }

        return null
    }

    private fun sizeOf(raw: String): Int? {
        val value = raw.trim().lowercase().removeSuffix("px").trim()

        return value.toIntOrNull()
    }

    // --- rule 2: class and id ----------------------------------------------------

    private fun hasAdvertisingToken(element: Element): Boolean {
        return tokens(element.attr("class")).any(::isAdvertisingToken) ||
            tokens(element.attr("id")).any(::isAdvertisingToken)
    }

    private fun isAdvertisingToken(token: String): Boolean {
        if (token.isEmpty()) return false

        return AD_TOKEN.containsMatchIn(withCamelBoundaries(token))
    }

    /** `AdBanner` reads as `Ad-Banner`, so the token boundary rule sees the two words in it. */
    private fun withCamelBoundaries(token: String): String {
        val out = StringBuilder(token.length + 4)

        token.forEachIndexed { index, character ->
            if (index > 0 && character.isUpperCase() && !token[index - 1].isUpperCase()) {
                out.append('-')
            }

            out.append(character)
        }

        return out.toString()
    }

    private fun tokens(value: String): List<String> {
        return value.split(' ', '\t', '\n', '\r', '\u000C').filter { it.isNotBlank() }
    }

    /** Rule 3: only a caption-sized node without a paragraph body counts as a banner. */
    private fun isBannerSized(element: Element): Boolean {
        return element.text().length <= CONTAINER_TEXT_LIMIT &&
            element.select("p").size < CONTAINER_PARAGRAPH_LIMIT
    }

    // --- rule 5: the containers the removals emptied -----------------------------

    private fun dropEmptiedParents(emptied: List<Element>) {
        for (element in emptied) {
            var parent: Element? = element

            while (parent != null && parent.tagName().lowercase() in EMPTIED_CONTAINERS) {
                val next = parent.parent()

                if (!isEmptyContainer(parent)) break

                parent.remove()
                parent = next
            }
        }
    }

    private fun isEmptyContainer(element: Element): Boolean {
        if (element.text().isNotBlank()) return false

        return element.select(KEEPS_CONTENT).isEmpty()
    }
}
