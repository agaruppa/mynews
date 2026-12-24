package com.jocmp.capy.articles

/**
 * 0.5.58: what the article clean-up is allowed to take out, as the owner chose it in
 * Settings → «Очистка статей».
 *
 * One object, read once per article and carried through the whole path: the reader flattens the
 * body with it and the translation engines cut the body into segments with the same one, so what
 * the reader sees and what the translator is asked about are the same article.
 *
 * [enabled] is the master switch: off means the body goes through untouched — no rules at all,
 * not even the exact advertising markers.
 *
 * Every flag is on by default: a fresh install, and an install that never opened the panel, cleans
 * the article the same way 0.5.42 did and then some.
 */
data class CleanupOptions(
    val enabled: Boolean = true,
    /** «Поделиться»: share buttons and the social row under an article. */
    val share: Boolean = true,
    /** «Подписки и промо»: subscribe, newsletter, donation and promo boxes. */
    val subscribe: Boolean = true,
    /** «Читайте также»: related, recommended, "more from" teasers. */
    val related: Boolean = true,
    /** «Навигация и cookie-баннеры»: menus, breadcrumbs, pagination, cookie and consent bars. */
    val navigation: Boolean = true,
    /** «Короткие блоки»: a stub of a block with no paragraph, no link and no picture in it. */
    val shortBlocks: Boolean = true,
) {
    companion object {
        /** Everything on: what a fresh install cleans with. */
        val DEFAULT = CleanupOptions()

        /** Nothing at all: the body is left exactly as the feed or the site wrote it. */
        val OFF = CleanupOptions(enabled = false)
    }
}
