package com.foxhole.guard.runtime

import android.net.Network
import com.foxhole.core.model.LocalProxyUpstream
import com.foxhole.core.model.Settings
import com.foxhole.core.model.VpnSession
import com.foxhole.core.runtime.I2pAttachment
import com.foxhole.core.runtime.I2pCarrierState
import com.foxhole.core.runtime.I2pCarrierStep
import com.foxhole.core.runtime.I2pTunnelTransition
import com.foxhole.core.runtime.I2pdState
import com.foxhole.core.runtime.i2pCarrierPlan
import com.foxhole.core.runtime.userEngaged
import com.foxhole.guard.diagnosticFailureLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal suspend fun FoxholeVpnService.applyI2pCarrierPlan(
    transition: I2pTunnelTransition,
    settings: Settings = container.settingsRepository.settings.value,
) {
    val process = container.i2pdManager.snapshot()
    val tunnelEndpoint = activeSession?.i2pEndpointGeneration
    if (transition == I2pTunnelTransition.TUNNEL_UP) {
        // Profile and Tor sessions activate the prepared child after authenticated TUN validation.
        if (tunnelEndpoint == null && process.state != I2pdState.IDLE) container.i2pdManager.stop()
        return
    }
    val steps = i2pCarrierPlan(
        settings = settings.i2p,
        state = I2pCarrierState(
            userEngaged = settings.i2p.userEngaged(),
            attachment = currentI2pAttachment(),
        ),
        transition = transition,
    )
    if (steps.isEmpty()) {
        return
    }
    steps.forEach { step -> applyI2pCarrierStep(step, settings) }
    container.diagnosticsLogger.recordStructured(
        "i2pd",
        "i2p carrier plan applied",
        "transition=$transition",
        "steps=${steps.joinToString(separator = "+")}",
    )
}

internal fun FoxholeVpnService.startProfileI2pAfterCarrierValidation(session: VpnSession, vpnNetwork: Network) {
    val endpointGeneration = session.i2pEndpointGeneration ?: return
    val runtimeGeneration = runtimeSupervisor.currentGeneration()
    val selectedRuntime = runtime
    val settings = container.settingsRepository.settings
    val upstream = validatedI2pdEgressUpstream(session, settings.value.i2p.allowOutsideTunnel)
    fun ownerCurrent() = i2pCarrierOwnerCurrent(
        session,
        vpnNetwork,
        selectedRuntime,
        runtimeGeneration,
        upstream,
        settings.value.i2p
    )

    scope.launch {
        try {
            val egress = selectedRuntime.acquireI2pdEgressProxy(upstream, ::ownerCurrent)
            if (egress == null) {
                if (ownerCurrent()) {
                    container.diagnosticsLogger.recordFailure(
                        "i2pd",
                        "protected I2P transport not available"
                    )
                }
                return@launch
            }
            if (upstream == LocalProxyUpstream.TOR && session.profileId != FoxholeVpnService.TOR_ONLY_PROFILE_ID &&
                session.appliedTorRoute?.bypassVpnTunnel == true
            ) {
                i2pdParallelEgressMonitor?.cancel()
                i2pdParallelEgressMonitor = scope.launch {
                    settings.first { !it.i2p.allowOutsideTunnel || !it.i2p.userEngaged() }
                    selectedRuntime.releaseI2pdEgressProxy(egress)
                    container.i2pdManager.stopTunnelUsing(egress)
                }
            }
            if (container.i2pdManager.startPreparedTunnel(endpointGeneration, egress, ::ownerCurrent) && ownerCurrent()) {
                startI2pdReadinessProbe(settings.value, session, vpnNetwork)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (ownerCurrent()) {
                container.diagnosticsLogger.recordFailure(
                    "i2pd",
                    "protected I2P transport start failed"
                )
            }
        }
    }
}

internal fun validatedI2pdEgressUpstream(session: VpnSession, allowOutsideTunnel: Boolean): LocalProxyUpstream =
    when {
        session.profileId == FoxholeVpnService.TOR_ONLY_PROFILE_ID -> LocalProxyUpstream.TOR
        session.torActive && session.appliedTorRoute?.let { !it.bypassVpnTunnel || allowOutsideTunnel } == true ->
            LocalProxyUpstream.TOR

        else -> LocalProxyUpstream.PROFILE
    }

internal fun FoxholeVpnService.currentI2pAttachment(): I2pAttachment {
    if (container.i2pdManager.snapshot().state != I2pdState.RUNNING) {
        return I2pAttachment.NONE
    }
    val session = activeSession ?: return I2pAttachment.DIRECT
    return if (session.profileId == FoxholeVpnService.LOCAL_GUARD_PROFILE_ID) {
        I2pAttachment.DIRECT
    } else {
        I2pAttachment.TUNNELLED
    }
}

private suspend fun FoxholeVpnService.applyI2pCarrierStep(
    step: I2pCarrierStep,
    settings: Settings,
) {
    when (step) {
        I2pCarrierStep.STOP -> container.i2pdManager.stop()
        I2pCarrierStep.START_DIRECT -> if (!settings.expert.firewallEnabled) startI2pCarrierOrRecord(settings) else Unit
        I2pCarrierStep.START_TUNNELLED -> Unit
    }
}

private suspend fun FoxholeVpnService.startI2pCarrierOrRecord(settings: Settings) {
    runCatching { container.i2pdManager.ensureStarted(settings.i2p) }
        .onFailure { error ->
            if (error is CancellationException) throw error
            container.diagnosticsLogger.recordFailure(
                "i2pd",
                "i2p carrier start failed: ${diagnosticFailureLabel(error)}",
            )
        }
}

private fun FoxholeVpnService.i2pCarrierOwnerCurrent(
    session: VpnSession,
    vpnNetwork: Network,
    selectedRuntime: com.foxhole.core.runtime.FoxholeRuntime,
    runtimeGeneration: Long,
    upstream: LocalProxyUpstream,
    currentI2p: com.foxhole.core.model.I2pSettings,
): Boolean =
    runtimeSupervisor.currentGeneration() == runtimeGeneration &&
        activeSession.matchesRuntimeValidationSession(session) &&
        runtimeInstanceStore.current() === selectedRuntime &&
        currentI2p.userEngaged() &&
        validatedI2pdEgressUpstream(session, currentI2p.allowOutsideTunnel) == upstream &&
        activeVpnNetworkHandle == vpnNetwork.networkHandle &&
        currentVpnNetworkOrNull()?.networkHandle == vpnNetwork.networkHandle
