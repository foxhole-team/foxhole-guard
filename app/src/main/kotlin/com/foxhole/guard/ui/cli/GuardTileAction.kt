package com.foxhole.guard.ui.cli

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.PrivacyRouteScope
import com.foxhole.core.model.RoutingModePreset
import com.foxhole.guard.R
import com.foxhole.guard.runtime.GuardTileCommand
import com.foxhole.guard.runtime.GuardTileKind
import com.foxhole.guard.runtime.presentation
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.cli.components.CliConfirmSheet
import com.foxhole.guard.ui.isPrimaryConnectionRuntime
import com.foxhole.guard.ui.isTorOnlyRuntimeActive
import com.foxhole.guard.ui.onConnectModeSwitchRequested
import com.foxhole.guard.ui.onDnsSettingsChanged
import com.foxhole.guard.ui.onExplicitHomeStop
import com.foxhole.guard.ui.onFirewallEnabledChangedInternal
import com.foxhole.guard.ui.onI2pEngagedChanged
import com.foxhole.guard.ui.onVpnTorStopRequested
import com.foxhole.guard.ui.startRoutingMode
import kotlinx.coroutines.flow.first

@Composable
internal fun GuardTileAction(viewModel: HomeViewModel, command: GuardTileCommand, dismiss: () -> Unit) {
    val ready by viewModel.homeFrontendReady.collectAsStateWithLifecycle()
    if (!ready) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val execute = {
        if (command.fresh()) viewModel.applyTileCommand(command)
        dismiss()
    }
    if (command.kind == GuardTileKind.FIREWALL && !command.enable && command.fresh()) {
        CliConfirmSheet(
            title = stringResource(R.string.cli_cfg_firewall),
            icon = R.drawable.lin_fire,
            question = stringResource(R.string.cli_cfg_firewall_disable_body),
            confirmLabel = stringResource(R.string.cli_cfg_firewall_disable_yes),
            onConfirm = execute,
            onDismiss = dismiss,
        )
    } else {
        LaunchedEffect(command) {
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            execute()
        }
    }
}

private fun HomeViewModel.applyTileCommand(command: GuardTileCommand) {
    val snapshot = container.connectionController.snapshot.value
    val settings = container.settingsRepository.settings.value
    val state = command.kind.presentation(settings, snapshot)
    if (!state.available || state.active == command.enable) return
    if (state.shown != command.shown || snapshot.profileId != command.profile) return
    when (state.shown) {
        GuardTileKind.I2P -> onI2pEngagedChanged(command.enable)
        GuardTileKind.FIREWALL -> onFirewallEnabledChangedInternal(command.enable, pauseFromTile = !command.enable)
        GuardTileKind.DNS -> onDnsSettingsChanged(
            settings.dns.copy(filteringEnabled = command.enable, filteringPausedFromTile = !command.enable),
        )
        else -> state.shown.route?.let { preset ->
            applyTileRoute(preset, settings.privacyRoute.scope, snapshot, command.enable)
        }
    }
}

private fun HomeViewModel.applyTileRoute(
    preset: RoutingModePreset,
    scope: PrivacyRouteScope,
    snapshot: ConnectionSnapshot,
    enable: Boolean,
) {
    when {
        !enable -> if (!onVpnTorStopRequested()) onExplicitHomeStop()
        snapshot.isPrimaryConnectionRuntime() || isTorOnlyRuntimeActive(snapshot) -> onConnectModeSwitchRequested(
            preset,
            scope
        )
        else -> startRoutingMode(preset, scope)
    }
}
