package com.jocmp.capy.persistence

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import com.jocmp.capy.common.withIOContext
import com.jocmp.capy.db.Database
import com.jocmp.capy.translation.TranslationSegmentStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow

/** One row of the cache: the text it holds and why it holds it. */
data class CachedSegment(
    val translatedHTML: String,
    val status: TranslationSegmentStatus = TranslationSegmentStatus.OK,
)

/** One segment a pass wants to write, with the reason the row exists. */
data class NewSegment(
    val sourceHash: String,
    val translatedHTML: String,
    val status: TranslationSegmentStatus = TranslationSegmentStatus.OK,
)

/**
 * Cache of translated HTML blocks, keyed by the hash of the source block, the target language and
 * the engine. A cache hit costs no provider request, and two engines never overwrite each other's
 * answers: an on-device translation and a chat-model translation of the same block are two rows.
 *
 * A row also says why it holds what it holds ([TranslationSegmentStatus]): a block already in the
 * target language and a block an engine cannot translate are both cached, so neither the language
 * detector nor the engine is asked about that block again.
 */
class TranslationRecords(private val database: Database) {

    /** The translated text of every block the cache knows, whatever its status asks for. */
    suspend fun findByHashes(
        sourceHashes: List<String>,
        targetLanguage: String,
        engine: String,
    ): Map<String, String> = findSegments(
        sourceHashes = sourceHashes,
        targetLanguage = targetLanguage,
        engine = engine,
    ).mapValues { (_, cached) -> cached.translatedHTML }

    /**
     * The blocks the cache knows for this language and engine, with the status that decides what the
     * caller does with them: [TranslationSegmentStatus.OK] is a hit, the other two are a decision
     * not to translate the block at all.
     */
    suspend fun findSegments(
        sourceHashes: List<String>,
        targetLanguage: String,
        engine: String,
    ): Map<String, CachedSegment> = withIOContext {
        if (sourceHashes.isEmpty()) {
            return@withIOContext emptyMap()
        }

        queries
            .findByHashes(
                sourceHashes = sourceHashes,
                targetLanguage = targetLanguage,
                engine = engine,
            )
            .executeAsList()
            .associate { row ->
                row.source_hash to CachedSegment(
                    translatedHTML = row.translated_html,
                    status = TranslationSegmentStatus.fromDatabase(row.status),
                )
            }
    }

    /**
     * A hit from any engine, [preferredEngine] first. The article list shows a headline translated
     * by whichever engine reached it first — the load pass runs on the on-device engine even when
     * the reader was set to the chat model.
     *
     * 0.5.38: only a row that really holds a translation counts ([TranslationSegmentStatus.OK]).
     * A row written down as "already in the target language" (or as untranslatable by an engine)
     * carries the source text itself, and the list used to draw it as though it were the
     * translation: the row looked translated and stayed in its own language for good. Such a row
     * is not an answer to "show me the translated headline" — the line stays missing, the list says
     * so ([hasMissing]) and a pass is asked for.
     */
    suspend fun findByHashesAnyEngine(
        sourceHashes: List<String>,
        targetLanguage: String,
        preferredEngine: String,
    ): Map<String, String> = withIOContext {
        if (sourceHashes.isEmpty()) {
            return@withIOContext emptyMap()
        }

        val chosen = mutableMapOf<String, Pair<String, String>>()

        queries
            .findAnyByHashes(sourceHashes = sourceHashes, targetLanguage = targetLanguage)
            .executeAsList()
            .forEach { row ->
                if (TranslationSegmentStatus.fromDatabase(row.status) != TranslationSegmentStatus.OK) {
                    return@forEach
                }

                val current = chosen[row.source_hash]

                if (current == null || (row.engine == preferredEngine && current.first != preferredEngine)) {
                    chosen[row.source_hash] = row.engine to row.translated_html
                }
            }

        chosen.mapValues { (_, value) -> value.second }
    }

    /**
     * 0.5.38: drops one row of the cache. Used to take back a row that says "already in the target
     * language" for a line whose own letters prove the opposite (a Latin headline written down as
     * Russian): such a row is a wrong verdict, and left in place it freezes the line for good —
     * every later pass reads it and sends nothing.
     */
    suspend fun deleteSegment(
        sourceHash: String,
        targetLanguage: String,
        engine: String,
    ) = withIOContext {
        queries.deleteSegment(
            sourceHash = sourceHash,
            targetLanguage = targetLanguage,
            engine = engine,
        )
    }

    /** Moves whenever a block is stored or dropped: the list re-reads its translated titles on it. */
    fun countSegments(): Flow<Long> = queries
        .countSegments()
        .asFlow()
        .mapToOne(Dispatchers.IO)

    /**
     * Moves whenever a block is stored or dropped, without counting the table: the newest row's
     * timestamp comes straight from the created_at index.
     */
    fun cacheVersion(): Flow<Long> = queries
        .segmentsVersion()
        .asFlow()
        .mapToOne(Dispatchers.IO)

    suspend fun upsert(
        sourceHash: String,
        targetLanguage: String,
        articleID: String,
        translatedHTML: String,
        engine: String,
        status: TranslationSegmentStatus = TranslationSegmentStatus.OK,
        createdAt: Long = System.currentTimeMillis(),
    ) = withIOContext {
        queries.upsert(
            sourceHash = sourceHash,
            targetLanguage = targetLanguage,
            articleID = articleID,
            translatedHTML = translatedHTML,
            engine = engine,
            createdAt = createdAt,
            status = status.storedValue,
        )
    }

    /**
     * Writes the rows of one pass in one transaction: either every block it settled lands together
     * or none of them does, so a cache read never sees half a pass.
     */
    suspend fun upsertAll(
        targetLanguage: String,
        articleID: String,
        engine: String,
        segments: List<NewSegment>,
        createdAt: Long = System.currentTimeMillis(),
    ) = withIOContext {
        if (segments.isEmpty()) {
            return@withIOContext
        }

        database.transaction {
            segments.forEach { segment ->
                queries.upsert(
                    sourceHash = segment.sourceHash,
                    targetLanguage = targetLanguage,
                    articleID = articleID,
                    translatedHTML = segment.translatedHTML,
                    engine = engine,
                    createdAt = createdAt,
                    status = segment.status.storedValue,
                )
            }
        }
    }

    suspend fun countByArticle(articleID: String): Long = withIOContext {
        queries.countByArticle(articleID = articleID).executeAsOne()
    }

    /** Cached blocks in total, for the daily snapshot. */
    suspend fun countAll(): Long = withIOContext {
        queries.countAll().executeAsOne()
    }

    /** Articles that have at least one cached block, for the daily snapshot. */
    suspend fun countArticles(): Long = withIOContext {
        queries.countArticles().executeAsOne()
    }

    /**
     * Deletes cached translations created before [before], oldest first, in batches so a long cache
     * never holds a write transaction. Segments of starred articles are kept: the user marked those
     * to keep.
     */
    suspend fun deleteOlderThan(before: Long, batchSize: Long = BATCH_SIZE): Long =
        withIOContext {
            var deleted = 0L

            while (true) {
                val batch = queries
                    .deleteOlderThan(before = before, limit = batchSize)
                    .value

                deleted += batch

                if (batch < batchSize) {
                    break
                }
            }

            deleted
        }

    /** 0.5.40: rows of the cache by their status — how many are real translations, how many are not. */
    suspend fun countByStatus(): Map<TranslationSegmentStatus, Long> = withIOContext {
        queries
            .countByStatus()
            .executeAsList()
            .mapNotNull { row ->
                val status = TranslationSegmentStatus.fromDatabase(row.status)

                row.total?.let { total -> status to total }
            }
            .toMap()
    }

    /** 0.5.40: the oldest and newest stamp in the cache — 0 when it is empty. */
    suspend fun oldestCreatedAt(): Long = withIOContext {
        queries.oldestCreatedAt().executeAsOne()
    }

    suspend fun newestCreatedAt(): Long = withIOContext {
        queries.newestCreatedAt().executeAsOne()
    }

    /** 0.5.40: drops every row of the cache. The cache rebuilds itself on the next pass. */
    suspend fun deleteAll(): Long = withIOContext { queries.deleteAll().value }

    /** 0.5.40: drops the rows that hold no translation (`SAME_LANGUAGE`, `UNSUPPORTED`). */
    suspend fun deleteByStatus(status: TranslationSegmentStatus): Long = withIOContext {
        queries.deleteByStatus(status = status.storedValue).value
    }

    suspend fun totalBytes(): Long = withIOContext {
        queries.totalBytes().executeAsOne()
    }

    private val queries
        get() = database.translation_segmentsQueries

    private companion object {
        const val BATCH_SIZE = 500L
    }
}
