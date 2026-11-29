package com.foxhole.guard.ui
import androidx.lifecycle.viewModelScope
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.PrivacyRouteScope
import com.foxhole.core.model.Profile
import com.foxhole.core.model.TrafficMode
import com.foxhole.core.model.torScopeRunnable
import com.foxhole.guard.R
import com.foxhole.guard.runtime.FoxholeVpnService
import com.foxhole.guard.runtime.messageResource
import com.foxhole.guard.runtime.vpnTorStartBlockReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.GeneralSecurityException

@Suppress("ReturnCount")
internal fun HomeViewModel.toggleConnectionInternal() {
    if (cancelProtocolSearchConnection()) {
        return
    }
    cancelAutoConnect(clearUiOnly = true)
    val state = controlUiState.value
    if (cancelReconnectConnection(state)) {
        return
    }
    if (toggleTorOnlyRuntimeConnection(state)) {
        return
    }
    if (toggleStandaloneRuntimeConnection(state)) {
        return
    }
    val activeProfile = state.activeProfile
    if (activeProfile == null) {
        recoverActiveProfileAndToggleConnection()
        return
    }
    val networkOverride = currentNetworkProfileOverride(state)
    val connectProfile = networkOverride?.profile ?: activeProfile
    if (togglePrimaryRuntimeConnection(state, activeProfile)) {
        return
    }
    connectSelectedProfile(state, connectProfile, networkOverride?.protocolOptionId)
}

internal fun HomeViewModel.onExplicitHomeStop() {
    val snapshot = container.connectionController.snapshot.value
    if (snapshot.state !in com.foxhole.core.model.ACTIVE_CONNECTION_STATES) return
    cancelAutoConnect(clearUiOnly = true)
    reconnectJob?.cancel()
    reconnectJob = null
    reconnectInProgressMutable.value = false
    clearTorOperation()
    stopTunnelFromUser(torOnly = snapshot.profileId == FoxholeVpnService.TOR_ONLY_PROFILE_ID)
}

internal fun HomeViewModel.startVpnConnectionInternal() {
    cancelAutoConnect(clearUiOnly = true)
    val state = controlUiState.value.copy(
        settings = container.settingsRepository.settings.value,
        connection = container.connectionController.snapshot.value
    )
    val activeProfile =
        state.activeProfile ?: run {
            if (!emitVpnTorStartBlockIfNeeded(state, profile = null, torOnlyConnect = false)) {
                snackbars.tryEmit(errorBanner(R.string.error_profile_missing))
            }
            return
        }
    if (state.connection.isPrimaryConnectionRuntime()) {
        return
    }
    val networkOverride = currentNetworkProfileOverride(state)
    val connectProfile = networkOverride?.profile ?: activeProfile
    connectSelectedProfile(state, connectProfile, networkOverride?.protocolOptionId)
}

private fun HomeViewModel.recoverActiveProfileAndToggleConnection() {
    viewModelScope.launch {
        waitForProfileImportBeforeActiveProfileRecovery()
        val recoveredProfile = recoverActiveProfileForToggle()
        if (recoveredProfile == null) {
            handleToggleWithoutActiveProfile(controlUiState.value)
            return@launch
        }
        val activeProfile = recoveredProfile.copy(isActive = true)
        startupActiveProfileMutable.value = activeProfile
        container.diagnosticsLogger.record("profile", "connect recovered active profile")
        val currentState = controlUiState.value
        val recoveredState =
            currentState.copy(
                activeProfile = activeProfile,
                profiles = currentState.profiles.replaceOrAppendActiveProfile(activeProfile),
            )
        val networkOverride = currentNetworkProfileOverride(recoveredState)
        val connectProfile = networkOverride?.profile ?: activeProfile
        if (togglePrimaryRuntimeConnection(recoveredState, activeProfile)) {
            return@launch
        }
        connectSelectedProfile(recoveredState, connectProfile, networkOverride?.protocolOptionId)
    }
}

private suspend fun HomeViewModel.waitForProfileImportBeforeActiveProfileRecovery() {
    if (
        !shouldWaitForProfileImportBeforeMissingProfileError(
            activeProfile = controlUiState.value.activeProfile,
            profileImportInProgress = profileImportInProgressMutable.value,
        )
    ) {
        return
    }
    container.diagnosticsLogger.record("profile", "connect waiting for active profile import")
    val completed =
        withTimeoutOrNull(HomeViewModel.PROFILE_IMPORT_CONNECT_WAIT_TIMEOUT_MS) {
            while (
                profileImportInProgressMutable.value &&
                controlUiState.value.activeProfile == null
            ) {
                delay(HomeViewModel.PROFILE_IMPORT_CONNECT_POLL_MS)
            }
            true
        } == true
    if (!completed) {
        container.diagnosticsLogger.recordFailure("profile", "connect active profile import wait timed out")
    }
}

private suspend fun HomeViewModel.recoverActiveProfileForToggle(): Profile? =
    try {
        withContext(Dispatchers.IO) {
            container.profileRepository.getActiveProfile()
                ?: run {
                    container.profileRepository.ensureActiveProfileInvariant()
                    container.profileRepository.getActiveProfile()
                }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: RuntimeException) {
        container.diagnosticsLogger.recordFailure(
            "profile",
            "connect active profile recovery failed: ${error::class.simpleName}"
        )
        null
    } catch (error: java.io.IOException) {
        container.diagnosticsLogger.recordFailure(
            "profile",
            "connect active profile recovery failed: ${error::class.simpleName}"
        )
        null
    } catch (error: GeneralSecurityException) {
        container.diagnosticsLogger.recordFailure(
            "profile",
            "connect active profile recovery failed: ${error::class.simpleName}"
        )
        null
    }

private fun List<Profile>.replaceOrAppendActiveProfile(activeProfile: Profile): List<Profile> {
    var replaced = false
    val updated =
        map { profile ->
            if (profile.id == activeProfile.id) {
                replaced = true
                activeProfile
            } else {
                profile.copy(isActive = false)
            }
        }
    return if (replaced) {
        updated
    } else {
        updated + activeProfile
    }
}

private fun HomeViewModel.cancelProtocolSearchConnection(): Boolean {
    val action =
        protocolSearchToggleActionFor(
            autoConnectRunning = autoConnectUiStateMutable.value.running,
            metricsRefreshRunning = protocolMetricsRefreshJob != null,
        )
    if (action == ProtocolSearchToggleAction.NONE) {
        return false
    }
    cancelAutoConnect(clearUiOnly = true)
    cancelSmartProfileMetricsRefresh(restoreConnection = false)
    if (action == ProtocolSearchToggleAction.CANCEL_SEARCH_AND_CONSUME) {
        container.connectionController.disconnect(suppressLocalGuard = false)
        return true
    }
    return false
}

internal enum class ProtocolSearchToggleAction { NONE, CANCEL_SEARCH_AND_CONSUME, CANCEL_REFRESH_AND_CONTINUE }

internal fun protocolSearchToggleActionFor(
    autoConnectRunning: Boolean,
    metricsRefreshRunning: Boolean,
): ProtocolSearchToggleAction =
    when {
        autoConnectRunning -> ProtocolSearchToggleAction.CANCEL_SEARCH_AND_CONSUME
        metricsRefreshRunning -> ProtocolSearchToggleAction.CANCEL_REFRESH_AND_CONTINUE
        else -> ProtocolSearchToggleAction.NONE
    }

private fun HomeViewModel.cancelReconnectConnection(state: HomeUiState): Boolean {
    if (!state.reconnectInProgress) {
        return false
    }
    reconnectJob?.cancel()
    reconnectJob = null
    reconnectInProgressMutable.value = false
    container.connectionController.disconnect(suppressLocalGuard = false)
    return true
}

private fun HomeViewModel.toggleStandaloneRuntimeConnection(state: HomeUiState): Boolean {
    if (state.activeProfile != null || !state.connection.isPrimaryConnectionRuntime()) {
        return false
    }
    clearTorOperation()
    stopTunnelFromUser()
    return true
}

private fun HomeViewModel.toggleTorOnlyRuntimeConnection(state: HomeUiState): Boolean {
    val torOnlyEngagedInSnapshot =
        state.connection.profileId == FoxholeVpnService.TOR_ONLY_PROFILE_ID &&
            state.connection.state != ConnectionState.IDLE
    val torStartPendingWithoutPrimaryRuntime =
        state.torOperation.active && !state.connection.isPrimaryConnectionRuntime()
    if (!torOnlyEngagedInSnapshot && !torStartPendingWithoutPrimaryRuntime) {
        return false
    }
    clearTorOperation()
    stopTunnelFromUser(torOnly = true)
    return true
}

private fun HomeViewModel.handleToggleWithoutActiveProfile(state: HomeUiState) {
    val privacyRoute = state.settings.privacyRoute
    if (emitVpnTorStartBlockIfNeeded(state, profile = null, torOnlyConnect = true)) {
        return
    }
    val torAvailable = privacyRoute.enabled || privacyRoute.permitted
    val selectedAppsScopeEmpty = !state.settings.torScopeRunnable()
    if (torAvailable && selectedAppsScopeEmpty) {
        snackbars.tryEmit(errorBanner(R.string.privacy_route_select_apps_first))
        return
    }
    if (!privacyRoute.enabled && privacyRoute.permitted) {
        onEnableDirectTorQuickStart()
        return
    }
    if (!state.torOnlyRouteReady()) {
        snackbars.tryEmit(errorBanner(R.string.error_profile_missing))
        return
    }
    if (privacyRoute.scope == PrivacyRouteScope.ALL_APPS) {
        snackbars.tryEmit(warningBanner(R.string.privacy_route_all_apps_start_warning))
    }
    markTorOperation(HomeTorOperationKind.CONNECTING)
    requestManualConnectPermissionOrConnect(FoxholeVpnService.TOR_ONLY_PROFILE_ID)
}

private fun HomeUiState.torOnlyRouteReady(): Boolean =
    settings.privacyRoute.enabled && settings.torScopeRunnable()

private fun HomeViewModel.togglePrimaryRuntimeConnection(
    state: HomeUiState,
    activeProfile: Profile,
): Boolean =
    when (
        primaryRuntimeToggleActionFor(
            isPrimaryConnectionRuntime = state.connection.isPrimaryConnectionRuntime(),
            reconnectRequired = state.reconnectRequired,
            connectionState = state.connection.state,
        )
    ) {
        PrimaryRuntimeToggleAction.NONE -> false
        PrimaryRuntimeToggleAction.RECONNECT -> {
            requestReconnect(activeProfile.id)
            true
        }
        PrimaryRuntimeToggleAction.DISCONNECT -> {
            clearTorOperation()
            stopTunnelFromUser()
            true
        }
    }

internal enum class PrimaryRuntimeToggleAction { NONE, RECONNECT, DISCONNECT }

internal fun primaryRuntimeToggleActionFor(
    isPrimaryConnectionRuntime: Boolean,
    reconnectRequired: Boolean,
    connectionState: ConnectionState,
): PrimaryRuntimeToggleAction =
    when {
        !isPrimaryConnectionRuntime -> PrimaryRuntimeToggleAction.NONE
        reconnectRequired && connectionState == ConnectionState.CONNECTED ->
            PrimaryRuntimeToggleAction.RECONNECT
        else -> PrimaryRuntimeToggleAction.DISCONNECT
    }

private fun HomeViewModel.connectSelectedProfile(
    state: HomeUiState,
    connectProfile: Profile,
    protocolOptionId: String? = null,
) {
    if (emitVpnTorStartBlockIfNeeded(state, connectProfile, protocolOptionId, torOnlyConnect = false)) {
        return
    }
    if (maybePromptStartTcpVpnWhileTorOnlyActive(connectProfile, protocolOptionId)) {
        return
    }
    if (state.settings.traffic.mode == TrafficMode.PROXY) {
        connect(connectProfile.id, protocolOptionId = protocolOptionId)
    } else {
        requestManualConnectPermissionOrConnect(connectProfile.id, protocolOptionId)
    }
}

private fun HomeViewModel.emitVpnTorStartBlockIfNeeded(
    state: HomeUiState,
    profile: Profile?,
    protocolOptionId: String? = null,
    torOnlyConnect: Boolean,
): Boolean {
    val reason =
        vpnTorStartBlockReason(
            settings = state.settings,
            profile = profile,
            protocolOptionId = protocolOptionId,
            torOnlyConnect = torOnlyConnect,
        ) ?: return false
    snackbars.tryEmit(errorBanner(reason.messageResource()))
    return true
}

internal fun HomeViewModel.requestManualConnectPermissionOrConnect(
    profileId: Long,
    protocolOptionId: String? = null,
) {
    val prepareIntent = android.net.VpnService.prepare(getApplication())
    if (prepareIntent != null) {
        enqueueVpnPermissionRequest(
            PendingConnectRequest(
                profileId = profileId,
                protocolOptionId = protocolOptionId,
                action = PendingConnectAction.MANUAL,
            ),
        )
    } else {
        connect(profileId, protocolOptionId = protocolOptionId)
    }
}
