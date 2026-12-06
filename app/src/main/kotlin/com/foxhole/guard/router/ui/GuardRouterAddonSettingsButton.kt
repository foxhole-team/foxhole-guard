package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.components.CliPanel
import com.foxhole.guard.ui.cli.components.CliToggleRow
import com.foxhole.guard.ui.motion.SheetIconButton as IconButton

@Composable
internal fun GuardRouterAddonSettingsButton(
    enabled: Boolean = true,
    updateAvailable: Boolean = false,
    onRouterSettings: (() -> Unit)? = null
) {
    if (onRouterSettings == null) return
    IconButton(
        onClick = onRouterSettings,
        enabled = enabled,
        modifier = Modifier.size(48.dp)
    ) {
        Box(
            Modifier.size(com.foxhole.guard.ui.cli.components.CliToolbarFaceSize),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(R.drawable.lin_settings),
                stringResource(R.string.guard_router_router_review_settings),
                Modifier.size(GuardRouterHeaderIconSize),
                tint = if (enabled) LocalCliColors.current.accent else LocalCliColors.current.dim,
            )
            if (updateAvailable) GuardRouterUpdateDot(Modifier.align(Alignment.TopEnd))
        }
    }
}

@Composable
internal fun GuardRouterAddonSettings(modifier: Modifier, onOpen: () -> Unit) {
    androidx.compose.foundation.layout.Column(
        modifier.fillMaxSize().padding(horizontal = com.foxhole.guard.ui.cli.CliSpacing.md)
            .padding(bottom = com.foxhole.guard.ui.cli.components.cliHomeActionBottomGap())
    ) {
        com.foxhole.guard.ui.cli.components.CliScreenHeader(
            label = stringResource(R.string.guard_router_addon_settings_title),
            icon = R.drawable.lin_router
        )
        val repository = (LocalContext.current.applicationContext as FoxholeApplication).appGraph.settingsRepository
        val shortcutVisible by repository.navigation.routerHomeShortcutVisible.collectAsStateWithLifecycle()
        val dockShortcutVisible by repository.navigation.routerDockShortcutVisible.collectAsStateWithLifecycle()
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
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        com.foxhole.guard.ui.cli.components.CliButton(
            label = stringResource(R.string.router_open_interface),
            onClick = onOpen,
            icon = R.drawable.lin_router,
            modifier = Modifier.fillMaxWidth().heightIn(min = com.foxhole.guard.ui.cli.home.CliPrimaryHomeButtonHeight)
        )
    }
}
