package com.jocmp.mercury.extractors.custom.yaplakal.com

import com.jocmp.mercury.extractors.extractor

/**
 * yaplakal.com — forum topic pages.
 *
 * The first post of a topic is the only element with class `postcolor extended`
 * (comments use plain `postcolor`). It is laid out on tables, which the generic
 * extractor's conditional cleaning removes as boilerplate, so the post body has
 * to be pointed at explicitly.
 *
 * `span.edit` is the "Размещено через приложение ЯПлакалъ" service line appended
 * by the site's own app — dropped here via the regular `clean` list.
 */
val YaplakalComExtractor =
    extractor("yaplakal.com") {
        content {
            selectors(".postcolor.extended")

            clean("span.edit")
        }
    }
