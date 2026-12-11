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

    override fun consumed(): Int {
        rollOver()
        return appPreferences.translationCharactersToday.get()
    }

    override fun tryConsume(chars: Int): Boolean {
        rollOver()

        val used = appPreferences.translationCharactersToday.get()
        val limit = limit()

        if (limit > 0 && used >= limit) {
            return false
        }

        appPreferences.translationCharactersToday.set(used + chars.coerceAtLeast(0))

        return true
    }

    private fun rollOver() {
        val day = today().toString()

        if (appPreferences.translationCharactersDay.get() != day) {
            appPreferences.translationCharactersDay.set(day)
            appPreferences.translationCharactersToday.set(0)
        }
    }
}
