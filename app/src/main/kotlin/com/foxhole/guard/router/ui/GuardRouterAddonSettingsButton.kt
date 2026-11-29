package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.components.CliBottomSheet
import com.foxhole.guard.ui.cli.components.CliPanel
import com.foxhole.guard.ui.cli.components.CliSheetCloseAction
import com.foxhole.guard.ui.cli.components.CliToggleRow

@Composable
internal fun GuardRouterAddonSettingsButton(
    enabled: Boolean = true,
    updateAvailable: Boolean = false,
    onRouterSettings: (() -> Unit)? = null
) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(
        onClick = { if (onRouterSettings == null) open = true else onRouterSettings() },
        enabled = enabled,
        modifier = Modifier.size(48.dp)
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.lin_settings),
                stringResource(
                    if (onRouterSettings == null) R.string.guard_router_addon_settings_title else R.string.guard_router_router_review_settings
                ),
                Modifier.size(GuardRouterHeaderIconSize),
                tint = if (onRouterSettings != null) {
                    LocalContentColor.current
                } else {
                    LocalGuardRouterColors.current.muted.copy(
                        alpha = if (enabled) 1f else .38f
                    )
                },
            )
            if (updateAvailable) GuardRouterUpdateDot(Modifier.align(Alignment.TopEnd))
        }
    }
    if (open) {
        val repository = (LocalContext.current.applicationContext as FoxholeApplication).appGraph.settingsRepository
        val shortcutVisible by repository.navigation.routerHomeShortcutVisible.collectAsStateWithLifecycle()
        val dockShortcutVisible by repository.navigation.routerDockShortcutVisible.collectAsStateWithLifecycle()
        CliBottomSheet(
            onDismiss = { open = false },
            title = stringResource(R.string.guard_router_addon_settings_title),
            icon = R.drawable.lin_settings,
            closeAction = CliSheetCloseAction(visible = false),
        ) {
            CliPanel(modifier = Modifier.fillMaxWidth()) {
                CliToggleRow(
                    label = stringResource(R.string.guard_router_home_shortcut_label),
                    icon = R.drawable.lin_router,
                    checked = shortcutVisible,
                    onToggle = repository.navigation::updateRouterHomeShortcutVisible,
                )
                HorizontalDivider()
                CliToggleRow(
                    label = stringResource(R.string.guard_router_dock_shortcut_label),
                    icon = R.drawable.lin_router,
                    checked = dockShortcutVisible,
                    onToggle = repository.navigation::updateRouterDockShortcutVisible,
                )
            }
        }
    }
}
