package com.foxhole.guard.runtime

import android.net.ConnectivityManager
import com.foxhole.core.model.AutoConnectReasonCode
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.RuntimeTeardownPhase
import com.foxhole.core.model.TrafficMode
import com.foxhole.core.model.TrafficSnapshot
import com.foxhole.core.runtime.NativeRuntimeSnapshot
import com.foxhole.core.runtime.isActiveRuntimeForAnotherMode
import com.foxhole.core.runtime.localGuardModeAfterCleanProfileDisconnect
import com.foxhole.core.runtime.resolveSmartStartAnalysisPreservation
import com.foxhole.core.runtime.stoppedRuntimeSnapshot
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.R
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun FoxholeVpnService.disconnectOwnedRouterSession(owner: RouterOwnedDisconnect, commandStartId: Int) {
    // Only the explicitly opted-in Smart receipt may stop this session. Missing or stale
    // tokens are scoped no-ops; they never fall back to the unconditional stop path.
    val permission = authorizeRouterStop(owner) ?: return
    currentCoroutineContext().ensureActive()
    if (!canFinishRouterStop(owner, permission.controller, permission.wifi)) return
    // No suspension between the final session/material fences and teardown initiation.
    disconnect(commandStartId = commandStartId, suppressLocalGuard = false)
}

private class RouterStopPermission(val controller: FoxholeConnectionController, val wifi: com.foxhole.guard.router.RouterWifiConnection)

private suspend fun FoxholeVpnService.authorizeRouterStop(owner: RouterOwnedDisconnect): RouterStopPermission? {
    if (owner.smartToken == null || !validRouterSmartToken(owner.smartToken)) return null
    val native = runtimeInstanceStore.nativeSnapshot()
    val session = activeSession
    val generation = activeTunnelGeneration(native)
    val controller = (application as? com.foxhole.guard.FoxholeApplication)
        ?.appGraph?.connectionController ?: return null
    val wifi = verifiedStopWifi(owner) ?: return null
    if (!matchesInitialStopFence(owner, controller, wifi, session, generation)) return null
    val settings = container.settingsRepository.settings.value
    return if (routerSmartPausableProfile(settings, session) && controller.smartRouter.acknowledgeRouterSmartPause(owner, session, settings)) {
        RouterStopPermission(controller, wifi)
    } else {
        null
    }
}

private fun FoxholeVpnService.matchesInitialStopFence(
    owner: RouterOwnedDisconnect,
    controller: FoxholeConnectionController,
    wifi: com.foxhole.guard.router.RouterWifiConnection,
    session: com.foxhole.core.model.VpnSession?,
    generation: Long?,
): Boolean = isCurrentNetworkCallbackOwner() &&
    owner.matches(
        controller.snapshot.value, session?.profileId, session?.protocolOptionId,
        generation, currentVpnNetworkOrNull()?.networkHandle, controller.routerRequestGeneration(),
        wifi.network.networkHandle, android.os.SystemClock.elapsedRealtime(),
        com.foxhole.guard.router.EncryptedRouterPairingStore(this).startRevision
    )

private fun FoxholeVpnService.verifiedStopWifi(owner: RouterOwnedDisconnect): com.foxhole.guard.router.RouterWifiConnection? {
    return try {
        com.foxhole.guard.router.requireRouterLocalNetworkAccess(this)
        if (container.settingsRepository.settings.value.expert.bypassLan) return null
        com.foxhole.guard.router.RouterWifiConnection.select(
            requireNotNull(getSystemService(android.net.ConnectivityManager::class.java)),
            com.foxhole.guard.router.RouterEndpoint(owner.lanAddress, owner.lanPort)
        ).also { it.requireCurrent() }
    } catch (_: Exception) { null }
}

private fun FoxholeVpnService.canFinishRouterStop(
    owner: RouterOwnedDisconnect,
    controller: FoxholeConnectionController,
    wifi: com.foxhole.guard.router.RouterWifiConnection,
): Boolean {
    if (!owner.matches(
            controller.snapshot.value, activeSession?.profileId, activeSession?.protocolOptionId,
            runtimeInstanceStore.nativeSnapshot().nativeGeneration.takeIf {
                it > 0
            },
            currentVpnNetworkOrNull()?.networkHandle, controller.routerRequestGeneration(),
            wifi.network.networkHandle, android.os.SystemClock.elapsedRealtime(),
            com.foxhole.guard.router.EncryptedRouterPairingStore(this).startRevision
        )
    ) {
        return false
    }
    if (!isCurrentNetworkCallbackOwner()) return false
    return controller.smartRouter.acknowledgeRouterSmartPauseNow(owner)
}

private fun activeTunnelGeneration(native: NativeRuntimeSnapshot): Long? =
    native.nativeGeneration.takeIf {
        it > 0 && native.hasEngineHandle && native.hasTunFileDescriptor && !native.cleanupDraining
    }

internal suspend fun FoxholeVpnService.disconnectSession(
    message: String?,
    commandStartId: Int?,
    reasonCode: AutoConnectReasonCode?,
    suppressLocalGuard: Boolean,
    preserveSmartStartAnalysis: Boolean,
) {
    beginRuntimeTransition(if (message == null) "disconnect" else "disconnect_error")
    val session = activeSession
    val localGuardMode = activeLocalGuardMode
    val previousVpnNetworkHandle = activeVpnNetworkHandle ?: currentVpnNetworkOrNull()?.networkHandle
    val previousSnapshot = container.connectionController.snapshot.value
    if (
        session == null &&
        localGuardMode == null &&
        previousSnapshot.isActiveRuntimeForAnotherMode(TrafficMode.TUNNEL)
    ) {
        container.diagnosticsLogger.record(
            "connection",
            "disconnect ignored by inactive tunnel service while another mode is active",
        )
        removeForegroundNotification()
        stopService(commandStartId)
        return
    }
    val teardownPhases =
        runtimeTeardownPhases(
            session = session,
            previousSnapshot = previousSnapshot,
            i2pPhase = container.connectionController.i2pPhase.value.phase,
            previousVpnNetworkHandle = previousVpnNetworkHandle,
        )
    val disconnectingSnapshot =
        previousSnapshot.copy(
            state = ConnectionState.DISCONNECTING,
            teardownPhase = teardownPhases.firstOrNull(),
            message = null,
            reasonCode = null,
        )
    val publishTeardownPhase: (RuntimeTeardownPhase) -> Unit = { phase ->
        if (phase in teardownPhases) {
            bridgeWriter.update(disconnectingSnapshot.copy(teardownPhase = phase))
        }
    }
    teardownPhases.firstOrNull()?.let(publishTeardownPhase)
    val analysisStatus = getString(R.string.notification_status_analysis)
    val smartStartAnalysis =
        resolveSmartStartAnalysisPreservation(
            previousSnapshot = previousSnapshot,
            analysisStatus = analysisStatus,
            disconnectMessage = message,
            preserveSmartStartAnalysis = preserveSmartStartAnalysis,
        )
    val nextGuardMode = localGuardAfterDisconnect(session, message, suppressLocalGuard)
    recordDisconnectTraffic(session, nextGuardMode == null, message, reasonCode)
    if (nextGuardMode != null) {
        startLocalGuardAfterProfileDisconnect(nextGuardMode, commandStartId ?: 0)
        return
    }
    closeRuntimeSession(
        reason = "disconnect",

        cancelHeal = message == null,
        onTeardownPhase = publishTeardownPhase,
    )
    publishTeardownPhase(RuntimeTeardownPhase.ANDROID_TUNNEL)
    val androidTunnelReleased = awaitStoppedVpnNetworkTeardown(
        previousVpnNetworkHandle = previousVpnNetworkHandle,
        reason = "disconnect",
    )
    publishStoppedTunnel(session, message, androidTunnelReleased, reasonCode, smartStartAnalysis)
    if (localGuardMode != null && session == null) {
        container.diagnosticsLogger.record(
            "connection",
            "local guard stopped mode=${localGuardMode.name.lowercase()}",
        )
    }
    removeForegroundNotification()
    stopService(commandStartId)
}

private suspend fun FoxholeVpnService.recordDisconnectTraffic(
    session: com.foxhole.core.model.VpnSession?,
    persistTraffic: Boolean,
    message: String?,
    reasonCode: AutoConnectReasonCode?,
) {
    val finalTraffic =
        if (session != null) {
            trafficSampler.sample()
        } else {
            TrafficSnapshot()
        }
    if (session != null && persistTraffic) {
        persistProfileTraffic(session, finalTraffic)
    }
    container.diagnosticsLogger.recordStructured(
        "connection",
        "session ended",
        "mode=${container.settingsRepository.current().traffic.mode.name.lowercase()}",
        message?.let { "result=error" } ?: "result=stopped",
        message?.takeIf(String::isNotBlank)?.let { "reason=$it" },
    )
    if (session != null && message != null) {
        recordSmartStartProtocolDown(
            session = session,
            reasonCode = reasonCode ?: AutoConnectReasonCode.CONNECT_ERROR,
            headline = "runtime error protocol marked down",
            detail = message.takeIf(String::isNotBlank)?.let { "message=$it" },
        )
    }
}

private suspend fun FoxholeVpnService.localGuardAfterDisconnect(session: com.foxhole.core.model.VpnSession?, message: String?, suppressLocalGuard: Boolean): com.foxhole.core.runtime.LocalGuardMode? =
    if (session != null && message == null && !suppressLocalGuard) {
        container.settingsRepository.current().localGuardModeAfterCleanProfileDisconnect()
    } else {
        null
    }

private suspend fun FoxholeVpnService.publishStoppedTunnel(
    session: com.foxhole.core.model.VpnSession?,
    message: String?,
    androidTunnelReleased: Boolean,
    reasonCode: AutoConnectReasonCode?,
    smartStartAnalysis: com.foxhole.core.runtime.SmartStartAnalysisPreservation,
) {
    val finalMessage =
        message
            ?: if (androidTunnelReleased) smartStartAnalysis.message else getString(R.string.error_vpn_teardown_pending)
    bridgeWriter.clearTransientState(clearIpInfo = true)
    bridgeWriter.update(
        stoppedRuntimeSnapshot(
            session = session,
            state = if (message == null && androidTunnelReleased) ConnectionState.IDLE else ConnectionState.ERROR,
            trafficMode = container.settingsRepository.current().traffic.mode,
            message = finalMessage,
            reasonCode = reasonCode,
            isSmartStartConnection = smartStartAnalysis.isSmartStartConnection,
        ),
    )
    updateNotification()
}
