package com.capyreader.app.refresher

import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.translation.TitlePassReportText
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.logging.CapyLog

/**
 * Whether a refresh translates the headlines of the list.
 *
 * The translation mode says when the *body* of an article is translated. The two lines a list row
 * draws — the headline and the excerpt under it — are short and cheap, so they are translated after
 * a refresh in every mode but one: "never" is the owner asking for nothing to be translated at all,
 * and it stops this pass exactly as it stops the body. Before this rule the pass asked the body
 * answer ([AppPreferences.translationAutoPass], true for "in the background" alone), so "on open"
 * and "on the button" never translated a headline and had no button to do it with.
 */
fun shouldTranslateTitles(trigger: TranslationTrigger): Boolean = trigger != TranslationTrigger.NEVER

/**
 * P7: the one rule that decides whether a pass over the headlines starts after a refresh, and the
 * one place every refresh path asks — the planned one ([RefreshFeedsWorker]), the manual one
 * (button and pull-to-refresh) and "important news" ([BreakingNewsRefresher]). Three separate copies
 * of the rule is how a path gets forgotten.
 *
 * What is translated is what P1 says: the feed engine. Only "never" stops the pass and only "manual"
 * (the engine that translates by hand) has nothing to run. The on-device engine needs no key; the
 * chat model does, and the key is asked for when — and only when — the chat model really is the
 * engine of this pass.
 *
 * The model of the on-device engine is downloaded on Wi-Fi and only there. While the download is
 * still pending and the device is on mobile data, nothing is queued: a pass every fifteen minutes
 * would hit the network for nothing and fail the same way every time. It waits, and says so — the
 * caller turns [TitlePassOutcome.WAITING_MODEL] into a message the owner actually sees.
 */
class TitleTranslationQueue(
    private val appPreferences: AppPreferences,
    private val engines: TranslationEngines,
    private val aiKeyStore: AiKeyStorage,
    private val isOnWifi: () -> Boolean,
    private val enqueue: () -> Unit,
) {
    /**
     * One pass, one journal line: `queued=true|false why=<word>`. The word is the reason the owner
     * reads in the file log, so it names it instead of repeating an internal enum name.
     */
    fun afterRefresh(): TitlePassOutcome = outcome().also { outcome ->
        val queued = outcome == TitlePassOutcome.QUEUED

        if (queued) {
            enqueue()
        }

        // 0.5.39: the ask itself is written down, next to the pass report, so "the pass never ran"
        // and "the pass ran and found nothing" no longer look alike: the settings screen shows
        // when the list last asked for a pass and what the answer was.
        appPreferences.titleQueueReport.set(
            "title_queue " + TitlePassReportText.stampText() +
                " queued=" + queued + " why=" + outcome.logWord +
                " trigger=" + appPreferences.translationTrigger.get().id +
                " target=" + appPreferences.translationTargetLanguage.get()
        )

        CapyLog.info(
            "title_translation",
            mapOf("queued" to queued, "why" to outcome.logWord),
        )
    }

    /** The same rule without queueing anything: for the test and for the message of the screen. */
    fun outcome(): TitlePassOutcome {
        if (!shouldTranslateTitles(appPreferences.translationTrigger.get())) return TitlePassOutcome.OFF

        // The same shape as NO_KEY below: no target language picked, so no pass is queued and the
        // word of the journal says which answer is missing.
        if (appPreferences.translationTargetLanguage.get().isBlank()) return TitlePassOutcome.NO_TARGET

        val option = engines.selectedOption(appPreferences.storedFeedEngine)

        if (option == TranslationEngineOption.MANUAL) return TitlePassOutcome.MANUAL
        if (engines.engineFor(option) == null) return TitlePassOutcome.NO_ENGINE
        if (option == TranslationEngineOption.LLM && !aiKeyStore.hasKey) return TitlePassOutcome.NO_KEY

        if (option == TranslationEngineOption.MLKIT && waitingForModel()) {
            // The background path has no screen to talk to: the flag is what the list reads to say
            // the model has to be downloaded, so it is written here and not only by a failed pass.
            appPreferences.translationModelPending.set(true)

            return TitlePassOutcome.WAITING_MODEL
        }

        return TitlePassOutcome.QUEUED
    }

    /**
     * The model is not on the phone and the download needs Wi-Fi — decided from the model itself
     * ([AppPreferences.translationModelDownloaded], written after a pass that translated), not from
     * a flag only a failed pass could set. Before that, the first pass on a fresh install was queued
     * on mobile data, where the download waits for Wi-Fi until WorkManager gives up and the owner is
     * told nothing. On Wi-Fi the pass is queued: that is where the model is downloaded, once.
     */
    private fun waitingForModel(): Boolean =
        !isOnWifi() &&
            (!appPreferences.translationModelDownloaded.get() || appPreferences.translationModelPending.get())

}

/** Why a pass over the headlines was or was not queued. */
enum class TitlePassOutcome {
    /** The pass is queued. */
    QUEUED,

    /** "Never": there is no pass at all. */
    OFF,

    /** "Manually": the owner translates by hand, a refresh queues nothing. */
    MANUAL,

    /** The engine picked is not in this build. */
    NO_ENGINE,

    /** The chat model is the engine and no key is stored. */
    NO_KEY,

    /**
     * No target language was picked: an empty setting is not "the system language". The queue names
     * it and queues nothing; a pass that runs anyway names it and sends nothing.
     */
    NO_TARGET,

    /** The on-device model is not downloaded and the download waits for Wi-Fi. */
    WAITING_MODEL,

    /** The pass ran and the list had no line to translate. */
    NO_TITLES,
    ;

    /**
     * The word the journal shows next to `queued`. The vocabulary is closed on purpose — OFF, NO_KEY,
     * NO_TARGET, NO_TITLES and ENGINE_UNAVAILABLE — so a log line can be read without knowing the
     * enum: no target language, an engine that translates by hand, an engine this build lacks and a
     * model still waiting for Wi-Fi all mean the same thing to the reader, that no engine can run
     * right now.
     */
    val logWord: String
        get() = when (this) {
            QUEUED -> "QUEUED"
            OFF -> "OFF"
            NO_KEY -> "NO_KEY"
            NO_TARGET -> "NO_TARGET"
            NO_TITLES -> "NO_TITLES"
            MANUAL, NO_ENGINE, WAITING_MODEL -> "ENGINE_UNAVAILABLE"
        }
}
