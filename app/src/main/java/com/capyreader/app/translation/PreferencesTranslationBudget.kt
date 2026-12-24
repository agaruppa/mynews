package com.capyreader.app.translation

import com.capyreader.app.preferences.AppPreferences
import com.jocmp.capy.translation.TranslationBudget
import java.time.LocalDate

/**
 * Counts characters of source text sent to a provider in [AppPreferences], resetting the counter
 * when the local date changes.
 *
 * The counter has keys of its own (`translation_characters_today` / `translation_characters_day`):
 * the old request counters are left where they are and never read as characters, so an owner who
 * still has "5" stored from 0.5.19 does not wake up with an allowance of five characters.
 */
class PreferencesTranslationBudget(
    private val appPreferences: AppPreferences,
    private val today: () -> LocalDate = { LocalDate.now() },
) : TranslationBudget {
    override fun limit(): Int = appPreferences.translationDailyLimit.get()

    override fun consumed(): Int = synchronized(LOCK) {
        rollOver()
        appPreferences.translationCharactersToday.get()
    }

    /**
     * 0.5.36: the counter is read, checked and written under one lock, and a batch that would cross
     * the limit is refused instead of being allowed to overspend it.
     *
     * Two passes run at the same time in this app — the headline pass after a refresh and the article
     * the reader opened (0.5.36 sends several requests of one article in parallel too) — and the old
     * read-modify-write lost their increments between the read and the write: the allowance printed
     * on the screen and the text that really left the phone did not agree. A batch that crossed the
     * limit used to be admitted as well (99 900 spent of 100 000, a batch of 6 000 went out): the
     * check was `used >= limit`, not `used + chars > limit`.
     *
     * The counter is still one per day for every engine ([AppPreferences.translationCharactersToday]):
     * the owner's allowance is about how much text a day may leave the phone, and the Google and the
     * chat-model engine are the same phone, the same day, the same limit. The keys and their meaning
     * are unchanged, so the number shown in the settings and the number in the journal are the ones
     * they always were.
     */
    override fun tryConsume(chars: Int): Boolean = synchronized(LOCK) {
        rollOver()

        val used = appPreferences.translationCharactersToday.get()
        val limit = limit()
        val spend = chars.coerceAtLeast(0)

        if (limit > 0 && used + spend > limit) {
            return false
        }

        appPreferences.translationCharactersToday.set(used + spend)

        return true
    }

    private companion object {
        /**
         * One lock for the whole process: the budget is a single object in Koin, but a test or a
         * second engine list may build another one over the same preferences, and the counter they
         * share is what has to be safe, not the object.
         */
        val LOCK = Any()
    }

    private fun rollOver() {
        val day = today().toString()

        if (appPreferences.translationCharactersDay.get() != day) {
            appPreferences.translationCharactersDay.set(day)
            appPreferences.translationCharactersToday.set(0)
        }
    }
}
