package com.capyreader.app.preferences

import com.capyreader.app.ui.articles.NoteFilterSettings
import com.capyreader.app.ui.articles.NoteFilterStore
import com.capyreader.app.ui.articles.ShortNoteThreshold

/**
 * The note filter kept in [AppPreferences]: the settings switches and the article menu both read
 * and write here, so there is one state and no second copy.
 */
class PreferenceNoteFilterStore(private val preferences: AppPreferences) : NoteFilterStore {
    private val options
        get() = preferences.articleListOptions

    override fun read(): NoteFilterSettings = NoteFilterSettings(
        hideWithoutText = options.hideTextlessNotes.get(),
        hideShort = options.hideShortNotes.get(),
        threshold = ShortNoteThreshold.fromLength(options.shortNoteThreshold.get()),
    )

    override fun write(settings: NoteFilterSettings) {
        options.hideTextlessNotes.set(settings.hideWithoutText)
        options.hideShortNotes.set(settings.hideShort)
        options.shortNoteThreshold.set(settings.threshold.length)
    }
}
