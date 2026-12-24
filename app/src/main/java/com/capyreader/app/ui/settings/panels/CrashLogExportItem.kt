package com.capyreader.app.ui.settings.panels

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.capyreader.app.R
import com.capyreader.app.common.RowItem
import com.capyreader.app.logging.CrashLogExport
import com.capyreader.app.ui.components.SettingsRow
import com.capyreader.app.ui.theme.CapyTheme
import com.jocmp.capy.accounts.Source
import kotlinx.coroutines.launch

@Composable
fun CrashLogExportItem(
    source: Source,
    exception: Exception? = null,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val export = {
        coroutineScope.launch {
            CrashLogExport(context, source).export(exception)
        }
    }

    RowItem {
        SettingsRow(
            title = stringResource(R.string.crash_log_export_item_title),
            subtitle = stringResource(R.string.crash_log_export_item_subtitle),
            onClick = { export() },
        )
    }
}

@Preview
@Composable
private fun CrashScreenPreview() {
    CapyTheme() {
        CrashLogExportItem(source = Source.LOCAL, exception = RuntimeException("Dummy"))
    }
}
