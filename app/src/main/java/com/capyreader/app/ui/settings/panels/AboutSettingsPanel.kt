package com.capyreader.app.ui.settings.panels

import android.content.ClipData
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.capyreader.app.BuildConfig.VERSION_NAME
import com.capyreader.app.R
import com.capyreader.app.ui.LocalLinkOpener
import com.capyreader.app.ui.components.FormSection
import com.capyreader.app.ui.theme.CapyTheme
import kotlinx.coroutines.launch

@Composable
fun AboutSettingsPanel() {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val linkOpener = LocalLinkOpener.current
    val copyVersionToClipboard = {
        scope.launch {
            clipboard.setClipEntry(
                ClipEntry(ClipData.newPlainText("", "$APP_NAME $VERSION_NAME"))
            )
        }
    }

    var document by remember { mutableStateOf<String?>(null) }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.verticalScroll(rememberScrollState()),
    ) {
        FormSection(title = stringResource(R.string.settings_section_version)) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        copyVersionToClipboard()
                    }
            ) {
                Text(
                    text = VERSION_NAME,
                    modifier = Modifier
                        .padding(16.dp)
                )
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = stringResource(
                        R.string.settings_option_copy_version
                    ),
                    modifier = Modifier
                        .padding(end = 16.dp)
                )
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        FormSection(title = stringResource(R.string.settings_about_license_title)) {
            Text(
                text = stringResource(R.string.settings_about_license_value),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { linkOpener.open(Uri.parse(LICENSE_URL)) }
                    .padding(16.dp)
            )
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Text(
            text = stringResource(R.string.settings_about_attribution),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        FormSection(title = stringResource(R.string.settings_about_notice_title)) {
            Text(
                text = readAsset(context, NOTICE_ASSET),
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Text(
            text = stringResource(R.string.settings_about_changelog_title),
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    document = readAsset(context, CHANGELOG_ASSET)
                }
                .padding(16.dp)
        )
        Spacer(Modifier.height(16.dp))
    }

    document?.let { text ->
        AlertDialog(
            onDismissRequest = { document = null },
            confirmButton = {
                TextButton(onClick = { document = null }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            text = {
                Text(
                    text = text,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2000,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
        )
    }
}

private fun readAsset(context: Context, name: String): String {
    return try {
        context.assets.open(name).bufferedReader().use { it.readText() }
    } catch (e: Throwable) {
        ""
    }
}

private const val APP_NAME = "My News"

private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"

private const val NOTICE_ASSET = "NOTICE.txt"

private const val CHANGELOG_ASSET = "CHANGELOG.txt"

@Preview
@Composable
private fun AboutSettingsPanelPreview() {
    CapyTheme {
        AboutSettingsPanel()
    }
}
