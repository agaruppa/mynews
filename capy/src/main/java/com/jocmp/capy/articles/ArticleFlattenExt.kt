package com.jocmp.capy.articles

import com.jocmp.capy.Article
import com.jocmp.capy.articles.AdStrip.stripAds
import com.jocmp.capy.common.escapingSpecialHTMLCharacters
import com.jocmp.capy.logging.CapyLog
import com.jocmp.mallet.LinearArticle
import com.jocmp.mallet.LinearElement
import com.jocmp.mallet.LinearImage
import com.jocmp.mallet.LinearImageSource
import com.jocmp.mallet.LinearText
import com.jocmp.mallet.LinearTextBlockStyle
import com.jocmp.mallet.LinearVideo
import com.jocmp.mallet.LinearVideoSource
import com.jocmp.mallet.Mallet

fun Article.flatten(cleanup: CleanupOptions = CleanupOptions.DEFAULT): LinearArticle {
    val baseUrl = url?.toString() ?: siteURL.orEmpty()

    // P8b: the reader looks at paragraphs, not at line breaks. [readableHtml] rebuilds them
    // before the body is linearized, for feed HTML and for full-content HTML alike.
    // A-strip: advertising is taken out first, so neither the reader nor the translator sees it.
    // 0.5.58: the clean-up follows the owner's answer in Settings → «Очистка статей».
    val flattened = Mallet.flatten(content.stripAds(cleanup).readableHtml(), baseUrl).getOrElse { error ->
        CapyLog.error("flatten_article", error, mapOf("article_id" to id))
        summaryFallback()
    }

    flattened.truncated?.let { truncation ->
        CapyLog.warn(
            "flatten_article_truncated",
            mapOf(
                "article_id" to id,
                "elements" to truncation.elementCount.toString(),
                "chars" to truncation.charCount.toString(),
            )
        )
    }

    return flattened.copy(elements = flattened.elements + enclosureElements())
}

private fun Article.summaryFallback(): LinearArticle {
    if (summary.isBlank()) {
        return LinearArticle(elements = emptyList())
    }

    return LinearArticle(
        elements = listOf(
            LinearText(
                ids = emptySet(),
                text = summary,
                blockStyle = LinearTextBlockStyle.TEXT,
                annotations = emptyList(),
            )
        )
    )
}

private fun Article.enclosureElements(): List<LinearElement> {
    val images = enclosures
        .filter { it.type.startsWith("image/") }
        .filterNot { contentContains(it.url.toString()) }
        .map { enclosure ->
            LinearImage(
                ids = emptySet(),
                sources = listOf(
                    LinearImageSource(
                        imgUri = enclosure.url.toString(),
                        widthPx = null,
                        heightPx = null,
                        pixelDensity = null,
                        screenWidth = null,
                    )
                ),
                caption = null,
                link = null,
            )
        }

    val videos = enclosures
        .filter { it.type.startsWith("video/") }
        .filterNot { contentContains(it.url.toString()) }
        .map { enclosure ->
            LinearVideo(
                ids = emptySet(),
                sources = listOf(
                    LinearVideoSource(
                        uri = enclosure.url.toString(),
                        link = enclosure.url.toString(),
                        imageThumbnail = null,
                        widthPx = null,
                        heightPx = null,
                        mimeType = enclosure.type,
                    )
                ),
            )
        }

    return images + videos
}

private fun Article.contentContains(url: String): Boolean {
    return content.contains(url) || content.contains(url.escapingSpecialHTMLCharacters)
}
