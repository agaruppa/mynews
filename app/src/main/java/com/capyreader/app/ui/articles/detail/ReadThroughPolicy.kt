package com.capyreader.app.ui.articles.detail

internal fun shouldReportReadThrough(
    value: Int,
    max: Int,
    laidOut: Boolean,
    contentReady: Boolean,
    initiallyProgrammatic: Boolean,
    userProgress: Boolean,
): Boolean {
    if (!laidOut || !contentReady || max == Int.MAX_VALUE || value != max) return false
    return if (max == 0) !initiallyProgrammatic else userProgress
}
