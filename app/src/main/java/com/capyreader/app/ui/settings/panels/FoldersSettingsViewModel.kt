package com.capyreader.app.ui.settings.panels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jocmp.capy.Account
import com.jocmp.capy.EditFeedFormEntry
import com.jocmp.capy.Feed
import com.jocmp.capy.Folder
import com.jocmp.capy.common.launchIO
import kotlinx.coroutines.flow.Flow

/**
 * Reads and edits the account's folders from Settings.
 *
 * A folder exists only while at least one feed is tagged with its name, so
 * every write goes through the same path the Edit Feed form uses:
 * `Account.editFeed` with that feed's complete list of folder names.
 */
class FoldersSettingsViewModel(
    private val account: Account,
) : ViewModel() {
    val folders: Flow<List<Folder>> = account.folders

    val feeds: Flow<List<Feed>> = account.allFeeds

    val supportsMultipleFolders: Boolean = account.supportsMultiFolderFeeds

    /** feedID → names of the folders that feed is currently tagged with. */
    fun assignedFolderTitles(folders: List<Folder>): Map<String, Set<String>> {
        val titles = mutableMapOf<String, MutableSet<String>>()

        folders.forEach { folder ->
            folder.feeds.forEach { feed ->
                titles.getOrPut(feed.id) { mutableSetOf() }.add(folder.title)
            }
        }

        return titles
    }

    fun createFolder(
        title: String,
        selectedFeeds: List<Feed>,
        assigned: Map<String, Set<String>>,
        completion: (result: Result<Unit>) -> Unit,
    ) {
        write(
            feeds = selectedFeeds,
            assigned = assigned,
            transform = { titles -> titles + title },
            completion = completion,
        )
    }

    fun setFeedFolder(
        feed: Feed,
        assignedTitles: Set<String>,
        folderTitle: String,
        isInFolder: Boolean,
        completion: (result: Result<Unit>) -> Unit,
    ) {
        write(
            feeds = listOf(feed),
            assigned = mapOf(feed.id to assignedTitles),
            transform = { titles ->
                if (isInFolder) titles + folderTitle else titles - folderTitle
            },
            completion = completion,
        )
    }

    fun removeFolder(
        folderTitle: String,
        completion: (result: Result<Unit>) -> Unit,
    ) {
        viewModelScope.launchIO {
            completion(account.removeFolder(folderTitle))
        }
    }

    private fun write(
        feeds: List<Feed>,
        assigned: Map<String, Set<String>>,
        transform: (Set<String>) -> Set<String>,
        completion: (result: Result<Unit>) -> Unit,
    ) {
        viewModelScope.launchIO {
            val failure = feeds.firstNotNullOfOrNull { feed ->
                val updated = transform(assigned[feed.id].orEmpty())

                val folderTitles = if (supportsMultipleFolders) {
                    updated.toList()
                } else {
                    updated.take(1)
                }

                account.editFeed(
                    EditFeedFormEntry(
                        feedID = feed.id,
                        title = feed.title,
                        folderTitles = folderTitles,
                    )
                ).exceptionOrNull()
            }

            if (failure == null) {
                completion(Result.success(Unit))
            } else {
                completion(Result.failure(failure))
            }
        }
    }
}
