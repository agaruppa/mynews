package com.capyreader.app.ui.articles

enum class RefreshSkipReason {
    Mobile,

    /** P7: the on-device model is not downloaded yet; the download waits for Wi-Fi. */
    ModelDownload,

    /** 0.5.50: a pass ended less than a minute ago — there is nothing to fetch yet. */
    AlreadyFresh,

    /** 0.5.50: a pass is running right now; the tap started nothing new, and the message says so. */
    AlreadyRunning,
}
