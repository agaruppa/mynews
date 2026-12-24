package com.capyreader.app.ui.settings

import com.capyreader.app.ui.components.LocalSnackbarHost
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults.pinnedScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import com.capyreader.app.ui.isSinglePane
import com.capyreader.app.ui.settings.panels.SettingsPanel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPanelScaffold(
    panel: SettingsPanel,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    // One title size across the settings screens: the Material 3 small top app bar draws the
    // panel name in titleLarge (22 sp) instead of the 28 sp headline of a large bar.
    val scrollBehavior = pinnedScrollBehavior()
    val snackbarHost = remember { SnackbarHostState() }
    val inputModeManager = LocalInputModeManager.current

    CompositionLocalProvider(
        LocalSnackbarHost provides snackbarHost
    ) {
        Scaffold(
            modifier = Modifier
                .focusProperties { canFocus = inputModeManager.inputMode == InputMode.Touch }
                .focusTarget()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            snackbarHost = { SnackbarHost(hostState = snackbarHost) },
            topBar = {
                TopAppBar(
                    scrollBehavior = scrollBehavior,
                    title = {
                        Text(stringResource(panel.title))
                    },
                    navigationIcon = {
                        if (isSinglePane()) {
                            IconButton(
                                onClick = {
                                    onBack()
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = null
                                )
                            }
                        }
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier.padding(padding)
            ) {
                content()
            }
        }
    }
}
