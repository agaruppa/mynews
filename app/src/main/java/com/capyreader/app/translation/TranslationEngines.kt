package com.capyreader.app.translation

import com.capyreader.app.preferences.TranslationEngineMode
import com.capyreader.app.preferences.TranslationEngineOption
import com.jocmp.capy.translation.TranslationEngine

/**
 * 0.5.40: which engine the feed — the headlines and the excerpts the list draws — really translates
 * with, given the mode and the two stored answers.
 *
 * In [TranslationEngineMode.SINGLE] there is one engine and the screen shows one row, the article
 * one; a feed answer left over from an earlier MIXED choice (or a key that was never stored at all,
 * which reads as the build's default — Google) must not win over it. This is a plain function on
 * purpose: the defect it fixes is a rule about two stored values, and a rule with no Android in it
 * is a rule a JVM test can hold.
 */
fun feedEngineInMode(
    mode: TranslationEngineMode,
    feed: TranslationEngineOption?,
    article: TranslationEngineOption?,
): TranslationEngineOption? = when (mode) {
    TranslationEngineMode.SINGLE -> article ?: feed
    TranslationEngineMode.MIXED -> feed
}

/**
 * M12: the translation engines this build actually has. Only the ones bound in dependency
 * injection are offered, so a build without an on-device engine never shows it in the picker and
 * never falls back to it — the free build keeps saying "neural network" and "manually" only.
 */
class TranslationEngines(engines: List<TranslationEngine>) {
    private val byTag: Map<String, TranslationEngine> = engines.associateBy { it.engineTag }

    /**
     * Engine ids the owner may pick, in the picker's order. "Manually" is not among them: the
     * reader no longer offers the Google Translate window, so there is no engine to pick for it.
     */
    val available: List<TranslationEngineOption>
        get() = TranslationEngineOption.entries.filter { option -> byTag.containsKey(option.id) }

    /**
     * What a build that never picked an engine translates with: Google, which needs no key and no
     * account. A build without it falls back to the on-device engine, then to the chat model, so the
     * default can never point at an engine this build lacks.
     */
    val defaultOption: TranslationEngineOption
        get() = DEFAULT_ORDER.firstOrNull { option -> byTag.containsKey(option.id) }
            ?: TranslationEngineOption.LLM

    /** [stored] when the owner picked one, else [defaultOption]. */
    fun selectedOption(stored: TranslationEngineOption?): TranslationEngineOption =
        stored ?: defaultOption

    /**
     * The answer this build can really translate with: [option] when an engine carrying its id is
     * bound here, [defaultOption] otherwise. A dead value — "manual", or an engine a later build
     * dropped — is read through this, so a stored answer never means "translate with nothing".
     */
    fun resolve(option: TranslationEngineOption): TranslationEngineOption =
        if (byTag.containsKey(option.id)) option else defaultOption

    /** Null only when this build lacks [defaultOption] too. */
    fun engineFor(option: TranslationEngineOption): TranslationEngine? = byTag[resolve(option).id]

    /**
     * The order a translation pass tries engines in, [option] first: the engine the owner picked,
     * then the other online engine of the pair, then the on-device one. Engines this build does not
     * have are left out, so the chain is always something the app can really run.
     */
    fun chain(option: TranslationEngineOption): List<Pair<TranslationEngineOption, TranslationEngine>> =
        order(resolve(option)).mapNotNull { candidate ->
            byTag[candidate.id]?.let { engine -> candidate to engine }
        }

    private fun order(resolved: TranslationEngineOption): List<TranslationEngineOption> = when (resolved) {
        TranslationEngineOption.GOOGLE -> listOf(
            TranslationEngineOption.GOOGLE,
            TranslationEngineOption.LLM,
            TranslationEngineOption.MLKIT,
        )

        TranslationEngineOption.LLM -> listOf(
            TranslationEngineOption.LLM,
            TranslationEngineOption.GOOGLE,
            TranslationEngineOption.MLKIT,
        )

        TranslationEngineOption.MLKIT -> listOf(
            TranslationEngineOption.MLKIT,
            TranslationEngineOption.GOOGLE,
            TranslationEngineOption.LLM,
        )

        TranslationEngineOption.MANUAL -> DEFAULT_ORDER
    }

    private companion object {
        /** What a build with no stored answer translates with, best first. */
        val DEFAULT_ORDER = listOf(
            TranslationEngineOption.GOOGLE,
            TranslationEngineOption.MLKIT,
            TranslationEngineOption.LLM,
        )
    }
}
