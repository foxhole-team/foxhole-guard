package com.foxhole.guard.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.foxhole.core.model.ACTIVE_CONNECTION_STATES
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.PrivacyRouteMode
import com.foxhole.core.model.Profile
import com.foxhole.core.model.isUdpTransport
import com.foxhole.core.runtime.RuntimePolicyUpdateException
import com.foxhole.guard.R
import com.foxhole.guard.diagnosticFailureLabel
import com.foxhole.guard.runtime.FoxholeVpnService
import com.foxhole.guard.userFacingErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class RuntimeSettingUpdateBarrier {
    private val lock = Any()
    private var tail: Deferred<Unit> = CompletableDeferred(Unit)

    fun reserve(): RuntimeSettingUpdateTicket {
        val completion = CompletableDeferred<Unit>()
        val previous =
            synchronized(lock) {
                tail.also { tail = completion }
            }
        return RuntimeSettingUpdateTicket(previous, completion)
    }

    suspend fun awaitPending() {
        val pending = synchronized(lock) { tail }
        pending.await()
    }
}

internal class RuntimeSettingUpdateTicket(
    private val previous: Deferred<Unit>,
    private val completion: CompletableDeferred<Unit>,
) {
    suspend fun awaitTurn() = previous.await()

    fun complete() {
        completion.complete(Unit)
    }
}

internal suspend fun HomeViewModel.reconnectProfileIfRequested(
    profileId: Long,
    reconnectNow: Boolean,
): Boolean {
    val shouldReconnect =
        reconnectNow &&
            controlUiState.value.activeProfile?.id == profileId &&
            controlUiState.value.connection.state in ACTIVE_CONNECTION_STATES
    if (!shouldReconnect) {
        return false
    }

    return runCatching {
        container.connectionController.disconnect(suppressLocalGuard = true, userInitiated = false)
        waitForRuntimeDisconnect()
        connectNow(profileId)
        true
    }.onFailure {
        if (it is CancellationException) {
            container.diagnosticsLogger.record("connection", "profile reconnect cancelled")
        } else {
            emitError(runtimeConnectionFailureMessage(it))
        }
    }.getOrDefault(false)
}

internal fun HomeViewModel.updateRuntimeSettingAndMaybeReconnect(
    updateAction: suspend () -> Unit,
) {
    val ticket = runtimeSettingUpdates.reserve()
    viewModelScope.launch {
        try {
            ticket.awaitTurn()
            val reconnectProfileId =
                activeRuntimeProfileIdForReload()
                    ?.takeIf {
                        container.connectionController.snapshot.value.state in ACTIVE_CONNECTION_STATES
                    }
            if (reconnectProfileId != null) {
                markRuntimeReloadPending()
            }
            runCatching {
                updateAction()
                if (reconnectProfileId != null) {
                    container.connectionController.disconnect(suppressLocalGuard = true, userInitiated = false)
                    waitForRuntimeDisconnect()
                    connectNow(reconnectProfileId)
                }
            }.onFailure {
                clearRuntimeReloadPending()
                if (it is CancellationException) {
                    container.diagnosticsLogger.record("connection", "runtime setting reconnect cancelled")
                } else {
                    emitError(runtimeConnectionFailureMessage(it))
                }
            }
        } finally {
            ticket.complete()
        }
    }
}

internal fun HomeViewModel.updateRuntimeSettingAndMaybeReload(
    forceRuntimeApply: Boolean = false,
    forceStopStandaloneTor: Boolean = false,
    reloadAfterUpdate: (suspend () -> Boolean)? = null,
    updateAction: suspend () -> Unit,
) {
    val ticket = runtimeSettingUpdates.reserve()
    viewModelScope.launch {
        try {
            ticket.awaitTurn()
            val shouldSuppressReconnectWarning =
                activeRuntimeProfileIdForReload() != null &&
                    container.connectionController.snapshot.value.state in ACTIVE_CONNECTION_STATES
            if (shouldSuppressReconnectWarning) {
                markRuntimeReloadPending()
            }
            val reloadRequested =
                if (forceRuntimeApply) {
                    runAuthoritativeRuntimeSettingUpdate(
                        updateAction = updateAction,
                        applyAction = { forceApplyTorRuntimeSetting(forceStopStandaloneTor) },
                    )
                } else {
                    updateAction()
                    reloadAfterUpdate?.invoke() ?: maybeReloadActiveRuntime()
                }
            if (shouldSuppressReconnectWarning && !reloadRequested) {
                clearRuntimeReloadPending()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            clearRuntimeReloadPending()
            emitError(runtimeConnectionFailureMessage(error))
        } finally {
            ticket.complete()
        }
    }
}

internal suspend fun runAuthoritativeRuntimeSettingUpdate(
    updateAction: suspend () -> Unit,
    applyAction: () -> Boolean,
): Boolean {
    updateAction()
    return withContext(NonCancellable) { applyAction() }
}

internal suspend fun <T> runAuthoritativeRuntimeSettingUpdateThen(
    updateAction: suspend () -> Unit,
    applyAction: () -> Boolean,
    followUpAction: suspend () -> T,
): T {
    runAuthoritativeRuntimeSettingUpdate(updateAction, applyAction)
    return followUpAction()
}

internal suspend fun <T> runFailClosedRuntimeStart(
    updateAction: suspend () -> Unit,
    startAction: suspend () -> T,
    rollbackAction: suspend () -> Unit,
): T {
    var updateCommitted = false
    try {
        updateAction()
        updateCommitted = true
        return startAction()
    } catch (failure: Exception) {
        if (updateCommitted) {
            val rollbackFailure =
                withContext(NonCancellable) {
                    runCatching { rollbackAction() }.exceptionOrNull()
                }
            rollbackFailure?.let(failure::addSuppressed)
        }
        throw failure
    }
}

internal fun HomeViewModel.forceApplyTorRuntimeSetting(forceStopStandaloneTor: Boolean): Boolean {
    val targetProfileId =
        resolveAuthoritativeRuntimeProfileIdForReload(container.connectionController.snapshot.value)
    val settings = container.settingsRepository.settings.value
    val torDesired = settings.privacyRoute.permitted && settings.privacyRoute.enabled
    if (shouldStopTorRuntimeBeforeReload(targetProfileId, forceStopStandaloneTor, torDesired)) {
        clearRuntimeReconnectRequired()
        container.connectionController.disconnect(suppressLocalGuard = false, userInitiated = false)
        return true
    }
    val reloadRequested = requestAuthoritativeRuntimeReload(targetProfileId)
    if (!reloadRequested && container.connectionController.snapshot.value.torActive) {
        clearRuntimeReconnectRequired()
        container.diagnosticsLogger.recordFailure(
            "tor",
            "authoritative Tor apply could not reload; stopping runtime",
        )
        container.connectionController.disconnect(suppressLocalGuard = false, userInitiated = false)
        snackbars.tryEmit(errorBanner(R.string.error_runtime_stopped))
        return true
    }
    if (reloadRequested) {
        clearRuntimeReconnectRequired()
    }
    return reloadRequested
}

internal fun HomeViewModel.requestAuthoritativeRuntimeReload(targetProfileId: Long?): Boolean {
    val snapshot = container.connectionController.snapshot.value
    if (targetProfileId == null || snapshot.state !in ACTIVE_CONNECTION_STATES) {
        container.diagnosticsLogger.record(
            "runtime",
            "authoritative reload skipped: profile=$targetProfileId state=${snapshot.state}",
        )
        return false
    }
    val reloaded = container.connectionController.reload(targetProfileId)
    if (reloaded) {
        scheduleDashboardRefreshAfterRuntimeReload()
    } else {
        container.diagnosticsLogger.record("runtime", "authoritative reload declined: profile=$targetProfileId")
    }
    return reloaded
}

internal fun shouldStopTorRuntimeBeforeReload(
    targetProfileId: Long?,
    forceStopStandaloneTor: Boolean,
    torDesired: Boolean,
): Boolean =
    !torDesired &&
        (targetProfileId == FoxholeVpnService.TOR_ONLY_PROFILE_ID || forceStopStandaloneTor)

internal fun resolveAuthoritativeRuntimeProfileIdForReload(
    snapshot: com.foxhole.core.model.ConnectionSnapshot,
): Long? {
    val profileId = snapshot.profileId
    return when {
        snapshot.state !in ACTIVE_CONNECTION_STATES -> null
        profileId == FoxholeVpnService.TOR_ONLY_PROFILE_ID -> FoxholeVpnService.TOR_ONLY_PROFILE_ID
        profileId != null && profileId > 0L -> profileId
        else -> null
    }
}

internal suspend fun HomeViewModel.maybeReloadActiveRuntime(forceRuntimeApply: Boolean = false): Boolean {
    val targetProfileId = activeRuntimeProfileIdForReload()
    val declineReason = runtimeReloadDeclineReason(targetProfileId, forceRuntimeApply)
    if (declineReason != null) {
        container.diagnosticsLogger.record("runtime", "reload skipped: $declineReason")
        return false
    }
    val reloaded = container.connectionController.reload(checkNotNull(targetProfileId))
    if (reloaded) {
        scheduleDashboardRefreshAfterRuntimeReload()
    } else {
        container.diagnosticsLogger.record("runtime", "reload declined by controller: profile=$targetProfileId")
    }
    return reloaded
}

private suspend fun HomeViewModel.runtimeReloadDeclineReason(
    targetProfileId: Long?,
    forceRuntimeApply: Boolean,
): String? {
    if (pendingReconnectBlocksRuntimeReload(runtimeReconnectRequiredMutable.value, forceRuntimeApply)) {
        return "reconnect already required"
    }
    if (targetProfileId == null) {
        return "no active runtime profile"
    }
    val snapshot = container.connectionController.snapshot.value
    if (snapshot.state !in ACTIVE_CONNECTION_STATES) {
        return "state=${snapshot.state}"
    }
    val liveTorOnly = targetProfileId == FoxholeVpnService.TOR_ONLY_PROFILE_ID
    val routingChange =
        resolveRoutingChangeAction(
            old = RoutingChangeState(snapshot.trafficMode, torOnlyRuntime = liveTorOnly),
            new = RoutingChangeState(
                container.settingsRepository.current().traffic.mode,
                torOnlyRuntime = liveTorOnly,
            ),
        )
    if (!forceRuntimeApply && routingChange != RoutingChangeAction.HOT_RELOAD) {
        return "traffic mode switch requires a full transition"
    }
    val currentFingerprint = container.connectionController.currentRuntimeFingerprint()
    if (
        !forceRuntimeApply &&
        container.connectionController.appliedRuntimeSignature.value == currentFingerprint
    ) {
        return "fingerprint unchanged ($currentFingerprint)"
    }
    return null
}

internal fun pendingReconnectBlocksRuntimeReload(
    reconnectRequired: Boolean,
    forceRuntimeApply: Boolean,
): Boolean = reconnectRequired && !forceRuntimeApply

internal fun HomeViewModel.activeRuntimeProfileIdForReload(): Long? {
    val snapshot = container.connectionController.snapshot.value
    return resolveActiveRuntimeProfileIdForReload(
        snapshot = snapshot,
        activeProfileId = controlUiState.value.activeProfile?.id,
    )
}

internal fun resolveActiveRuntimeProfileIdForReload(
    snapshot: com.foxhole.core.model.ConnectionSnapshot,
    activeProfileId: Long?,
): Long? =
    when {
        snapshot.state !in ACTIVE_CONNECTION_STATES -> null
        snapshot.profileId == FoxholeVpnService.TOR_ONLY_PROFILE_ID -> FoxholeVpnService.TOR_ONLY_PROFILE_ID
        snapshot.profileId == FoxholeVpnService.LOCAL_GUARD_PROFILE_ID -> null
        snapshot.profileId == activeProfileId -> activeProfileId
        else -> null
    }

internal fun HomeViewModel.connect(
    profileId: Long,
    protocolOptionId: String? = null,
) {
    viewModelScope.launch {
        runCatching {
            if (
                profileId > 0L &&
                controlUiState.value.activeProfile?.id != profileId
            ) {
                container.connectionController.setActiveProfile(profileId)
                val updated = container.profileRepository.getProfile(profileId)?.copy(isActive = true)
                startupActiveProfileMutable.value = updated
            }
            connectNow(profileId, protocolOptionId = protocolOptionId)
        }
            .onFailure {
                if (it is CancellationException) {
                    container.diagnosticsLogger.record("connection", "connect cancelled")
                } else {
                    emitError(runtimeConnectionFailureMessage(it))
                }
            }
    }
}

internal suspend fun HomeViewModel.waitForRuntimeDisconnect() {
    val stopped =
        withTimeoutOrNull(RUNTIME_RECONNECT_DISCONNECT_TIMEOUT_MS) {
            container.connectionController.snapshot.first { snapshot ->
                snapshot.state == ConnectionState.IDLE || snapshot.state == ConnectionState.ERROR
            }
            true
        } == true
    if (!stopped) {
        error(getApplication<Application>().getString(R.string.error_runtime_stopped))
    }
}

internal fun HomeViewModel.runtimeConnectionFailureMessage(error: Throwable): String {
    val app = getApplication<Application>()
    if (error is com.foxhole.guard.router.RouterPersonalVpnAtHome) {
        return app.getString(R.string.guard_router_router_personal_vpn_at_home)
    }
    if (error is RuntimePolicyUpdateException) {
        return app.getString(
            if (error.reason == RuntimePolicyUpdateException.Reason.UNSUPPORTED) {
                R.string.guard_atomic_update_unsupported
            } else {
                R.string.guard_atomic_update_failed
            },
        )
    }
    container.diagnosticsLogger.recordFailure("connection", "connect failed: ${diagnosticFailureLabel(error)}")
    return app.userFacingErrorMessage(error, R.string.error_runtime_start_failed)
}

internal fun HomeViewModel.infoBanner(stringRes: Int): FoxholeBannerEvent =
    FoxholeBannerEvent(
        message = getApplication<Application>().getString(stringRes),
        tone = FoxholeBannerTone.INFO,
    )

internal fun HomeViewModel.warningBanner(stringRes: Int): FoxholeBannerEvent =
    FoxholeBannerEvent(
        message = getApplication<Application>().getString(stringRes),
        tone = FoxholeBannerTone.WARNING,
    )

internal fun HomeViewModel.successBanner(stringRes: Int): FoxholeBannerEvent =
    FoxholeBannerEvent(
        message = getApplication<Application>().getString(stringRes),
        tone = FoxholeBannerTone.SUCCESS,
    )

internal fun HomeViewModel.errorBanner(stringRes: Int): FoxholeBannerEvent =
    FoxholeBannerEvent(
        message = getApplication<Application>().getString(stringRes),
        tone = FoxholeBannerTone.ERROR,
    )

internal suspend fun HomeViewModel.emitInfo(message: String) {
    snackbars.emit(
        FoxholeBannerEvent(
            message = message,
            tone = FoxholeBannerTone.INFO,
        ),
    )
}

internal suspend fun HomeViewModel.emitSuccess(message: String) {
    snackbars.emit(
        FoxholeBannerEvent(
            message = message,
            tone = FoxholeBannerTone.SUCCESS,
        ),
    )
}

internal suspend fun HomeViewModel.emitRoutingScenarioSelected(labelRes: Int) {
    val app = getApplication<Application>()
    snackbars.emit(
        FoxholeBannerEvent(
            message = app.getString(R.string.routing_scenario_selected, app.getString(labelRes)),
            tone = FoxholeBannerTone.INFO,
            showInTopNotice = false,
        ),
    )
}

private const val RUNTIME_RECONNECT_DISCONNECT_TIMEOUT_MS = 12_000L

internal suspend fun HomeViewModel.emitError(message: String) {
    snackbars.emit(
        FoxholeBannerEvent(
            message = message,
            tone = FoxholeBannerTone.ERROR,
        ),
    )
}

internal suspend fun HomeViewModel.connectNow(
    profileId: Long,
    protocolOptionId: String? = null,
    statusMessage: String? = null,
    isSmartStartConnection: Boolean = false,
    previousVpnNetworkHandle: Long? = null,
    subscriptionRefreshPrepared: Boolean = false,
    protocolTestTrafficFreeze: Boolean = false,
    replaceActiveTunnel: Boolean = false,
) {
    supersedeIpInfoRefreshesForConnect()
    requestNotificationPermission.tryEmit(Unit)
    if (profileId == FoxholeVpnService.TOR_ONLY_PROFILE_ID) {
        container.connectionController.connectTorOnly(statusMessage = statusMessage)
        return
    }
    warnIfTorRouteCannotRunForProfile(profileId, protocolOptionId)
    container.connectionController.connect(
        profileId = profileId,
        protocolOptionId = protocolOptionId,
        statusMessage = statusMessage,
        isSmartStartConnection = isSmartStartConnection,
        previousVpnNetworkHandle = previousVpnNetworkHandle,
        subscriptionRefreshPrepared = subscriptionRefreshPrepared,
        protocolTestTrafficFreeze = protocolTestTrafficFreeze,
        replaceActiveTunnel = replaceActiveTunnel,
    )
}

private fun HomeViewModel.supersedeIpInfoRefreshesForConnect() {
    if (shouldSupersedeIpRefreshForConnect(activeIpInfoRefreshReason)) {
        pendingPostConnectIpRefresh = true
        container.diagnosticsLogger.record(
            "ip",
            "dashboard refresh superseded by connect reason=${activeIpInfoRefreshReason?.name?.lowercase().orEmpty()}",
        )
    }
    invalidateIpInfoRefreshes()
}

private suspend fun HomeViewModel.warnIfTorRouteCannotRunForProfile(
    profileId: Long,
    protocolOptionId: String?,
) {
    val settings = container.settingsRepository.current()
    if (settings.privacyRoute.mode != PrivacyRouteMode.TOR_OVER_VPN || settings.privacyRoute.bypassVpnTunnel) {
        return
    }
    val profile = container.profileRepository.getProfile(profileId) ?: return
    val protocolHint = profile.runtimeProtocolHint(protocolOptionId)
    if (protocolHint.isUdpTransport()) {
        snackbars.emit(errorBanner(R.string.privacy_route_udp_warning))
    }
}

private fun Profile.runtimeProtocolHint(protocolOptionId: String?) =
    (
        protocolOptionId
            ?.takeIf(String::isNotBlank)
            ?.let { requestedId -> protocolOptions.firstOrNull { option -> option.id == requestedId } }
            ?: selectedProtocolOptionId
                ?.takeIf(String::isNotBlank)
                ?.let { selectedId -> protocolOptions.firstOrNull { option -> option.id == selectedId } }
            ?: protocolOptions.firstOrNull()
        )?.protocolHint ?: protocolHint

internal fun HomeViewModel.markRuntimeReloadPending() {
    runtimeReloadPendingJob?.cancel()
    runtimeReloadPendingMutable.value = true
    runtimeReloadPendingJob =
        viewModelScope.launch {
            delay(HomeViewModel.RUNTIME_RELOAD_PENDING_TIMEOUT_MS)
            runtimeReloadPendingMutable.value = false
            runtimeReloadPendingJob = null
        }
}

internal fun HomeViewModel.clearRuntimeReloadPending() {
    runtimeReloadPendingJob?.cancel()
    runtimeReloadPendingJob = null
    runtimeReloadPendingMutable.value = false
}

internal fun HomeViewModel.markRuntimeReconnectRequired() {
    runtimeReconnectRequiredMutable.value = true
}

internal fun HomeViewModel.clearRuntimeReconnectRequired() {
    runtimeReconnectRequiredMutable.value = false
}
