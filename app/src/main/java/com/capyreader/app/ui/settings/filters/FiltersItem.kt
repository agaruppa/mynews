package com.capyreader.app.ui.settings.filters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.ui.components.SettingsRow
import com.capyreader.app.ui.components.DialogCard

@Composable
fun FiltersItem() {
    val (isOpen, setOpen) = remember { mutableStateOf(false) }

    val dismiss = { setOpen(false) }

    RowItem {
        SettingsRow(
            title = stringResource(R.string.filters_title),
            subtitle = stringResource(R.string.filters_supporting_text),
            onClick = { setOpen(true) },
        )
    }

    if (isOpen) {
        val keywords = LocalFilterKeywords.current

        Dialog(onDismissRequest = dismiss) {
            DialogCard {
                FiltersView(
                    keywords = keywords.keywords,
                    onAdd = {
                        keywords.add(it)
                    },
                    onRemove = {
                        keywords.remove(it)
                    }
                )
            }
        }
    }
}
