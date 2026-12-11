package com.capyreader.app.translation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.Html
import com.capyreader.app.R
import com.capyreader.app.common.toast
import com.jocmp.capy.logging.CapyLog
import java.net.URLEncoder

/**
 * The manual path to Google Translate. Always the web translator over ACTION_VIEW: no `ACTION_SEND`
 * and no `setPackage`, so nothing in the code picks a translator app for the owner and no article
 * text is handed to an app we chose. An article without a link cannot be translated by URL, so its
 * text is copied to the clipboard and the translator page opens for a paste.
 */
class TranslateIntentFallback(private val context: Context) : ExternalTranslator {
    override fun open(title: String, url: String?, text: String, targetLanguage: String) {
        if (!url.isNullOrBlank()) {
            start(
                Intent(Intent.ACTION_VIEW, Uri.parse(googleTranslateWebUrl(url, targetLanguage)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }

        copyToClipboard(plainText(title = title, html = text))
        context.toast(R.string.translation_text_copied)
        start(
            Intent(Intent.ACTION_VIEW, Uri.parse(googleTranslatePageUrl(targetLanguage)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun copyToClipboard(text: String) {
        if (text.isBlank()) return

        try {
            val clipboard = context.getSystemService(ClipboardManager::class.java)

            clipboard?.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, text))
        } catch (e: Exception) {
            CapyLog.warn("translation_clipboard_failed", mapOf("error_type" to e::class.simpleName))
        }
    }

    private fun start(intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: Exception) {
        CapyLog.warn("translation_fallback_failed", mapOf("error_type" to e::class.simpleName))
        false
    }

    companion object {
        private const val CLIP_LABEL = "My News article"
    }
}

/** The translator box is not meant for whole books; the article is cut here. */
private const val MAX_TEXT_LENGTH = 5000

private val TAG_PATTERN = Regex("<[^>]*>")

/**
 * The page translation of [url]: what the browser shows is the translated article, not an empty
 * translator box.
 */
internal fun googleTranslateWebUrl(url: String, targetLanguage: String): String {
    return "https://translate.google.com/translate?sl=auto&tl=${languageCode(targetLanguage)}&u=${
        URLEncoder.encode(url, Charsets.UTF_8.name())
    }"
}

internal fun googleTranslatePageUrl(targetLanguage: String): String {
    return "https://translate.google.com/?sl=auto&tl=${languageCode(targetLanguage)}&op=translate"
}

internal fun languageCode(targetLanguage: String): String {
    return targetLanguage.ifBlank { "auto" }
}

/**
 * The article as text for the clipboard: tags dropped, title first, cut to a length the translator
 * box accepts without complaint.
 */
internal fun plainText(title: String, html: String): String {
    val body = try {
        Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString()
    } catch (e: Exception) {
        html
    }
        // Whatever the platform leaves behind (a tag, an attribute) has no place in the translator.
        .replace(TAG_PATTERN, " ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .replace(Regex("[ \\t]{2,}"), " ")
        .trim()

    return buildString {
        append(title.trim())
        if (body.isNotBlank()) {
            if (isNotEmpty()) append("\n\n")
            append(body)
        }
    }
        .trim()
        .take(MAX_TEXT_LENGTH)
}
