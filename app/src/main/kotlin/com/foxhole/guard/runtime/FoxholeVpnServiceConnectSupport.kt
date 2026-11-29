package com.foxhole.guard.runtime

import android.app.Service.STOP_FOREGROUND_REMOVE
import android.net.Network
import android.os.SystemClock
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.I2pNetworkPhase
import com.foxhole.core.model.Settings
import com.foxhole.core.model.TrafficMode
import com.foxhole.core.model.VpnSession
import com.foxhole.core.runtime.FoxholeVpnRuntimeBridge
import com.foxhole.core.runtime.I2pTunnelTransition
import com.foxhole.core.runtime.PrivateDnsSettings
import com.foxhole.core.runtime.PrivateDnsState
import com.foxhole.core.runtime.RuntimeHealthMetrics
import com.foxhole.core.runtime.RuntimeIpRefreshReason
import com.foxhole.core.runtime.VpnHealthProbeTarget
import com.foxhole.core.runtime.i2pRuntimeActive
import com.foxhole.core.runtime.isSupportedForTunnelMode
import com.foxhole.core.runtime.nativeForceStopOutcomeOrNull
import com.foxhole.core.runtime.runtimeStartTimeoutMsForSession
import com.foxhole.core.runtime.startFailClosed
import com.foxhole.guard.R
import com.foxhole.guard.RUNTIME_START_TIMEOUT_MARKER
import com.foxhole.guard.core.data.getSession
import com.foxhole.guard.core.data.getTorOnlySession
import com.foxhole.guard.core.diagnostics.DiagnosticsLoggerRuntimeDiagnosticsSink
import com.foxhole.guard.diagnosticFailureLabel
import com.foxhole.guard.userFacingErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

internal suspend fun FoxholeVpnService.startRuntimeWithHealthMetrics(
    session: VpnSession,
    owner: String,
    ownedAuthority: () -> Boolean = { true },
): Result<Unit> {
    tlsFingerprintInstallGate.awaitReady()
    if (!ownedAuthority()) throw CancellationException("router_smart_start_superseded")
    val runtimeStartAtMs = SystemClock.elapsedRealtime()
    val runtimeStartTimeoutMs = runtimeStartTimeoutMsForSession(session)
    val result =
        runtime.startFailClosed(
            session = session,
            host = this,
            owner = owner,
            diagnosticsLogger = DiagnosticsLoggerRuntimeDiagnosticsSink(container.diagnosticsLogger),
            timeoutMessage = RUNTIME_START_TIMEOUT_MARKER,
            timeoutMs = runtimeStartTimeoutMs,
        )
    handleNativeForceStopPoison(result) { outcome ->
        terminateProcessIfNativeForceStopPoisoned(
            forceStopOutcome = outcome,
            reason = "${owner}_start",
        )
    }
    RuntimeHealthMetrics.recordStart(
        owner = owner,
        success = result.isSuccess,
        elapsedMs = SystemClock.elapsedRealtime() - runtimeStartAtMs,
        diagnosticsLogger = DiagnosticsLoggerRuntimeDiagnosticsSink(container.diagnosticsLogger),
    )
    recordRuntimeResourceSnapshot(
        event = if (result.isSuccess) "start_success" else "start_failure",
    )
    return result
}

internal fun FoxholeVpnService.recordRuntimeResourceSnapshot(
    event: String,
    async: Boolean = true,
) {
    val runtimeGeneration = runtimeSupervisor.currentGeneration()
    val commandQueue = runtimeSupervisor.queueSnapshot()
    val nativeSnapshot = runtimeInstanceStore.nativeSnapshot()
    val activeNetworkCallbacks = activeNetworkCallbackCount()
    if (async) {
        RuntimeHealthMetrics.recordResourceSnapshotAsync(
            scope = scope,
            dispatcher = Dispatchers.IO,
            owner = "vpn",
            event = event,
            runtimeGeneration = runtimeGeneration,
            commandQueue = commandQueue,
            nativeSnapshot = nativeSnapshot,
            activeNetworkCallbacks = activeNetworkCallbacks,
            diagnosticsLogger = DiagnosticsLoggerRuntimeDiagnosticsSink(container.diagnosticsLogger),
        )
    } else {
        RuntimeHealthMetrics.recordResourceSnapshot(
            owner = "vpn",
            event = event,
            runtimeGeneration = runtimeGeneration,
            commandQueue = commandQueue,
            nativeSnapshot = nativeSnapshot,
            activeNetworkCallbacks = activeNetworkCallbacks,
            diagnosticsLogger = DiagnosticsLoggerRuntimeDiagnosticsSink(container.diagnosticsLogger),
        )
    }
}

private fun FoxholeVpnService.activeNetworkCallbackCount(): Int =
    listOf(
        networkCallbackRegistered,
        vpnNetworkCallbackRegistered,
        defaultNetworkCallbackRegistered,
    ).count { registered -> registered }

private fun FoxholeVpnService.delegateConnectToForegroundService(
    profileId: Long,
    trafficMode: TrafficMode,
    commandStartId: Int,
    protocolOptionIdOverride: String?,
    previousVpnNetworkHandle: Long?,
) {
    FoxholeConnectionServiceContract.startForegroundService(
        context = this,
        mode = trafficMode,
        action = FoxholeConnectionServiceContract.ACTION_CONNECT,
        profileId = profileId,
        protocolOptionId = protocolOptionIdOverride,
        previousVpnNetworkHandle = previousVpnNetworkHandle,
    )
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopService(commandStartId)
}

private suspend fun FoxholeVpnService.validatePrivateDnsState(
    privateDnsState: PrivateDnsState?,
    commandStartId: Int,
): Boolean {
    val privateDnsMode = privateDnsState?.mode
    val supported = privateDnsMode?.isSupportedForTunnelMode() != false
    if (!supported) {
        container.diagnosticsLogger.record("dns", "unsupported android private dns state: $privateDnsState")
        fail(getString(R.string.error_private_dns_unknown_unsupported), commandStartId)
    } else if (privateDnsState != null) {
        container.diagnosticsLogger.record(
            "dns",
            "android private dns mode: ${privateDnsState.mode} hostname=${privateDnsState.hostname.orEmpty()}",
        )
    }
    return supported
}

private data class PendingTunnelValidation(
    val session: VpnSession,
    val expectedFreshVpnNetworkHandle: Long?,
    val expectedFreshVpnInterfaceName: String?,
)

private suspend fun FoxholeVpnService.handleRuntimeStartResult(
    result: Result<Unit>,
    session: VpnSession,
    trafficMode: TrafficMode,
    tcpReadinessTarget: VpnHealthProbeTarget?,
    previousVpnNetworkHandle: Long?,
    previousVpnInterfaceName: String?,
    commandStartId: Int,
    transitionGeneration: Long,
): PendingTunnelValidation? {
    if (!isCurrentRuntimeTransition(transitionGeneration, "runtime_start_result")) {
        return null
    }
    if (result.isSuccess) {
        container.connectionController.markRuntimeApplied(session, transitionGeneration)
        requestPostHandoffRuntimeNetworkReset(previousVpnNetworkHandle)
        requestTcpRuntimeNetworkReset(tcpReadinessTarget)
        when (trafficMode) {
            TrafficMode.TUNNEL -> {
                applyI2pCarrierPlan(I2pTunnelTransition.TUNNEL_UP)
                container.diagnosticsLogger.record(
                    "connection",
                    "runtime started, tunnel validation waits for interface handoff",
                )
                return PendingTunnelValidation(
                    session = session,
                    expectedFreshVpnNetworkHandle = previousVpnNetworkHandle,
                    expectedFreshVpnInterfaceName = previousVpnInterfaceName,
                )
            }
            TrafficMode.PROXY -> {
                container.diagnosticsLogger.record("connection", "proxy runtime started")
                onConnectionStarted(session, trafficMode)
            }
        }
    } else {
        val error = result.exceptionOrNull()
        container.i2pdManager.markCarrierUnavailable()
        container.diagnosticsLogger.recordFailure(
            "connection",
            "runtime start failed: ${diagnosticFailureLabel(error)}",
        )
        fail(
            userFacingErrorMessage(error, R.string.error_runtime_start_failed),
            commandStartId
        )
    }
    return null
}

private fun FoxholeVpnService.scheduleTunnelValidationAfterHandoff(
    pending: PendingTunnelValidation,
    transitionGeneration: Long,
) {
    if (!isCurrentRuntimeTransition(transitionGeneration, "interface_handoff_complete")) {
        return
    }
    container.diagnosticsLogger.record(
        "connection",
        "interface handoff complete, tunnel validation started",
    )
    scheduleValidation(
        session = pending.session,
        failOnFailure = true,
        expectedFreshVpnNetworkHandle = pending.expectedFreshVpnNetworkHandle,
        expectedFreshVpnInterfaceName = pending.expectedFreshVpnInterfaceName,
        onSuccess = { vpnNetwork -> onTunnelValidated(pending.session, vpnNetwork) },
    )
}

internal fun FoxholeVpnService.startI2pdReadinessProbe(
    settings: Settings,
    session: VpnSession,
    vpnNetwork: Network,
) {
    val expectedEndpointGeneration = session.i2pEndpointGeneration
    if (!settings.i2pRuntimeActive() || expectedEndpointGeneration == null) return
    val expectedVpnNetworkHandle = vpnNetwork.networkHandle
    val expectedRuntimeGeneration = runtimeSupervisor.currentGeneration()
    val owner = I2pdReadinessOwner(expectedRuntimeGeneration, expectedEndpointGeneration, expectedVpnNetworkHandle)

    fun probeOwned(): Boolean =
        isI2pReadinessProbeOwned(
            expectedRuntimeGeneration = expectedRuntimeGeneration,
            currentRuntimeGeneration = runtimeSupervisor.currentGeneration(),
            expectedEndpointGeneration = expectedEndpointGeneration,
            currentEndpointGeneration = container.i2pdManager.snapshot().endpoints?.generation,
            expectedVpnNetworkHandle = expectedVpnNetworkHandle,
            activeVpnNetworkHandle = activeVpnNetworkHandle,
            expectedRuntimeFingerprint = session.runtimeConfigFingerprint,
            appliedRuntimeFingerprint = container.connectionController.appliedRuntimeSignature.value,
            sessionOwned = ownsI2pCarrierSession(session),
        )

    i2pdReadinessProbe.start(scope, owner, ::probeOwned) {
        watchI2pdReadiness(
            clock = SystemClock::elapsedRealtime,
            owned = ::probeOwned,
            alreadyDelayed = FoxholeVpnRuntimeBridge.i2pPhase.value.phase == I2pNetworkPhase.WAITING_FOR_TUNNELS,
            onDelayed = {
                val published = i2pdReadinessProbe.publishIfOwned(owner, ::probeOwned) {
                    container.i2pdManager.markCarrierReadinessDelayed(expectedEndpointGeneration)
                }
                if (published) {
                    container.diagnosticsLogger.recordStructured(
                        "i2pd",
                        "i2pd readiness budget exhausted; continuing periodic checks",
                        "sessionId=${session.correlationId}",
                        "budget_ms=$I2PD_COLD_READY_TOTAL_BUDGET_MS",
                    )
                }
            },
            probe = { timeoutMs ->
                awaitI2pdReadyWhileOwned(
                    timeoutMs = timeoutMs,
                    probeOwned = ::probeOwned,
                    awaitReady = container.i2pdManager::awaitReady,
                )
            },
            confirm = {
                i2pdReadinessProbe.publishIfOwned(owner, ::probeOwned) {
                    isI2pCarrierConfirmationCurrent(
                        expectedEndpointGeneration = expectedEndpointGeneration,
                        currentEndpointGeneration = container.i2pdManager.snapshot().endpoints?.generation,
                        expectedVpnNetworkHandle = expectedVpnNetworkHandle,
                        activeVpnNetworkHandle = activeVpnNetworkHandle,
                        currentVpnNetworkHandle = currentVpnNetworkOrNull()?.networkHandle,
                        expectedRuntimeFingerprint = session.runtimeConfigFingerprint,
                        appliedRuntimeFingerprint = container.connectionController.appliedRuntimeSignature.value,
                        sessionOwned = ownsI2pCarrierSession(session),
                    ) && container.i2pdManager.confirmCarrierReady(expectedEndpointGeneration)
                }
            },
        )
    }
}

private suspend fun awaitI2pdReadyWhileOwned(
    timeoutMs: Long,
    probeOwned: () -> Boolean,
    awaitReady: suspend (Long) -> Boolean,
): Boolean? =
    coroutineScope {
        val readiness = async { awaitReady(timeoutMs) }
        while (readiness.isActive) {
            if (!probeOwned()) {
                readiness.cancelAndJoin()
                return@coroutineScope null
            }
            delay(I2PD_READY_OWNERSHIP_POLL_MS)
        }
        readiness.await()
    }

private fun FoxholeVpnService.ownsI2pCarrierSession(session: VpnSession): Boolean {
    if (activeSession.matchesRuntimeValidationSession(session)) {
        return true
    }
    val snapshot = FoxholeVpnRuntimeBridge.snapshot.value
    return activeSession == null &&
        activeLocalGuardMode != null &&
        session.profileId == FoxholeVpnService.LOCAL_GUARD_PROFILE_ID &&
        snapshot.profileId == FoxholeVpnService.LOCAL_GUARD_PROFILE_ID &&
        snapshot.state in setOf(ConnectionState.CONNECTING, ConnectionState.CONNECTED, ConnectionState.RECONNECTING)
}

@Suppress("LongParameterList")
internal fun isI2pCarrierConfirmationCurrent(
    expectedEndpointGeneration: Long?,
    currentEndpointGeneration: Long?,
    expectedVpnNetworkHandle: Long,
    activeVpnNetworkHandle: Long?,
    currentVpnNetworkHandle: Long?,
    expectedRuntimeFingerprint: Int?,
    appliedRuntimeFingerprint: Int?,
    sessionOwned: Boolean,
): Boolean =
    sessionOwned &&
        expectedEndpointGeneration != null &&
        expectedEndpointGeneration == currentEndpointGeneration &&
        expectedVpnNetworkHandle == activeVpnNetworkHandle &&
        expectedVpnNetworkHandle == currentVpnNetworkHandle &&
        expectedRuntimeFingerprint != null &&
        expectedRuntimeFingerprint == appliedRuntimeFingerprint

@Suppress("LongParameterList")
internal fun isI2pReadinessProbeOwned(
    expectedRuntimeGeneration: Long,
    currentRuntimeGeneration: Long,
    expectedEndpointGeneration: Long,
    currentEndpointGeneration: Long?,
    expectedVpnNetworkHandle: Long,
    activeVpnNetworkHandle: Long?,
    expectedRuntimeFingerprint: Int?,
    appliedRuntimeFingerprint: Int?,
    sessionOwned: Boolean,
): Boolean =
    sessionOwned &&
        expectedRuntimeGeneration == currentRuntimeGeneration &&
        expectedEndpointGeneration == currentEndpointGeneration &&
        expectedVpnNetworkHandle == activeVpnNetworkHandle &&
        expectedRuntimeFingerprint != null &&
        expectedRuntimeFingerprint == appliedRuntimeFingerprint

private const val I2PD_READY_OWNERSHIP_POLL_MS = 250L

private suspend fun FoxholeVpnService.buildConnectSession(
    torOnlyConnect: Boolean,
    resolvedProfileId: Long,
    protocolOptionIdOverride: String?,
    privateDnsState: PrivateDnsState?,
    deferTorRoute: Boolean,
    protocolTestTrafficFreeze: Boolean,
    commandStartId: Int,
): VpnSession? =
    runCatching {
        if (torOnlyConnect) {
            container.profileRepository.getTorOnlySession(privateDnsState = privateDnsState)
        } else {
            container.profileRepository.getSession(
                profileId = resolvedProfileId,
                protocolOptionIdOverride = protocolOptionIdOverride,
                privateDnsState = privateDnsState,
                deferTorRoute = deferTorRoute,
                protocolTestTrafficFreeze = protocolTestTrafficFreeze,
            )
        }
    }.getOrElse {
        if (it is CancellationException) {
            throw it
        }

        container.diagnosticsLogger.recordFailure(
            "connection",
            "session build failed: ${diagnosticFailureLabel(it)}",
        )
        container.i2pdManager.markCarrierUnavailable()
        fail(userFacingErrorMessage(it, R.string.error_profile_invalid), commandStartId)
        null
    }

@Suppress("ReturnCount")
internal suspend fun FoxholeVpnService.connect(
    profileId: Long,
    commandStartId: Int,
    protocolOptionIdOverride: String? = null,
    previousVpnNetworkHandle: Long? = null,
    subscriptionRefreshPrepared: Boolean = false,
    protocolTestTrafficFreeze: Boolean = false,
    replaceActiveTunnel: Boolean = false,
    smartPrepared: RouterSmartPreparedStart? = null,
) {
    val start = resolveRequestedStart(profileId, protocolOptionIdOverride, commandStartId, subscriptionRefreshPrepared, protocolTestTrafficFreeze, smartPrepared) ?: return
    val settings = start.settings
    val connectProfileId = start.profileId
    val resolvedProtocolOptionId = start.protocolOptionId
    val torOnlyConnect = start.torOnly
    val trafficMode = if (torOnlyConnect) TrafficMode.TUNNEL else settings.traffic.mode
    if (trafficMode != TrafficMode.TUNNEL) {
        delegateConnectToForegroundService(
            profileId = connectProfileId,
            trafficMode = trafficMode,
            commandStartId = commandStartId,
            protocolOptionIdOverride = resolvedProtocolOptionId,
            previousVpnNetworkHandle = previousVpnNetworkHandle,
        )
        return
    }

    recordStrictRouteMode(settings)
    val privateDnsState = smartPrepared?.privateDnsState ?: PrivateDnsSettings.currentState(this)
    if (!canStartWithPrivateDns(smartPrepared, privateDnsState, commandStartId)) {
        return
    }
    val transitionGeneration = beginRuntimeTransition("connect")

    val deferTorRoute =
        shouldDeferTorRouteForVpnFirstStartup(
            settings = settings,
            torOnlyConnect = torOnlyConnect,
            trafficMode = trafficMode,
        )
    if (smartPrepared == null) applyI2pCarrierPlan(I2pTunnelTransition.TUNNEL_STARTING, settings)

    val handover =
        if (smartPrepared != null) {
            RuntimeHandoverPreparation(true, null, null)
        } else if (replaceActiveTunnel && activeSession != null) {
            retireActiveTunnelForTunnelHandover()
        } else {
            retireActiveLocalGuardForTunnelHandover()
        }
    if (!handover.ready) {
        fail(getString(R.string.error_runtime_start_failed), commandStartId)
        return
    }
    // Always closes the retired master TUN, including failure and cancellation.
    val establishNextInterface: suspend () -> PendingTunnelValidation? = {
        val (validationExcludedVpnNetworkHandle, validationExcludedVpnInterfaceName) = handover.validationExclusion(
            previousVpnNetworkHandle
        )
        establishTunnelSession(
            torOnlyConnect = torOnlyConnect,
            connectProfileId = connectProfileId,
            protocolOptionIdOverride = resolvedProtocolOptionId,
            privateDnsState = privateDnsState,
            deferTorRoute = deferTorRoute,
            protocolTestTrafficFreeze = protocolTestTrafficFreeze,
            commandStartId = commandStartId,
            transitionGeneration = transitionGeneration,
            validationExcludedVpnNetworkHandle = validationExcludedVpnNetworkHandle,
            validationExcludedVpnInterfaceName = validationExcludedVpnInterfaceName,
            smartPrepared = smartPrepared,
        )
    }
    val pendingTunnelValidation =
        if (smartPrepared != null) {
            establishNextInterface()
        } else if (protocolTestTrafficFreeze) {
            establishProtocolTestInterfaceThenStopRetiredOnSuccess(
                reason = "protocol_test_handoff",
                establishNextInterface = establishNextInterface,
            )
        } else {
            establishNextInterfaceThenStopRetiredRuntimes(
                reason = "local_guard_handoff",
                establishNextInterface = establishNextInterface,
            )
        }
    pendingTunnelValidation?.let { pending ->
        scheduleTunnelValidationAfterHandoff(pending, transitionGeneration)
    }
}

@Suppress("ReturnCount", "LongParameterList")
private suspend fun FoxholeVpnService.establishTunnelSession(
    torOnlyConnect: Boolean,
    connectProfileId: Long,
    protocolOptionIdOverride: String?,
    privateDnsState: PrivateDnsState?,
    deferTorRoute: Boolean,
    protocolTestTrafficFreeze: Boolean,
    commandStartId: Int,
    transitionGeneration: Long,
    validationExcludedVpnNetworkHandle: Long?,
    validationExcludedVpnInterfaceName: String?,
    smartPrepared: RouterSmartPreparedStart? = null,
): PendingTunnelValidation? {
    val session = smartPrepared?.session
        ?: buildConnectSession(
            torOnlyConnect = torOnlyConnect,
            resolvedProfileId = connectProfileId,
            protocolOptionIdOverride = protocolOptionIdOverride,
            privateDnsState = privateDnsState,
            deferTorRoute = deferTorRoute,
            protocolTestTrafficFreeze = protocolTestTrafficFreeze,
            commandStartId = commandStartId,
        ) ?: return null
    currentCoroutineContext().ensureActive()
    if (!isCurrentRuntimeTransition(transitionGeneration, "connect_session_loaded")) {
        return null
    }
    if (!preparedRouterStartCurrent(smartPrepared)) return null
    if (smartPrepared == null) rememberI2pRelayNetworkClass()

    pendingTorRouteUpgradeSessionId = if (deferTorRoute) session.correlationId else null

    renewBridgeWriter(TrafficMode.TUNNEL)
    activeSession = session
    activeLocalGuardMode = null
    container.diagnosticsLogger.recordStructured(
        "connection",
        "session started",
        "sessionId=${session.correlationId}",
        "mode=${TrafficMode.TUNNEL.name.lowercase()}",
    )
    val tcpReadinessTarget = tcpRuntimeReadinessTarget(session)
    val tcpReadiness = prepareTcpRuntimeReadiness(tcpReadinessTarget)
        .onFailure {
            container.i2pdManager.markCarrierUnavailable()
            fail(getString(R.string.error_tcp_runtime_readiness_failed), commandStartId)
            return null
        }
        .getOrNull()
    bridgeWriter.updateActiveServerPingTarget(
        activeServerPingTarget(session, tcpReadinessTarget, tcpReadiness),
    )
    bridgeWriter.markIpInfoRefreshPending(RuntimeIpRefreshReason.POST_CONNECT)
    bridgeWriter.update(
        ConnectionSnapshot(
            state = ConnectionState.CONNECTING,
            trafficMode = TrafficMode.TUNNEL,
            profileId = session.profileId,
            profileName = session.profileName,
            protocolHint = session.protocolHint,
            protocolOptionId = session.protocolOptionId,
            torActive = session.torActive,
            appliedTorRoute = session.appliedTorRoute,
            message = FoxholeVpnRuntimeBridge.snapshot.value.message,
            isSmartStartConnection = smartPrepared != null || FoxholeVpnRuntimeBridge.snapshot.value.isSmartStartConnection,
        ),
    )
    updateNotification()
    registerNetworkCallbackIfNeeded()
    registerVpnNetworkCallbackIfNeeded()
    registerDefaultNetworkCallbackIfNeeded()
    acquireRuntimeWakeLock()
    startNotificationHealthMonitoring()
    startChildProcessWatchdog()
    if (!requireCurrentI2pLease(session, commandStartId)) return null
    if (!preparedRouterStartCurrent(smartPrepared)) {
        if (activeSession?.correlationId == session.correlationId) activeSession = null
        return null
    }
    val result = startRuntimeWithHealthMetrics(
        session = session,
        owner = "vpn",
        ownedAuthority = {
            smartPrepared == null || container.connectionController.smartRouter.routerSmartQueuedCurrent(smartPrepared.owner)
        }
    )
    if (result.nativeForceStopOutcomeOrNull() != null) {
        return null
    }
    if (!currentCoroutineContext().isActive) {
        container.diagnosticsLogger.record("connection", "runtime start cancelled after native return")
        return null
    }
    return handleRuntimeStartResult(
        result = result,
        session = session,
        trafficMode = TrafficMode.TUNNEL,
        tcpReadinessTarget = tcpReadinessTarget,
        previousVpnNetworkHandle = validationExcludedVpnNetworkHandle,
        previousVpnInterfaceName = validationExcludedVpnInterfaceName,
        commandStartId = commandStartId,
        transitionGeneration = transitionGeneration,
    )
}

private fun RouterSmartPreparedStart.resolvedStart(): ResolvedVpnStart =
    ResolvedVpnStart(
        settings = settings,
        profileId = owner.profileId,
        protocolOptionId = owner.protocolOptionId,
        torOnly = false
    )

private fun FoxholeVpnService.preparedRouterStartCurrent(prepared: RouterSmartPreparedStart?): Boolean =
    prepared == null || container.connectionController.smartRouter.routerSmartQueuedCurrent(prepared.owner)

private suspend fun FoxholeVpnService.requireCurrentI2pLease(session: VpnSession, commandStartId: Int): Boolean {
    if (!isI2pEndpointLeaseCurrent(session)) {
        container.i2pdManager.markCarrierUnavailable()
        container.diagnosticsLogger.record(
            "i2pd",
            "native start refused: assembled I2P endpoint lease is stale",
        )
        fail(getString(R.string.status_child_component_degraded, "I2P"), commandStartId)
        return false
    }
    return true
}

private suspend fun FoxholeVpnService.resolveRequestedStart(profileId: Long, protocolOptionIdOverride: String?, commandStartId: Int, subscriptionRefreshPrepared: Boolean, protocolTestTrafficFreeze: Boolean, smartPrepared: RouterSmartPreparedStart?): ResolvedVpnStart? {
    if (runtimeInstanceStore.current()?.atomicPolicyUpdateActive == true) {
        if (smartPrepared != null) return null
        fail(getString(R.string.guard_atomic_update_failed), commandStartId)
        return null
    }
    if (!preparedRouterStartCurrent(smartPrepared)) return null
    return smartPrepared?.resolvedStart() ?: resolveVpnStartOrReject(
        requestedProfileId = profileId, protocolOptionId = protocolOptionIdOverride, commandStartId = commandStartId,
        subscriptionRefreshPrepared = subscriptionRefreshPrepared, protocolTestTrafficFreeze = protocolTestTrafficFreeze,
    )
}

private fun FoxholeVpnService.recordStrictRouteMode(settings: Settings) {
    if (settings.expert.strictRoute && !isSystemVpnLockdownActive()) {
        container.diagnosticsLogger.record(
            "connection",
            "strict route without Android VPN lockdown: tunnel carries everything, no system-level kill switch",
        )
    }
}

private suspend fun FoxholeVpnService.canStartWithPrivateDns(prepared: RouterSmartPreparedStart?, dns: PrivateDnsState, startId: Int): Boolean =
    prepared != null || validatePrivateDnsState(dns, startId)

private fun RuntimeHandoverPreparation.validationExclusion(previous: Long?): Pair<Long?, String?> {
    val validationExcludedVpnNetworkHandle =
        previous ?: previousVpnNetworkHandle
    val validationExcludedVpnInterfaceName =
        previousVpnInterfaceName.takeIf {
            previousVpnNetworkHandle == validationExcludedVpnNetworkHandle
        }
    return validationExcludedVpnNetworkHandle to validationExcludedVpnInterfaceName
}
