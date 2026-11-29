package com.foxhole.guard.runtime

import android.net.Network
import android.net.NetworkCapabilities
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.Settings
import com.foxhole.core.model.TrafficMode
import com.foxhole.core.model.VpnSession
import com.foxhole.core.runtime.NativeRuntimeSnapshot
import com.foxhole.core.runtime.RuntimeSupervisor
import com.foxhole.guard.core.data.getSession
import kotlinx.coroutines.Dispatchers

internal class GuardRouterSmartSession(
    private val connection: FoxholeConnectionController,
    private val lifecycle: FoxholeConnectionLifecycle,
    private val runtimeSupervisor: RuntimeSupervisor,
) {
    internal fun routerSmartManualGeneration(): Long = lifecycle.routerSmartManualGeneration()

    @Volatile private var routerSmartState: RouterSmartGuardState? = null

    @Volatile private var routerSmartCompletedStart: RouterSmartGuardState? = null
    private val routerSmartProfileAccess by lazy {
        com.foxhole.guard.router.GuardRouterRepositoryProfileAccess(
            connection.profileRepository
        )
    }

    internal fun routerSmartPauseCurrent(value: com.foxhole.guard.router.RouterSmartPause): Boolean {
        val owned = routerSmartState ?: return false
        val wanted = owned.ownedGeneration
        return owned.pause == value && lifecycle.routerRequestGeneration() == wanted &&
            connection.profileRepository.routerSmartSelectionGeneration() == owned.selectionGeneration &&
            routerSmartPausableProfile(connection.settingsRepository.settings.value, owned.session) &&
            connection.runtimeConfigAssembler.runtimeSettingsEquivalent(owned.settings, connection.settingsRepository.settings.value)
    }
    internal fun routerSmartIdle(): Boolean {
        val native = connection.runtimeInstanceStore.nativeSnapshot()
        return connection.snapshot.value.state == ConnectionState.IDLE && !native.hasEngineHandle &&
            !native.hasTunFileDescriptor && !native.cleanupDraining && !connection.hasActiveVpnNetwork()
    }
    internal fun pauseRouterSmartIfCurrent(
        expected: com.foxhole.guard.router.RouterConnectedProfile,
        local: com.foxhole.guard.router.RouterWifiConnection,
        verifiedAt: Long,
        authorityRevision: Long,
        pairingId: String
    ): com.foxhole.guard.router.RouterSmartPause? {
        val source = connection.capturePauseSource(runtimeSupervisor, expected) ?: return null
        val current = source.current
        val session = source.session
        val settings = source.settings
        val material = source.material
        val request = lifecycle.routerRequestGeneration()
        val native = connection.pauseGeneration(expected) ?: return null
        val token = java.util.UUID.randomUUID().toString()
        val pause = com.foxhole.guard.router.RouterSmartPause(expected, pairingId, token)
        val stop = RouterOwnedDisconnect(
            requireNotNull(current.profileId), current.protocolOptionId, native,
            expected.networkHandle, request, local.network.networkHandle, local.endpoint.address, local.endpoint.port,
            verifiedAt, authorityRevision, token
        )
        val value =
            RouterSmartGuardState(
                pause,
                stop,
                settings,
                session,
                material,
                connection.profileRepository.routerSmartSelectionGeneration()
            )
        if (lifecycle.routerRequestGeneration() != request) return null
        routerSmartCompletedStart = null
        routerSmartState = value
        FoxholeConnectionServiceContract.requestRouterOwnedDisconnect(connection.context, stop)
        return pause
    }
    private suspend fun smartProfileCurrent(value: RouterSmartGuardState): Boolean {
        val capture = try {
            routerSmartProfileAccess.captureOption(
                value.stop.profileId,
                value.stop.protocolOptionId
            )
        } catch (
            cancelled: kotlinx.coroutines.CancellationException
        ) { throw cancelled } catch (_: Exception) { return false }
        if (capture.materialGeneration != value.materialGeneration ||
            com.foxhole.guard.router.routerProfileDigest(capture.rawConfig) != value.pause.profile.configSha256 ||
            !routerSmartProfileAccess.isCurrent(capture)
        ) {
            return false
        }
        val active = connection.profileRepository.mutationCoordinator.readCommitted {
            connection.profileRepository.dao.getActiveProfile()?.id
        }
        return active == value.stop.profileId && connection.profileRepository.routerSmartSelectionGeneration() == value.selectionGeneration
    }
    internal suspend fun acknowledgeRouterSmartPause(
        owner: RouterOwnedDisconnect,
        session: VpnSession?,
        settings: Settings
    ): Boolean {
        val value = routerSmartState ?: return false
        val applied = session ?: return false
        if (value.stop != owner || applied.correlationId != value.session.correlationId || applied.runtimeConfigFingerprint != value.session.runtimeConfigFingerprint) return false
        if (!routerSmartPausableProfile(settings, applied) || !connection.runtimeConfigAssembler.runtimeSettingsEquivalent(value.settings, settings)) return false
        if (!smartProfileCurrent(value) || !routerSmartPauseCurrent(value.pause)) return false
        return true
    }
    internal fun acknowledgeRouterSmartPauseNow(owner: RouterOwnedDisconnect): Boolean {
        val value = routerSmartState?.takeIf { it.stop == owner } ?: return false
        if (!routerSmartPauseCurrent(value.pause)) return false
        value.acknowledged = true
        return true
    }
    internal fun routerSmartExpectsFirewall(value: com.foxhole.guard.router.RouterSmartPause): Boolean =
        routerSmartState?.let { it.pause == value && it.settings.expert.firewallEnabled } == true

    internal fun routerSmartFirewallHandle(value: com.foxhole.guard.router.RouterSmartPause): Long? {
        val owned = routerSmartState?.takeIf {
            it.pause == value && it.acknowledged && it.settings.expert.firewallEnabled
        } ?: return null
        val runtime = runtimeSupervisor.ownership.value
        if (runtime.activeSession != null || runtime.activeLocalGuardMode != com.foxhole.core.runtime.LocalGuardMode.FIREWALL) return null
        if (connection.snapshot.value.profileId != com.foxhole.core.model.LOCAL_GUARD_PROFILE_ID || !routerSmartPauseCurrent(owned.pause)) return null
        return connection.currentVpnNetworkHandle()
    }
    private fun routerSmartAwayNetwork(handle: Long?): android.net.Network? {
        val network = connection.connectivityManager.activeNetwork ?: return null
        if (handle == null || handle != network.networkHandle) return null
        val caps = connection.connectivityManager.getNetworkCapabilities(network) ?: return null
        if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return null
        if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) || connection.hasActiveVpnNetwork()) return null
        return network
    }
    internal fun trackingRouterSmartStart(pause: com.foxhole.guard.router.RouterSmartPause): Boolean {
        val value = (routerSmartState ?: routerSmartCompletedStart)?.takeIf { it.pause == pause } ?: return false
        val reserved = value.retryGeneration ?: value.queued?.requestGeneration ?: return false
        return lifecycle.routerRequestGeneration() == reserved &&
            connection.profileRepository.routerSmartSelectionGeneration() == value.selectionGeneration &&
            connection.snapshot.value.state != ConnectionState.CONNECTED
    }
    internal fun recoverFailedRouterSmartStart(pause: com.foxhole.guard.router.RouterSmartPause): Boolean {
        val value = (routerSmartState ?: routerSmartCompletedStart)?.takeIf { it.pause == pause } ?: return false
        val reserved = value.retryGeneration ?: value.queued?.requestGeneration ?: return false
        val explicitlyRefused = value.retryGeneration != null
        val native = connection.runtimeInstanceStore.nativeSnapshot()
        if ((!explicitlyRefused && connection.snapshot.value.state != ConnectionState.ERROR)) return false
        if (native.hasEngineHandle || native.hasTunFileDescriptor || native.cleanupDraining) return false
        if (lifecycle.routerRequestGeneration() != reserved || connection.profileRepository.routerSmartSelectionGeneration() != value.selectionGeneration || connection.hasActiveVpnNetwork()) return false
        routerSmartState = value
        routerSmartCompletedStart = null
        return true
    }
    internal suspend fun manualConnectRouterSmart(
        value: com.foxhole.guard.router.RouterSmartPause,
        revision: Long,
        stillAllowed: () -> Boolean
    ): Boolean {
        val owned = routerSmartState?.takeIf { it.pause == value && it.acknowledged } ?: return false
        val native = connection.runtimeInstanceStore.nativeSnapshot()
        val current = connection.snapshot.value
        val refusedBeforeTun = refusedBeforeTunnel(owned, current)
        val failed = hasFailedSmartStart(current, refusedBeforeTun, native)
        if (!smartProfileCurrent(owned) || !routerSmartPauseCurrent(value)) return false
        if (!routerSmartIdle() && routerSmartFirewallHandle(value) == null && !failed) return false
        if (!stillAllowed()) return false
        return lifecycle.connectFromRouterNotification(
            owned.stop.profileId,
            owned.stop.protocolOptionId,
            owned.ownedGeneration
        ) {
            smartProfileCurrent(owned) && connection.runtimeConfigAssembler.runtimeSettingsEquivalent(owned.settings, connection.settingsRepository.settings.value) &&
                com.foxhole.guard.router.EncryptedRouterPairingStore(connection.context).startRevision == revision &&
                !connection.connectivityManager.allNetworks.any { n ->
                    connection.connectivityManager.getNetworkCapabilities(n)?.let {
                        it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) && n != connection.currentVpnNetwork()
                    } == true
                }
        }
    }

    private fun refusedBeforeTunnel(owned: RouterSmartGuardState, current: ConnectionSnapshot): Boolean =
        owned.retryGeneration != null && current.state in setOf(ConnectionState.IDLE, ConnectionState.CONNECTING) &&
            (current.profileId == null || current.profileId == owned.stop.profileId && current.protocolOptionId == owned.stop.protocolOptionId)

    private fun hasFailedSmartStart(
        current: ConnectionSnapshot,
        refusedBeforeTun: Boolean,
        native: NativeRuntimeSnapshot,
    ): Boolean =
        (current.state == ConnectionState.ERROR || refusedBeforeTun) && !native.hasEngineHandle &&
            !native.hasTunFileDescriptor && !native.cleanupDraining && !connection.hasActiveVpnNetwork()
    internal suspend fun resumeRouterSmart(
        value: com.foxhole.guard.router.RouterSmartPause,
        authorityRevision: Long,
        awayHandle: Long,
        stillAllowed: () -> Boolean
    ): Boolean {
        val owned = routerSmartState?.takeIf {
            it.pause == value && it.acknowledged && it.queued == null && it.retryGeneration == null
        } ?: return false
        if (!routerSmartPauseCurrent(value) || !routerSmartIdle() || routerSmartAwayNetwork(awayHandle) == null) return false
        if (!smartProfileCurrent(owned) || !stillAllowed()) return false
        val next = lifecycle.reserveRouterSmartStart(owned.stop.requestGeneration) ?: return false
        val command =
            RouterOwnedResume(value.token, owned.stop.profileId, owned.stop.protocolOptionId, next, authorityRevision)
        owned.awayHandle = awayHandle
        owned.queued = command
        owned.authority = stillAllowed
        if (!stillAllowed() || !FoxholeConnectionServiceContract.requestRouterOwnedConnect(connection.context, command)) {
            owned.rejectBeforeTun(command, lifecycle.routerRequestGeneration())
            return false
        }
        return true
    }
    internal fun routerSmartQueuedCurrent(owner: RouterOwnedResume): Boolean {
        val value = routerSmartState ?: return false
        return value.queued == owner && routerSmartPauseCurrent(value.pause) && value.authority?.invoke() == true &&
            routerSmartPreTunVacant(owner) &&
            routerSmartAwayNetwork(value.awayHandle) != null &&
            com.foxhole.guard.router.EncryptedRouterPairingStore(connection.context).startRevision == owner.authorityRevision
    }
    internal suspend fun prepareRouterSmartStart(owner: RouterOwnedResume): RouterSmartPreparedStart? {
        val value = routerSmartState?.takeIf { it.queued == owner && it.acknowledged } ?: return null
        if (!routerSmartIdle() || !routerSmartQueuedCurrent(owner) || !smartProfileCurrent(value)) return null
        val settings = connection.settingsRepository.current()
        if (!connection.runtimeConfigAssembler.runtimeSettingsEquivalent(value.settings, settings)) return null
        val dns = com.foxhole.core.runtime.PrivateDnsSettings.currentState(connection.context)
        val session = connection.profileRepository.getSession(
            owner.profileId,
            owner.protocolOptionId,
            privateDnsState = dns
        )
        if (!canPrepareSession(owner, settings, session, value, dns)) return null
        return RouterSmartPreparedStart(owner, settings, session, dns).also { value.prepared = it }
    }
    private suspend fun canPrepareSession(
        owner: RouterOwnedResume,
        settings: Settings,
        session: VpnSession,
        value: RouterSmartGuardState,
        dns: com.foxhole.core.runtime.PrivateDnsState,
    ): Boolean =
        routerSmartPausableProfile(settings, session) && session.runtimeConfigFingerprint == value.session.runtimeConfigFingerprint &&
            routerSmartQueuedCurrent(owner) && smartProfileCurrent(value) &&
            com.foxhole.core.runtime.PrivateDnsSettings.currentState(connection.context) == dns

    private fun routerSmartPreTunVacant(owner: RouterOwnedResume): Boolean {
        val native = connection.runtimeInstanceStore.nativeSnapshot()
        val ui = connection.snapshot.value
        return !native.hasEngineHandle && !native.hasTunFileDescriptor && !native.cleanupDraining &&
            ui.state in setOf(ConnectionState.IDLE, ConnectionState.CONNECTING) &&
            (ui.profileId == null || ui.profileId == owner.profileId && ui.protocolOptionId == owner.protocolOptionId)
    }
    internal fun establishRouterSmartTun(
        owner: RouterOwnedResume,
        establish: () -> android.os.ParcelFileDescriptor?
    ): android.os.ParcelFileDescriptor? =
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            connection.profileRepository.mutationCoordinator.readCommitted {
                val value = routerSmartState?.takeIf { it.queued == owner } ?: return@readCommitted null
                val entity = connection.profileRepository.dao.getById(owner.profileId) ?: return@readCommitted null
                val active = connection.profileRepository.dao.getActiveProfile()?.id
                if (!routerSmartResumeOwnerMatches(
                        owner, value.queued ?: return@readCommitted null,
                        lifecycle.routerRequestGeneration(), active, entity.secretRef, value.materialGeneration,
                        connection.profileRepository.routerSmartSelectionGeneration(), value.selectionGeneration,
                        com.foxhole.guard.router.EncryptedRouterPairingStore(connection.context).startRevision,
                        routerSmartPreTunVacant(
                            owner
                        ),
                        routerSmartAwayNetwork(value.awayHandle) != null, connection.hasActiveVpnNetwork(), value.authority?.invoke() == true
                    )
                ) {
                    return@readCommitted null
                }
                if (!connection.runtimeConfigAssembler.runtimeSettingsEquivalent(value.settings, connection.settingsRepository.settings.value) ||
                    value.prepared?.privateDnsState != com.foxhole.core.runtime.PrivateDnsSettings.currentState(connection.context)
                ) {
                    return@readCommitted null
                }
                value.establishIfQueued(owner, establish)
            }
        }
    internal fun forgetRouterSmartPause(value: com.foxhole.guard.router.RouterSmartPause) {
        if (routerSmartState?.pause == value) routerSmartState = null
        if (routerSmartCompletedStart?.pause == value) routerSmartCompletedStart = null
    }
    internal fun consumeRouterSmartStart(owner: RouterOwnedResume) {
        val value = routerSmartState?.takeIf { it.queued == owner } ?: return
        if (value.rejectBeforeTun(owner, lifecycle.routerRequestGeneration())) return
        routerSmartCompletedStart = value
        routerSmartState = null
    }
}

private class RouterPauseSource(val current: ConnectionSnapshot, val session: VpnSession, val settings: Settings, val material: String)

private fun FoxholeConnectionController.capturePauseSource(runtimeSupervisor: RuntimeSupervisor, expected: com.foxhole.guard.router.RouterConnectedProfile): RouterPauseSource? {
    val current = snapshot.value
    val session = runtimeSupervisor.ownership.value.activeSession ?: return null
    val settings = settingsRepository.settings.value
    val material = expected.materialGeneration?.takeIf { it.isNotEmpty() } ?: return null
    if (!matchesPauseTarget(expected, settings, session, current)) return null
    return RouterPauseSource(current, session, settings, material)
}

private fun FoxholeConnectionController.matchesPauseTarget(
    expected: com.foxhole.guard.router.RouterConnectedProfile,
    settings: Settings,
    session: VpnSession,
    current: ConnectionSnapshot,
): Boolean =
    routerSmartPausableProfile(settings, session) && current.profileId?.toString() == expected.id &&
        current.state == ConnectionState.CONNECTED && current.trafficMode == TrafficMode.TUNNEL &&
        expected.networkHandle == currentVpnNetworkHandle()

private fun FoxholeConnectionController.pauseGeneration(expected: com.foxhole.guard.router.RouterConnectedProfile): Long? =
    routerProbeGeneration()?.takeIf { expected.connectionGeneration == "$it:${expected.networkHandle}" }
