package com.jocmp.mercury.extractors.custom.pikabu.ru

import com.jocmp.mercury.extractors.extractor

/**
 * pikabu.ru — story (post) pages.
 *
 * The post body is the single `.story__content` block: text posts keep their
 * paragraphs in `story-block_type_text` children, picture posts keep the image
 * in `story-block_type_image`. Comments, the tag list and the footer toolbar
 * live outside that block (siblings inside `.story__content-wrapper`), so
 * pointing the extractor at `.story__content` leaves the page chrome behind.
 *
 * A picture post has no text of its own — the image is the whole body — and the
 * selector is only taken when the element carries text, so the extractor then
 * falls back to `.story__main` (title, image) with the author line, the date
 * line, the tags, the emotions bar and the footer tools cleaned off. Without
 * that fallback a picture post comes out as a bare lead image and the reader
 * shows the page chrome instead of the post.
 *
 * Pages are served as windows-1251; the decoder in `Resource.encodeDoc` picks
 * the charset up from the `Content-Type` header and the `<meta charset>` tag.
 */
val PikabuRuExtractor =
    extractor("pikabu.ru") {
        content {
            selectors(".story__content", ".story__main")

            clean(
                ".story__author-header",
                ".story__sub-info",
                ".story__tags-wrapper",
                ".story__emotions",
                ".story__footer",
                ".story__share",
                ".story__show-more",
            )
        }
    }
