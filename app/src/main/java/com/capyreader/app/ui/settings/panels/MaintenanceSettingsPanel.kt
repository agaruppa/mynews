package com.capyreader.app.ui.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import org.koin.androidx.compose.koinViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val BYTES_PER_MEGABYTE = 1024.0 * 1024.0

/**
 * Settings → Maintenance (M9): what My News keeps on the device, the storage limit and the article
 * retention window, the last pass, and the two one-tap actions.
 */
@Composable
fun MaintenanceSettingsPanel(viewModel: MaintenanceSettingsViewModel = koinViewModel()) {
    LaunchedEffect(Unit) { viewModel.refresh() }

    val limitMB = viewModel.storageLimitMB.toIntOrNull() ?: 0
    val usage = viewModel.usage

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.maintenance_storage_section),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )

        Text(
            text = if (limitMB == 0) {
                stringResource(
                    R.string.maintenance_storage_no_limit,
                    formatBytes(usage.totalBytes),
                )
            } else {
                stringResource(
                    R.string.maintenance_storage_usage,
                    formatBytes(usage.totalBytes),
                    formatBytes(limitMB.toLong() * BYTES_PER_MEGABYTE.toLong()),
                )
            },
            style = MaterialTheme.typography.bodyLarge,
        )

        Text(
            text = stringResource(
                R.string.maintenance_breakdown_database,
                formatBytes(usage.databaseBytes),
                formatBytes(usage.imagesBytes),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(
            text = stringResource(
                R.string.maintenance_breakdown_cache,
                formatBytes(usage.httpCacheBytes),
                formatBytes(usage.otherCacheBytes),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(
            text = stringResource(
                R.string.maintenance_breakdown_translations,
                formatBytes(usage.translationBytes),
                usage.articlesCount,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )

        HorizontalDivider()

        OutlinedTextField(
            value = viewModel.storageLimitMB,
            onValueChange = viewModel::onStorageLimitChange,
            label = { Text(stringResource(R.string.maintenance_limit_title)) },
            supportingText = { Text(stringResource(R.string.maintenance_limit_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = viewModel.articleRetentionDays,
            onValueChange = viewModel::onRetentionChange,
            label = { Text(stringResource(R.string.maintenance_retention_title)) },
            supportingText = { Text(stringResource(R.string.maintenance_retention_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = lastRunText(viewModel.lastRunAt, viewModel.lastFreedBytes),
            style = MaterialTheme.typography.bodyMedium,
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = viewModel::clearNow,
                enabled = !viewModel.isRunning,
            ) {
                Text(stringResource(R.string.maintenance_clear_now))
            }

            OutlinedButton(
                onClick = viewModel::compact,
                enabled = !viewModel.isRunning,
            ) {
                Text(stringResource(R.string.maintenance_compact))
            }

            if (viewModel.isRunning) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }

        viewModel.freedNow?.let { freed ->
            Text(
                text = stringResource(R.string.maintenance_freed, formatBytes(freed)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun lastRunText(lastRunAt: Long, freedBytes: Long): String {
    if (lastRunAt <= 0) {
        return stringResource(R.string.maintenance_last_run_never)
    }

    val formatter = remember {
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault())
    }
    val at = remember(lastRunAt) {
        Instant.ofEpochMilli(lastRunAt).atZone(ZoneId.systemDefault()).format(formatter)
    }

    return stringResource(R.string.maintenance_last_run, at, formatBytes(freedBytes))
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= BYTES_PER_MEGABYTE.toLong() ->
            String.format(Locale.getDefault(), "%.1f MB", bytes / BYTES_PER_MEGABYTE)

        bytes >= 1024L -> String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
