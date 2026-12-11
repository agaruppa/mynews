package com.capyreader.app.translation

import android.content.Context
import android.text.SpannableString
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import com.jocmp.capy.logging.CapyLog

/**
 * Article language through the platform language detector (no extra dependency, no ML Kit).
 * Below the API that ships it, or when detection fails, the article is reported as `und` — which the
 * caller treats as "another language" and translates.
 */
class LanguageDetector(private val context: Context) {
    fun detect(html: String): String {
        val text = plainText(html).take(MAX_CHARACTERS)

        if (text.isBlank()) {
            return UNDETERMINED
        }

        return try {
            val manager = context.getSystemService(TextClassificationManager::class.java)
                ?: return UNDETERMINED

            val classifier = manager.textClassifier ?: return UNDETERMINED

            val request = TextLanguage.Request.Builder(SpannableString(text)).build()
            val detected = classifier.detectLanguage(request)

            if (detected.localeHypothesisCount == 0) {
                UNDETERMINED
            } else {
                detected.getLocale(0).toLanguageTag()
            }
        } catch (e: Exception) {
            CapyLog.warn("language_detection", mapOf("error_type" to e::class.simpleName))
            UNDETERMINED
        }
    }

    /**
     * The app module does not depend on Jsoup, and language detection only needs letters.
     */
    private fun plainText(html: String): String = html
        .replace(TAG_REGEX, " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .trim()

    companion object {
        const val UNDETERMINED = "und"
        private const val MAX_CHARACTERS = 2000
        private val TAG_REGEX = Regex("<[^>]*>")
    }
}
