package com.foxhole.guard.ui

import androidx.lifecycle.viewModelScope
import com.foxhole.core.model.ACTIVE_CONNECTION_STATES
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.I2pAddressBookEntry
import com.foxhole.core.model.I2pNetworkPhase
import com.foxhole.core.model.I2pTransitBandwidth
import com.foxhole.core.model.Settings
import com.foxhole.core.runtime.RuntimePolicyUpdateException
import com.foxhole.core.runtime.localGuardModeOrNull
import com.foxhole.guard.R
import com.foxhole.guard.core.settings.SettingsRepository
import com.foxhole.guard.core.settings.removeI2pAddressBookEntry
import com.foxhole.guard.core.settings.updateI2pAllowOutsideTunnel
import com.foxhole.guard.core.settings.updateI2pAllowRelayOnCellular
import com.foxhole.guard.core.settings.updateI2pAutoReconnectAfterVpnDisconnect
import com.foxhole.guard.core.settings.updateI2pEnabled
import com.foxhole.guard.core.settings.updateI2pEngaged
import com.foxhole.guard.core.settings.updateI2pRelayTransitTraffic
import com.foxhole.guard.core.settings.updateI2pTransitBandwidth
import com.foxhole.guard.core.settings.updateI2pTransitTunnelsLimit
import com.foxhole.guard.core.settings.upsertI2pAddressBookEntry
import com.foxhole.guard.runtime.FoxholeConnectionController
import com.foxhole.guard.runtime.FoxholeVpnService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun HomeViewModel.onI2pEnabledChanged(value: Boolean) {
    if (!value) {
        stopI2pFromUser(disableModule = true)
        return
    }
    updateRuntimeSettingAndMaybeReload {
        container.settingsRepository.updateI2pEnabled(true)
    }
    viewModelScope.launch {
        syncLocalGuardWithPermissionRequest()
    }
}

internal fun HomeViewModel.onI2pEngagedChanged(value: Boolean): Boolean {
    val settings = container.settingsRepository.settings.value
    val current = settings.i2p.enabled && settings.i2p.engaged
    if (current == value && (value || !i2pRouterLive())) return true
    if (value && requiresApplyConfirmation(AtomicApplyScope.MODE, settings.connection.atomicConnection)) {
        pendingRoutingScenarioConfirmationMutable.value =
            PendingRoutingScenarioChange.I2pRelay(
                currentEnabled = current,
                targetEnabled = value,
            )
        return false
    }
    applyI2pEngagement(value)
    return true
}

internal fun HomeViewModel.applyI2pEngagement(value: Boolean) {
    if (!value) {
        stopI2pFromUser(disableModule = false)
        return
    }
    startI2pFromUser()
}

internal fun HomeViewModel.startI2pFromUser(confirmed: I2pStartOwner? = null) {
    val ticket = runtimeSettingUpdates.reserve()
    viewModelScope.launch {
        var syncLocal = false
        val repo = container.settingsRepository
        val controller = container.connectionController
        try {
            ticket.awaitTurn()
            val before = repo.current()
            if (!before.i2p.enabled || before.i2p.engaged) return@launch
            val target = controller.i2pStartOwner()
            syncLocal = if (confirmed != null) {
                engageAfterConfirmedHandoff(confirmed, target, controller, repo)
            } else {
                engageOnCurrentCarrier(before, target, controller, repo)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            emitError(runtimeConnectionFailureMessage(failure))
        } finally { ticket.complete() }
        if (syncLocal) syncLocalGuardWithPermissionRequest()
    }
}

internal fun HomeViewModel.stopTunnelFromUser(torOnly: Boolean = false) {
    val settings = container.settingsRepository.settings.value.i2p
    if (settings.enabled && settings.engaged || i2pRouterLive()) {
        stopI2pFromUser(disableModule = false, stopTunnel = true)
    } else if (torOnly) {
        container.connectionController.disconnectTorOnly()
    } else {
        container.connectionController.disconnect(suppressLocalGuard = false)
    }
}

internal fun HomeViewModel.stopI2pFromUser(
    disableModule: Boolean,
    stopTunnel: Boolean = false,
    expectedOwner: I2pStopOwner? = null,
) {
    val ticket = runtimeSettingUpdates.reserve()
    viewModelScope.launch {
        try {
            ticket.awaitTurn()
            val repo = container.settingsRepository
            val controller = container.connectionController
            val settings = repo.current()
            val snapshot = controller.snapshot.value
            val owner = snapshot.profileId?.let {
                I2pStopOwner(
                    it,
                    controller.smartRouter.routerSmartManualGeneration(),
                    disableModule
                )
            }
            if (expectedOwner != null && expectedOwner != owner) return@launch
            val onlyI2p = snapshot.profileId == FoxholeVpnService.LOCAL_GUARD_PROFILE_ID &&
                settings.copy(i2p = settings.i2p.copy(engaged = false)).localGuardModeOrNull() == null
            val stoppingTunnel = stopTunnel || onlyI2p
            val stopped = commitI2pStop(
                stoppingTunnel = stoppingTunnel,
                disconnect = {
                    controller.disconnect(suppressLocalGuard = true)
                    waitForRuntimeDisconnect()
                    check(awaitPreviousI2pCarrierRelease()) { "I2P tunnel did not stop" }
                },
                save = { if (disableModule) repo.updateI2pEnabled(false) else repo.updateI2pEngaged(false) },
                stopChild = container::stopI2p,
            )
            if (!stopped) {
                reportStopRefusal(owner, snapshot, controller)
                return@launch
            }
            if (!stoppingTunnel && !settings.connection.atomicConnection) {
                requestAuthoritativeRuntimeReload(
                    resolveAuthoritativeRuntimeProfileIdForReload(controller.snapshot.value)
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            emitError(runtimeConnectionFailureMessage(failure))
            return@launch
        } finally {
            ticket.complete()
        }
        try {
            syncLocalGuardWithPermissionRequest()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            emitError(runtimeConnectionFailureMessage(failure))
        }
    }
}

internal fun HomeViewModel.i2pRouterLive(): Boolean =
    container.connectionController.i2pPhase.value.phase != I2pNetworkPhase.OFFLINE

internal fun HomeViewModel.applyI2pSettingChangeInternal(
    restartNow: Boolean,
    update: suspend () -> Unit,
) {
    if (restartNow) {
        updateRuntimeSettingAndMaybeReload { update() }
        viewModelScope.launch { syncLocalGuardWithPermissionRequest() }
        return
    }
    val routerLive = i2pRouterLive()
    viewModelScope.launch {
        update()
        snackbars.tryEmit(
            if (routerLive) {
                warningBanner(R.string.i2p_settings_saved_deferred)
            } else {
                successBanner(R.string.i2p_settings_saved)
            },
        )
        syncLocalGuardWithPermissionRequest()
    }
}

internal fun HomeViewModel.onI2pAllowOutsideTunnelChanged(
    value: Boolean,
    restartNow: Boolean = true,
) = applyI2pSettingChangeInternal(restartNow) {
    container.settingsRepository.updateI2pAllowOutsideTunnel(value)
}

internal fun HomeViewModel.onI2pAutoReconnectChanged(value: Boolean) {
    viewModelScope.launch {
        container.settingsRepository.updateI2pAutoReconnectAfterVpnDisconnect(value)
    }
}

internal fun HomeViewModel.onI2pRelayTransitTrafficChanged(
    value: Boolean,
    restartNow: Boolean = true,
) = applyI2pSettingChangeInternal(restartNow) {
    container.settingsRepository.updateI2pRelayTransitTraffic(value)
}

internal fun HomeViewModel.onI2pAllowRelayOnCellularChanged(
    value: Boolean,
    restartNow: Boolean = true,
) = applyI2pSettingChangeInternal(restartNow) {
    container.settingsRepository.updateI2pAllowRelayOnCellular(value)
}

internal fun HomeViewModel.onI2pTransitBandwidthSelected(
    value: I2pTransitBandwidth,
    restartNow: Boolean = true,
) = applyI2pSettingChangeInternal(restartNow) {
    container.settingsRepository.updateI2pTransitBandwidth(value)
}

internal fun HomeViewModel.onI2pTransitTunnelsLimitSelected(
    value: Int,
    restartNow: Boolean = true,
) = applyI2pSettingChangeInternal(restartNow) {
    container.settingsRepository.updateI2pTransitTunnelsLimit(value)
}

internal fun HomeViewModel.onI2pAddressBookEntrySaved(
    originalHost: String?,
    entry: I2pAddressBookEntry,
) {
    updateRuntimeSettingAndMaybeReload {
        container.settingsRepository.upsertI2pAddressBookEntry(originalHost, entry)
    }
}

internal fun HomeViewModel.onI2pAddressBookEntryDeleted(host: String) {
    updateRuntimeSettingAndMaybeReload {
        container.settingsRepository.removeI2pAddressBookEntry(host)
    }
}

private fun FoxholeConnectionController.i2pStartOwner(): I2pStartOwner? {
    val s = snapshot.value
    val id = s.profileId ?: return null
    return if (s.state in ACTIVE_CONNECTION_STATES) {
        I2pStartOwner(
            id,
            s.protocolOptionId,
            smartRouter.routerSmartManualGeneration()
        )
    } else {
        null
    }
}

private suspend fun HomeViewModel.engageAfterConfirmedHandoff(
    confirmed: I2pStartOwner,
    target: I2pStartOwner?,
    controller: FoxholeConnectionController,
    repo: SettingsRepository,
): Boolean {
    if (confirmed != target) return false
    controller.disconnect(suppressLocalGuard = true, userInitiated = false)
    val handoff = controller.smartRouter.routerSmartManualGeneration()
    if (!awaitConfirmedModeHandoffIdle()) return false
    check(awaitPreviousI2pCarrierRelease()) { "Previous tunnel is still active" }
    fun sameIntent() = controller.smartRouter.routerSmartManualGeneration() == handoff &&
        !com.foxhole.core.runtime.RuntimeResumeStateStore.hasUserStopIntent(getApplication())
    if (!sameIntent() || !repo.current().i2p.enabled) return false
    repo.updateI2pEngaged(true)
    if (!sameIntent()) {
        repo.updateI2pEngaged(false)
        return false
    }
    return if (confirmed.profileId == FoxholeVpnService.LOCAL_GUARD_PROFILE_ID) {
        true
    } else {
        requestManualConnectPermissionOrConnect(confirmed.profileId, confirmed.optionId)
        false
    }
}

private suspend fun HomeViewModel.engageOnCurrentCarrier(
    before: Settings,
    target: I2pStartOwner?,
    controller: FoxholeConnectionController,
    repo: SettingsRepository,
): Boolean {
    val atomicOwner = before.connection.atomicConnection && container.runtimeInstanceStore.current()?.nativeSnapshot()?.hasEngineHandle == true
    try {
        repo.updateI2pEngaged(true)
    } catch (failure: RuntimePolicyUpdateException) {
        if (!repo.current().i2p.engaged) container.stopI2p()
        if (target == null || target != controller.i2pStartOwner() || failure.reason !in setOf(
                RuntimePolicyUpdateException.Reason.UNSUPPORTED, RuntimePolicyUpdateException.Reason.BUSY
            )
        ) {
            throw failure
        }
        pendingRoutingScenarioConfirmationMutable.value = PendingRoutingScenarioChange.I2pRelay(false, true, ownerStart = target)
        return false
    }
    // An admitted atomic update already queues validation and reload for its own session.
    if (!atomicOwner && target != null && target.profileId != FoxholeVpnService.LOCAL_GUARD_PROFILE_ID) {
        if (!requestAuthoritativeRuntimeReload(target.profileId)) markRuntimeReconnectRequired()
    }
    return target == null || target.profileId == FoxholeVpnService.LOCAL_GUARD_PROFILE_ID
}

private suspend fun HomeViewModel.awaitPreviousI2pCarrierRelease(): Boolean = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
    while (container.runtimeInstanceStore.current()?.nativeSnapshot()?.hasEngineHandle == true) {
        kotlinx.coroutines.delay(50)
    }
    true
} == true

private suspend fun HomeViewModel.reportStopRefusal(owner: I2pStopOwner?, snapshot: ConnectionSnapshot, controller: FoxholeConnectionController) {
    if (owner != null && snapshot.state in ACTIVE_CONNECTION_STATES &&
        owner.stillCurrent(controller)
    ) {
        pendingRoutingScenarioConfirmationMutable.value = PendingRoutingScenarioChange.I2pRelay(true, false, owner)
    } else {
        emitError(
            runtimeConnectionFailureMessage(
                RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.SUPERSEDED)
            )
        )
    }
}

private fun I2pStopOwner.stillCurrent(controller: FoxholeConnectionController): Boolean =
    controller.snapshot.value.profileId == profileId && controller.smartRouter.routerSmartManualGeneration() == manualGeneration
