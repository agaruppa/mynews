package com.capyreader.app.ui.settings

import androidx.compose.runtime.Composable
import com.capyreader.app.ui.settings.panels.SettingsPanel

@Composable
fun SettingsScreen(
    onRemoveAccount: () -> Unit,
    onNavigateBack: () -> Unit,
    initialPanel: SettingsPanel? = null,
) {
    SettingsView(
        onNavigateBack = onNavigateBack,
        onRemoveAccount = onRemoveAccount,
        initialPanel = initialPanel,
    )
}
