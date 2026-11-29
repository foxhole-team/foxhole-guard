package com.foxhole.guard.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.PrivacyRouteMode
import com.foxhole.core.model.PrivacyRouteScope
import com.foxhole.core.model.isUdpTransport
import com.foxhole.core.model.torScopeRunnable
import com.foxhole.guard.R
import com.foxhole.guard.core.settings.updatePrivacyRouteModeAndBypassVpnTunnel
import com.foxhole.guard.runtime.FoxholeVpnService
import kotlinx.coroutines.launch

internal fun HomeViewModel.coldUdpVpnTarget(): TorTransitionPrompt.StartTorBesideUdpVpn? {
    val snapshot = container.connectionController.snapshot.value
    if (snapshot.state !in setOf(ConnectionState.IDLE, ConnectionState.ERROR) &&
        snapshot.profileId != FoxholeVpnService.LOCAL_GUARD_PROFILE_ID
    ) {
        return null
    }
    return selectedUdpVpnTarget()
}

private fun HomeViewModel.selectedUdpVpnTarget(): TorTransitionPrompt.StartTorBesideUdpVpn? {
    val state = controlUiState.value
    val override = currentNetworkProfileOverride(state)
    val profile = override?.profile ?: state.activeProfile ?: return null
    val option = profile.protocolOptionOrDefault(override?.protocolOptionId)
    if (!(option?.protocolHint ?: profile.protocolHint).isUdpTransport()) return null
    return TorTransitionPrompt.StartTorBesideUdpVpn(profile.id, option?.id, startVpn = true)
}

internal fun HomeViewModel.confirmStartTorBesideUdpVpn(prompt: TorTransitionPrompt.StartTorBesideUdpVpn) {
    if (torTransitionPromptMutable.value != prompt) return
    torTransitionPromptMutable.value = null
    val snapshot = container.connectionController.snapshot.value
    if (prompt.startVpn) {
        if (coldUdpVpnTarget() != prompt) return
    } else {
        val samePrimary = snapshot.isPrimaryConnectionRuntime() && snapshot.profileId == prompt.profileId &&
            snapshot.protocolOptionId == prompt.protocolOptionId
        if (!samePrimary || !shouldBlockTorOverUdpVpnEnable(bypassVpnTunnel = false)) return
    }
    val settings = container.settingsRepository.settings.value
    val besideVpnSettings = settings.copy(
        privacyRoute = settings.privacyRoute.copy(
            bypassVpnTunnel = true,
            scope = PrivacyRouteScope.SELECTED_APPS
        )
    )
    if (!besideVpnSettings.torScopeRunnable()) {
        snackbars.tryEmit(errorBanner(R.string.privacy_route_select_apps_first))
        return
    }
    if (refusesTorEnable(container.connectionController.snapshot.value, besideVpnSettings)) {
        return
    }
    val ticket = runtimeSettingUpdates.reserve()
    viewModelScope.launch {
        try {
            ticket.awaitTurn()
            applyConfirmedTorPlacement(prompt)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            emitError(runtimeConnectionFailureMessage(error))
        } finally {
            ticket.complete()
        }
    }
}

private suspend fun HomeViewModel.applyConfirmedTorPlacement(prompt: TorTransitionPrompt.StartTorBesideUdpVpn) {
    val controller = container.connectionController
    fun sameLiveVpn(): Boolean {
        val live = controller.snapshot.value
        return live.isPrimaryConnectionRuntime() && live.profileId == prompt.profileId &&
            live.protocolOptionId == prompt.protocolOptionId
    }
    if (prompt.startVpn) {
        if (coldUdpVpnTarget() != prompt) return
        saveTorPlacement()
        if (coldUdpVpnTarget() == prompt) startVpnConnectionInternal()
    } else {
        if (!sameLiveVpn()) return
        if (!applyParallelTorWhileConnected(prompt.allowReconnect, ::saveTorPlacement)) {
            reconnectVpnForTor(prompt, controller, ::sameLiveVpn)
            return
        }
        if (sameLiveVpn()) {
            markTorOperation(HomeTorOperationKind.CONNECTING)
            forceApplyTorRuntimeSetting(false)
        }
    }
}

private suspend fun HomeViewModel.reconnectVpnForTor(
    prompt: TorTransitionPrompt.StartTorBesideUdpVpn,
    controller: com.foxhole.guard.runtime.FoxholeConnectionController,
    sameLiveVpn: () -> Boolean,
) {
    if (!sameLiveVpn()) return
    val restartTarget = selectedUdpVpnTarget() ?: return
    if (restartTarget.profileId != prompt.profileId ||
        (prompt.protocolOptionId != null && restartTarget.protocolOptionId != prompt.protocolOptionId)
    ) {
        return
    }
    // The user explicitly accepted a full reconnect. Keep atomic policy enabled.
    controller.disconnect(suppressLocalGuard = true, userInitiated = false)
    if (!awaitConfirmedModeHandoffIdle()) return
    fun stillOwnsRestart(): Boolean {
        val target = coldUdpVpnTarget() ?: return false
        return target == restartTarget &&
            !com.foxhole.core.runtime.RuntimeResumeStateStore.hasUserStopIntent(getApplication<Application>())
    }
    if (!stillOwnsRestart()) return
    saveTorPlacement()
    if (stillOwnsRestart()) {
        requestManualConnectPermissionOrConnect(
            restartTarget.profileId,
            restartTarget.protocolOptionId
        )
    }
}

private suspend fun HomeViewModel.saveTorPlacement() {
    val latest = container.settingsRepository.current()
    val selected = latest.copy(
        privacyRoute = latest.privacyRoute.copy(scope = PrivacyRouteScope.SELECTED_APPS)
    )
    check(latest.privacyRoute.permitted && selected.torScopeRunnable())
    container.settingsRepository.updatePrivacyRouteModeAndBypassVpnTunnel(
        PrivacyRouteMode.TOR_OVER_VPN,
        true,
        PrivacyRouteScope.SELECTED_APPS
    )
}
