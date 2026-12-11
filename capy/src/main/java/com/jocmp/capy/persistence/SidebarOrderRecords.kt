package com.jocmp.capy.persistence

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.jocmp.capy.common.withIOContext
import com.jocmp.capy.db.Database
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The order the owner gave the sidebar: feeds and folders, locally only.
 *
 * The table is written by nothing but [setOrder]/[move]/[deleteByKeys] — no account delegate
 * (Feedbin, Reader, Miniflux, local) knows it exists, so a refresh or a re-sync cannot reorder or
 * clear it. A key that has no row keeps the alphabetical fallback (see `Account.folders`/`feeds`).
 */
internal class SidebarOrderRecords(private val database: Database) {
    /** Every stored position, keyed by `feed:<id>` / `folder:<title>`, so it can drive a flow. */
    fun all(): Flow<Map<String, Long>> = queries
        .all()
        .asFlow()
        .mapToList(Dispatchers.IO)
        .map { rows -> rows.associate { it.item_key to it.position } }

    suspend fun positions(): Map<String, Long> = withIOContext {
        queries.all().executeAsList().associate { it.item_key to it.position }
    }

    suspend fun setOrder(itemKeys: List<String>) = withIOContext {
        if (itemKeys.isEmpty()) return@withIOContext

        database.transaction {
            itemKeys.forEachIndexed { position, itemKey ->
                queries.upsert(itemKey = itemKey, position = position.toLong())
            }
        }
    }

    suspend fun deleteByKeys(itemKeys: List<String>) = withIOContext {
        if (itemKeys.isEmpty()) return@withIOContext

        queries.deleteByKeys(itemKeys)
    }

    /**
     * Moves [itemKey] by [delta] places among [siblings], which must already be in display order.
     * The whole sibling group is rewritten to 0..n-1, so a group that was never reordered gets
     * positions on its first move and the neighbours keep their relative order. Returns false when
     * the move would leave the group (first item up, last item down).
     */
    suspend fun move(siblings: List<String>, itemKey: String, delta: Int): Boolean =
        withIOContext {
            val index = siblings.indexOf(itemKey)
            val target = index + delta

            if (index < 0 || target !in siblings.indices) return@withIOContext false

            val reordered = siblings.toMutableList().apply {
                add(target, removeAt(index))
            }

            setOrder(reordered)

            true
        }

    private val queries
        get() = database.sidebar_orderQueries
}
