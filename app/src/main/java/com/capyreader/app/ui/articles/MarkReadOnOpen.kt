package com.capyreader.app.ui.articles

import com.capyreader.app.R

/**
 * When opening an article marks it read.
 *
 * Opening a page used to be the same thing as reading it: the reader wrote the status before the
 * content was even laid out, so a mistap consumed an article. The mode is a setting now, and the
 * default keeps the article unread until the owner says otherwise.
 */
enum class MarkReadOnOpen {
    /** Write the status as soon as the reader opens the article (the old behaviour). */
    IMMEDIATELY,

    /** Write the status once the end of the article has been on screen. */
    AFTER_SCROLL,

    /** Never write the status on open: only the explicit "mark as read" action does. */
    MANUAL;

    val translationKey: Int
        get() = when (this) {
            IMMEDIATELY -> R.string.mark_read_on_open_immediately
            AFTER_SCROLL -> R.string.mark_read_on_open_after_scroll
            MANUAL -> R.string.mark_read_on_open_manual
        }

    companion object {
        val default
            get() = MANUAL
    }
}
