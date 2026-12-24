package com.capyreader.app.ui.articles.feeds

import androidx.compose.runtime.compositionLocalOf

val LocalSavedSearchActions = compositionLocalOf { SavedSearchActions() }

data class SavedSearchActions(
    val toggleUnreadBadge: (id: String, show: Boolean) -> Unit = { _, _ -> },
    val delete: (id: String) -> Unit = {},
    val canDelete: Boolean = false,
)
