package com.capyreader.app.common

import android.content.Context
import android.content.Intent
import com.jocmp.capy.Article
import com.jocmp.capy.articles.MarkdownDocument

fun Context.shareArticle(article: Article) {
    val url = article.url ?: return

    val share = Intent.createChooser(Intent().apply {
        type = "text/plain"
        action = Intent.ACTION_SEND
        putExtra(Intent.EXTRA_TEXT, url.toString())
        putExtra(Intent.EXTRA_TITLE, article.title)
    }, null)
    startActivity(share)
}

/**
 * M3: the share sheet gets the article itself — YAML front matter plus the Markdown body — instead
 * of a bare link.
 */
fun Context.shareArticleMarkdown(document: MarkdownDocument) {
    val share = Intent.createChooser(Intent().apply {
        type = "text/plain"
        action = Intent.ACTION_SEND
        putExtra(Intent.EXTRA_TEXT, document.render())
        putExtra(Intent.EXTRA_TITLE, document.title)
        putExtra(Intent.EXTRA_SUBJECT, document.title)
    }, null)
    startActivity(share)
}
