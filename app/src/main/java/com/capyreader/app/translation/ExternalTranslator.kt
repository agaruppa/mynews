package com.capyreader.app.translation

/**
 * The manual escape hatch: hand an article to an external web translator. Only called from the
 * "Open in Google Translate" toolbar action — translation through the owner's model never falls
 * back to it silently.
 */
interface ExternalTranslator {
    /**
     * Opens the web translation of [url] when the article has one. Without a URL [text] (the
     * article body) is copied to the clipboard and the translator page is opened, so the owner
     * pastes it in.
     */
    fun open(title: String, url: String?, text: String, targetLanguage: String)
}
