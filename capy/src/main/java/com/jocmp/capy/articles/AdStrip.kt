package com.jocmp.capy.articles

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.util.Collections
import java.util.IdentityHashMap

/**
 * A-strip: advertising and other junk taken out of the article body before anyone reads it.
 *
 * The body of a feed article — and the full text fetched from the site — arrives with the banners
 * the page carries: `erid=` links, sponsored anchors, tracking pixels, ad-network iframes, and
 * containers whose class or id names them (`promo`, `ad-banner`, `AdBanner`). The reader draws the
 * body as it comes and the translator cuts the same HTML into segments, so one pass here covers
 * both of them: [ArticleFlattenExt] calls it before [readableHtml], the two translation engines
 * call it before [com.jocmp.capy.translation.HtmlSegments].
 *
 * 0.5.59: the "Add <site> as a preferred source on Google" badge — Google's own advert for its
 * source preferences, drawn on 9to5Mac and its likes — is taken out of the body as well: by its
 * link to `google.com/preferences/source` and by the `google-preferred` / `preferred-source`
 * tokens of its class. It is advertising, not one of the groups, so it goes whenever the clean-up
 * is on.
 *
 * 0.5.58: the pass also takes out what surrounds the article on the page — share buttons, subscribe
 * and promo boxes, "read also" teasers, navigation menus, cookie banners and bare stubs of blocks.
 * Each group has its own switch in [CleanupOptions] (Settings → «Очистка статей»), and each of them
 * sits behind the same guards as the advertising rules.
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
 *  - the group rules (share, subscribe, related, navigation, short blocks) never touch the opening
 *    of the article: every node up to and including the second non-empty paragraph is protected,
 *    and so is a block holding a link, a picture, a list or a heading (short blocks only);
 *  - the group rules are held to a budget: when they would take out more than
 *    [MAX_REMOVED_TEXT_PERCENT] per cent of the article's text, none of them is applied — the same
 *    fuse [com.jocmp.capy.translation.ArticleJunkGuard] puts on the translator, and for the same
 *    reason: a rule that eats the article is worse than a rule that misses a banner;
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

    /** 0.5.58: «Поделиться» — the share row and the social buttons around an article. */
    private val SHARE_TOKEN = Regex(
        "(^|[-_ ])(share|shares|sharebar|sharebuttons|sharing|social|socials|addthis|yashare)([-_ ]|$)",
        RegexOption.IGNORE_CASE,
    )

    /** 0.5.58: «Подписки и промо» — subscribe boxes, newsletters, donation appeals. */
    private val SUBSCRIBE_TOKEN = Regex(
        "(^|[-_ ])(subscribe|subscription|subscriptions|newsletter|newsletters|donate|donation|donations|patreon|support-us)([-_ ]|$)",
        RegexOption.IGNORE_CASE,
    )

    /** 0.5.58: «Читайте также» — related and recommended teasers. */
    private val RELATED_TOKEN = Regex(
        "(^|[-_ ])(related|relatedposts|related-posts|read-also|also-read|readmore|read-more|recommended|recommendations|you-may-like|more-from|read-next|see-also)([-_ ]|$)",
        RegexOption.IGNORE_CASE,
    )

    /** 0.5.58: «Навигация и cookie-баннеры» — menus, breadcrumbs, pagination, consent bars. */
    private val NAVIGATION_TOKEN = Regex(
        "(^|[-_ ])(nav|navbar|navigation|menu|submenu|breadcrumb|breadcrumbs|cookie|cookies|consent|gdpr|pagination)([-_ ]|$)",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 0.5.59: the "Google preferred source" badge — Google's own advert for its source preferences.
     * Two exact markers only: `preferred-source` and `google-preferred`. `badge` on its own is an
     * innocent word (a status badge, a label) and is left where it is.
     */
    private val PREFERRED_SOURCE_TOKEN = Regex(
        "(^|[-_ ])(preferred-source|google-preferred)([-_ ]|$)",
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

    /** 0.5.58: the opening of the article — the first [PROTECTED_LEADING_PARAGRAPHS] paragraphs. */
    private const val PROTECTED_LEADING_PARAGRAPHS = 2

    /** 0.5.58: the share of the article's text the group rules may take out at most. */
    private const val MAX_REMOVED_TEXT_PERCENT = 30

    /** 0.5.58: a block whose whole text is no longer than this may be a stub and not a paragraph. */
    private const val SHORT_BLOCK_TEXT_LIMIT = 120

    /** 0.5.58: the tags a stub of a block is looked for in — never a paragraph, never a list. */
    private val SHORT_BLOCK_TAGS = setOf("div", "section", "aside")

    /**
     * Anything inside that makes a short block part of the article: a paragraph, a link, a picture,
     * a heading, a list, a table, a quote. A block with none of them and 120 characters of text is
     * a caption or a stub — the words of "подписывайтесь на наш канал" in a div of their own.
     */
    private const val SHORT_BLOCK_CONTENT =
        "p, a, img, video, iframe, svg, picture, h1, h2, h3, h4, h5, h6, ul, ol, dl, table, blockquote, pre, code, figure"

    fun String.stripAds(options: CleanupOptions = CleanupOptions.DEFAULT): String {
        if (!options.enabled) return this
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
            if (isAdvertisingLink(link) || isGooglePreferredSourceLink(link)) remove(link, emptied)
        }

        // 2. Class and id, token by token, behind the article guard of rule 3.
        for (element in body.select("*")) {
            if (!hasAdvertisingToken(element)) continue
            if (!isBannerSized(element)) continue

            remove(element, emptied)
        }

        // 3. and 4. 0.5.58: the groups around the article and the bare stubs, one pass, one budget.
        for (element in groupRemovals(body, options)) remove(element, emptied)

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

    // --- rules 3 and 4: the groups around the article, and the bare stubs ---------

    /**
     * 0.5.58: the nodes the group rules would take out, all or none.
     *
     * The candidates are collected first and weighed as a whole: when they hold more than
     * [MAX_REMOVED_TEXT_PERCENT] per cent of the article's text, the pass takes none of them. A
     * page whose "related" container wraps the whole body, or whose every div looks like a menu,
     * is a page this rule does not understand — and an article with a banner left in is better
     * than an article that lost its text.
     */
    private fun groupRemovals(body: Element, options: CleanupOptions): List<Element> {
        val wantsGroups = options.share || options.subscribe || options.related || options.navigation

        if (!wantsGroups && !options.shortBlocks) return emptyList()

        val protected = protectedLeading(body)
        val candidates = mutableListOf<Element>()
        val candidateSet = Collections.newSetFromMap(IdentityHashMap<Element, Boolean>())

        for (element in body.allElements) {
            if (element in protected) continue
            if (element.tagName().lowercase() in NEVER_REMOVED) continue

            val group = wantsGroups && hasGroupToken(element, options) && isBannerSized(element)
            val stub = !group && options.shortBlocks && isShortBlock(element)

            if (!group && !stub) continue
            if (!canRemove(element)) continue

            candidates.add(element)
            candidateSet.add(element)
        }

        // A candidate inside another candidate goes with its parent: counting both would count the
        // same words twice, and the budget is about the article's text, not about nodes.
        val topmost = candidates.filter { candidate ->
            var ancestor = candidate.parent()

            while (ancestor != null) {
                if (ancestor in candidateSet) return@filter false
                ancestor = ancestor.parent()
            }

            true
        }

        val removedText = topmost.sumOf { it.text().length }
        val budget = body.text().length * MAX_REMOVED_TEXT_PERCENT / 100

        return if (removedText <= budget) topmost else emptyList()
    }

    private fun hasGroupToken(element: Element, options: CleanupOptions): Boolean {
        val names = tokens(element.attr("class")) + tokens(element.attr("id"))

        return names.any { token ->
            val normalized = withCamelBoundaries(token)

            (options.share && SHARE_TOKEN.containsMatchIn(normalized)) ||
                (options.subscribe && SUBSCRIBE_TOKEN.containsMatchIn(normalized)) ||
                (options.related && RELATED_TOKEN.containsMatchIn(normalized)) ||
                (options.navigation && NAVIGATION_TOKEN.containsMatchIn(normalized))
        }
    }

    /**
     * A stub of a block: a `div`, `section` or `aside` of no more than
     * [SHORT_BLOCK_TEXT_LIMIT] characters with nothing of the article inside it — no paragraph,
     * no link, no picture, no heading, no list. `<div class="download"><a>Скачать</a></div>` is
     * not one: it holds a link.
     */
    private fun isShortBlock(element: Element): Boolean {
        if (element.tagName().lowercase() !in SHORT_BLOCK_TAGS) return false

        val text = element.text().trim()

        if (text.isEmpty() || text.length > SHORT_BLOCK_TEXT_LIMIT) return false

        return element.select(SHORT_BLOCK_CONTENT).isEmpty()
    }

    /**
     * 0.5.58: the opening of the article. Every element up to and including the second non-empty
     * paragraph is out of reach of the group rules — a headline block, a byline, a lead picture
     * and the first paragraphs are the article, whatever their class says about them.
     */
    private fun protectedLeading(body: Element): Set<Element> {
        val protected = Collections.newSetFromMap(IdentityHashMap<Element, Boolean>())
        var paragraphs = 0

        for (element in body.allElements) {
            protected.add(element)

            if (element.tagName().equals("p", ignoreCase = true) && element.text().isNotBlank()) {
                paragraphs++

                if (paragraphs >= PROTECTED_LEADING_PARAGRAPHS) break
            }
        }

        return protected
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

    /**
     * 0.5.59: a link to Google's "preferred source" page — `google.com/preferences/source`, the one
     * the badge on 9to5Mac points at. The host is matched whole (`google.com` or a subdomain of
     * it), the path has to start with `/preferences/source`; `www.`, a protocol-relative `//` and a
     * missing scheme are the same address, so the badge is recognised whichever way the page writes
     * it. An ordinary link to google.com — a search, a map, a home page — is not this.
     */
    private fun isGooglePreferredSourceLink(link: Element): Boolean {
        val href = link.attr("href").trim()

        if (href.isEmpty()) return false

        val absolute = when {
            href.startsWith("//") -> "https:$href"
            href.startsWith("http://", ignoreCase = true) -> href
            href.startsWith("https://", ignoreCase = true) -> href
            hasScheme(href) -> return false
            else -> "https://$href"
        }

        val uri = try {
            URI(absolute)
        } catch (e: Exception) {
            return false
        }

        val host = uri.host?.lowercase() ?: return false

        if (host != "google.com" && !host.endsWith(".google.com")) return false

        val path = uri.path?.lowercase() ?: return false

        return path.startsWith("/preferences/source")
    }

    /** `mailto:`, `javascript:` and their likes: a scheme, and not one of http or https. */
    private fun hasScheme(href: String): Boolean {
        val colon = href.indexOf(':')

        if (colon <= 0) return false

        val slash = href.indexOf('/')

        return slash == -1 || colon < slash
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

        val normalized = withCamelBoundaries(token)

        return AD_TOKEN.containsMatchIn(normalized) || PREFERRED_SOURCE_TOKEN.containsMatchIn(normalized)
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
