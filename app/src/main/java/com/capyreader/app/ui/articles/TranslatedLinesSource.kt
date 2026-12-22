package com.capyreader.app.ui.articles

import com.jocmp.capy.Article
import com.jocmp.capy.persistence.TranslationRecords
import com.jocmp.capy.translation.fragmentHash
import com.jocmp.capy.translation.translationTitle
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The cached translations of the two list lines, read out of `translation_segments` through the
 * existing [TranslationRecords] layer and keyed by the hash of the source text, the target language
 * and the engine — the same key the cache is written with, so a translation survives a restart of
 * the app and not only the session that stored it.
 *
 * A row is mapped line by line, and the same line is never asked about twice: the answers are held
 * until the cache moves (the caller passes a new [generation]) or the target language or engine
 * changes. The notification is the caller's business too — this class only reads.
 */
internal class TranslatedLinesSource(
    private val records: TranslationRecords,
    private val targetLanguage: () -> String,
    private val engine: () -> String,
) {
    private val mutex = Mutex()

    /**
     * 0.5.37: rows read since the cache last moved that the cache had no line for — a cheap sign
     * that the list still has headlines (or excerpts) to translate. Nothing is read from the
     * database here: the rows were looked up on their own way through [lines].
     */
    suspend fun hasMissing(): Boolean = mutex.withLock { absent.isNotEmpty() }
    private var loadedFor: String? = null
    private var loadedGeneration: Long? = null
    private val found = mutableMapOf<String, String>()
    private val absent = mutableSetOf<String>()

    /**
     * The translation of the headline and the excerpt of [article], or null when the cache has
     * neither. Both lines go to the cache in one call: a row costs one read, not two.
     */
    suspend fun lines(article: Article, generation: Long): TranslatedLines? = mutex.withLock {
        val language = targetLanguage()

        if (language.isBlank()) {
            return@withLock null
        }

        val engineID = engine()
        val key = "$language|$engineID"

        if (key != loadedFor || generation != loadedGeneration) {
            loadedFor = key
            loadedGeneration = generation
            found.clear()
            absent.clear()
        }

        val titleHash = article.title.takeIf { it.isNotBlank() }?.let(::fragmentHash)
        val summaryHash = article.summary.takeIf { it.isNotBlank() }?.let(::fragmentHash)
        val wanted = listOfNotNull(titleHash, summaryHash).filterNot { it in found || it in absent }

        if (wanted.isNotEmpty()) {
            val cached = records.findByHashesAnyEngine(
                sourceHashes = wanted,
                targetLanguage = language,
                preferredEngine = engineID,
            )

            wanted.forEach { hash ->
                val text = cached[hash]?.let(::translationTitle)?.takeIf { it.isNotBlank() }

                if (text != null) {
                    found[hash] = text
                } else {
                    absent += hash
                }
            }
        }

        val title = titleHash?.let(found::get).orEmpty()
        val summary = summaryHash?.let(found::get).orEmpty()

        if (title.isBlank() && summary.isBlank()) {
            null
        } else {
            TranslatedLines(title = title, summary = summary)
        }
    }
}
