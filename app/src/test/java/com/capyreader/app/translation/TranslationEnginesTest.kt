package com.capyreader.app.translation

import com.capyreader.app.preferences.TranslationEngineOption
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 0.5.20: Google is what a build translates with when nothing is picked — it needs no key and no
 * account — and the chain of a pass starts with it. A stored answer this build cannot translate with
 * is still read as the engine that does the work, never migrated, never "nothing".
 */
class TranslationEnginesTest {
    @Test
    fun `a stored manual is read as google when this build has it`() {
        val engines = TranslationEngines(listOf(engine("google"), engine("mlkit")))

        assertEquals(TranslationEngineOption.GOOGLE, engines.resolve(TranslationEngineOption.MANUAL))
        assertNotNull(engines.engineFor(TranslationEngineOption.MANUAL))
        assertEquals("google", engines.engineFor(TranslationEngineOption.MANUAL)?.engineTag)
    }

    @Test
    fun `the default of a build with google is google`() {
        val engines = TranslationEngines(listOf(engine("google"), engine("llm"), engine("mlkit")))

        assertEquals(TranslationEngineOption.GOOGLE, engines.defaultOption)
        assertEquals(TranslationEngineOption.GOOGLE, engines.selectedOption(null))
    }

    @Test
    fun `an engine this build does not have is read as the default one`() {
        // A build without any online engine: its default is the one it does have.
        val engines = TranslationEngines(listOf(engine("mlkit")))

        assertEquals(TranslationEngineOption.MLKIT, engines.defaultOption)
        assertEquals(TranslationEngineOption.MLKIT, engines.resolve(TranslationEngineOption.MANUAL))
        assertEquals(TranslationEngineOption.MLKIT, engines.resolve(TranslationEngineOption.GOOGLE))
    }

    @Test
    fun `the chain of a picked google is google then the model then the device`() {
        val engines = TranslationEngines(listOf(engine("google"), engine("llm"), engine("mlkit")))

        assertEquals(
            listOf("google", "llm", "mlkit"),
            engines.chain(TranslationEngineOption.GOOGLE).map { it.first.id },
        )
    }

    @Test
    fun `the chain of a picked model is the model then google then the device`() {
        val engines = TranslationEngines(listOf(engine("google"), engine("llm"), engine("mlkit")))

        assertEquals(
            listOf("llm", "google", "mlkit"),
            engines.chain(TranslationEngineOption.LLM).map { it.first.id },
        )
    }

    @Test
    fun `the chain leaves out engines this build does not have`() {
        val engines = TranslationEngines(listOf(engine("llm")))

        assertEquals(listOf("llm"), engines.chain(TranslationEngineOption.GOOGLE).map { it.first.id })
    }

    @Test
    fun `an engine that is bound is itself`() {
        val engines = TranslationEngines(listOf(engine("google"), engine("mlkit")))

        assertEquals(TranslationEngineOption.GOOGLE, engines.resolve(TranslationEngineOption.GOOGLE))
        assertEquals(TranslationEngineOption.MLKIT, engines.resolve(TranslationEngineOption.MLKIT))
        assertEquals("google", engines.engineFor(TranslationEngineOption.GOOGLE)?.engineTag)
    }

    @Test
    fun `nothing is left of a dead answer only when the default engine is missing too`() {
        val engines = TranslationEngines(emptyList())

        assertNull(engines.engineFor(TranslationEngineOption.MANUAL))
        assertEquals(emptyList<TranslationEngine>(), engines.chain(TranslationEngineOption.MANUAL).map { it.second })
    }

    private fun engine(tag: String): TranslationEngine = object : TranslationEngine {
        override val engineTag: String
            get() = tag

        override suspend fun translate(request: TranslationRequest) = TranslationResult(
            html = request.html,
            title = request.title,
            translated = 0,
            total = 0,
        )
    }
}
