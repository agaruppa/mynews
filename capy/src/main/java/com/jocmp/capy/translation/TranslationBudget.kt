package com.jocmp.capy.translation

/**
 * Daily allowance for translation engines, counted in characters of source text sent to a provider:
 * the owner's limit is about how much text a day may go out, not how many round trips it takes.
 *
 * Only the text of the blocks that are really sent is counted — a block the cache already holds
 * costs nothing, and the on-device engine and "show the original" spend nothing at all.
 */
interface TranslationBudget {
    /**
     * Characters per local day. Zero means "no limit".
     */
    fun limit(): Int

    /**
     * Characters already spent today (resets at local midnight).
     */
    fun consumed(): Int

    /**
     * Spends [chars] of source text for the batch about to be sent. Returns false when the daily
     * allowance is exhausted, in which case nothing may leave the phone. Nothing is handed back:
     * a request that was sent was sent.
     */
    fun tryConsume(chars: Int): Boolean
}

/**
 * A budget that never refuses and never counts: the default for an engine built without a counter
 * (tests, a build with no settings behind it).
 */
object UnlimitedTranslationBudget : TranslationBudget {
    override fun limit(): Int = 0

    override fun consumed(): Int = 0

    override fun tryConsume(chars: Int): Boolean = true
}
