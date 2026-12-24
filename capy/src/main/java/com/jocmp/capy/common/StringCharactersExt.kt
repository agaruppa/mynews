package com.jocmp.capy.common

import org.jsoup.parser.Parser

/**
 * Returns the string with the special XML characters (other than single-quote) ampersand-escaped.
 *
 * The four escaped characters are `<`, `>`, `&`, and `"`.
 */
val String.escapingSpecialXMLCharacters: String
    get() {
        var escaped = ""

        this.toCharArray().forEach { char ->
            when (char) {
                '&' -> escaped += "&amp;"
                '<' -> escaped += "&lt;"
                '>' -> escaped += "&gt;"
                '\"' -> escaped += "&quot;"
                else -> escaped += char
            }
        }

        return escaped
    }

val String.unescapingHTMLCharacters: String
    get() {
        return this
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }

val String.escapingSpecialHTMLCharacters: String
    get() = replace("&", "&amp;")

/**
 * Returns the string with HTML character references decoded, both named (`&amp;`) and numeric
 * (`&#038;`, `&#38;`).
 *
 * Feeds escape the ampersands of an address twice, in the XML and then in HTML, so `link` and
 * `image` come back with a literal `&#038;` in them. Used as-is, that turns the rest of the query
 * string into a fragment and the address stops resolving.
 */
val String.unescapingHTMLEntities: String
    get() = Parser.unescapeEntities(this, false)
