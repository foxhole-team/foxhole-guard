package com.foxhole.guard.router

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

internal enum class RouterSmartMonitorState { OFF, STARTING, ACTIVE, FAILED }

internal class RouterHomeReturnMonitor(
    private val scope: CoroutineScope,
    private val manager: ConnectivityManager,
    private val pairings: EncryptedRouterPairingStore,
    private val preferences: RouterControlPreferenceStore,
    connected: StateFlow<RouterConnectedProfile?>,
    private val currentProfile: () -> RouterConnectedProfile?,
    private val protection: RouterSocketProtection,
    private val access: () -> Unit,
    private val phone: RouterSmartPhone,
    private val canMonitor: () -> Boolean,
    private val startForeground: (Long) -> Unit,
    private val stopForeground: (Long) -> Unit
) {
    private class Paused(val owner: RouterSmartPause, handle: Long, hint: String?) {
        val wifi = RouterSmartWifiEvidence(handle, hint, SystemClock.elapsedRealtime())
        var manualOnly = false
    }
    private val operations = Mutex()
    private val epochs = AtomicLong()

    @Volatile private var requestedPairing: String? = null

    @Volatile private var attached: Long? = null

    @Volatile private var paused: Paused? = null

    @Volatile private var resuming: Paused? = null

    @Volatile private var lastHomeHandle: Long? = null
    private var manual = phone.manualGeneration()
    private var window = RouterSmartTransitionWindow()
    private val mutableStatus = MutableStateFlow(RouterSmartMonitorState.OFF)
    val status: StateFlow<RouterSmartMonitorState> = mutableStatus
    private val mutableActive = MutableStateFlow(false)
    private val mutableManualRequest = MutableStateFlow<String?>(null)
    val manualRequest: StateFlow<String?> = mutableManualRequest
    val active: StateFlow<Boolean> = mutableActive
    val isActive: Boolean get() = attached == epochs.get() && requestedPairing != null && canMonitor()
    fun isCurrent(epoch: Long): Boolean = epochs.get() == epoch && requestedPairing != null
    fun canAttach(epoch: Long): Boolean = isCurrent(epoch) && canMonitor()
    fun foregroundAttached(epoch: Long): Boolean {
        if (!canAttach(epoch)) return false
        attached = epoch
        mutableActive.value = true
        mutableStatus.value = RouterSmartMonitorState.ACTIVE
        return true
    }
    fun foregroundStopped(epoch: Long) {
        if (attached != epoch) return
        attached = null
        mutableActive.value = false
        mutableStatus.value = RouterSmartMonitorState.OFF
        clearPause()
    }
    fun foregroundStartFailed(epoch: Long) {
        if (!isCurrent(epoch)) return
        val id = requestedPairing
        requestedPairing = null
        attached = null
        val retired = epochs.incrementAndGet()
        mutableActive.value = false
        clearPause()
        mutableStatus.value = RouterSmartMonitorState.FAILED
        scope.launch {
            operations.withLock {
                if (epochs.get() == retired && id != null) {
                    val old = preferences.read(id)
                    if (old.homeAutodetection) preferences.save(old.copy(homeAutodetection = false))
                }
            }
        }
    }
    suspend fun setEnabled(enabled: Boolean) = operations.withLock {
        if (!enabled) {
            disable()
            return@withLock
        }
        val saved = pairings.read() ?: throw RouterHomeVpnRequired()
        try {
            val settings = preferences.read(saved.id)
            if (!saved.active || !routerSmartConsent(settings, saved.id) || !canMonitor()) throw RouterHomeVpnRequired()
            if (isActive && requestedPairing == saved.id) return@withLock
            clearPause()
            manual = phone.manualGeneration()
            window = RouterSmartTransitionWindow()
            requestedPairing = saved.id
            attached = null
            val epoch = epochs.incrementAndGet()
            mutableStatus.value = RouterSmartMonitorState.STARTING
            try { startForeground(epoch) } catch (failure: RuntimeException) {
                disable()
                throw failure
            }
        } finally { saved.clear() }
    }
    suspend fun disableFromService(epoch: Long) = operations.withLock {
        if (!isCurrent(epoch)) return@withLock
        val id = requestedPairing
        if (id != null) {
            val old = preferences.read(id)
            if (old.homeAutodetection) preferences.save(old.copy(homeAutodetection = false))
        }
        disable()
    }
    private fun disable() {
        val old = attached ?: epochs.get()
        requestedPairing = null
        attached = null
        epochs.incrementAndGet()
        mutableActive.value = false
        mutableStatus.value = RouterSmartMonitorState.OFF
        clearPause()
        try { stopForeground(old) } catch (
            _: RuntimeException
        ) { }
    }
    private fun clearPause() {
        mutableManualRequest.value = null
        val old = paused
        val starting = resuming
        paused = null
        resuming = null
        old?.let { phone.forget(it.owner) }
        starting?.takeIf { it != old }?.let { phone.forget(it.owner) }
    }

    init {
        scope.launch {
            combine(
                connected,
                pairings.changes,
                manager.routerNetworkChanges(),
                mutableActive,
                phone.changes
            ) { profile, _, _, _, _ -> profile }.collectLatest { profile ->
                if (attached != epochs.get() || requestedPairing == null) return@collectLatest
                while (attached == epochs.get() && requestedPairing != null) {
                    if (!pollHomeProfile(profile)) break
                }
            }
        }
    }
    private suspend fun pollHomeProfile(profile: RouterConnectedProfile?): Boolean {
        try {
            val epoch = epochs.get()
            if (!canMonitor() || !consentCurrent()) {
                operations.withLock { if (epochs.get() == epoch) disable() }
                return false
            }
            reconcilePhoneOwnership()
            observeActiveProfile(profile)
        } catch (timeout: TimeoutCancellationException) {
            if (!currentCoroutineContext().isActive) throw timeout
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { currentCoroutineContext().ensureActive() }
        delay(1000)
        return currentProfile() == profile
    }

    private fun reconcilePhoneOwnership() {
        val generation = phone.manualGeneration()
        if (generation != manual) {
            clearPause()
            manual = generation
            window.manualAction()
        }
        resuming?.let {
            if (phone.recoverFailedStart(it.owner)) {
                it.manualOnly = true
                paused = it
                resuming = null
            } else if (!phone.trackingStart(it.owner)) {
                phone.forget(it.owner)
                resuming = null
            }
        }
    }

    private suspend fun observeActiveProfile(profile: RouterConnectedProfile?) {
        val owner = paused
        if (owner != null) {
            operations.withLock { if (paused === owner) tryResume(owner) }
        } else if (profile != null && currentProfile() == profile && window.permitsPause()) {
            withTimeout(5000) { returnHome(profile, pairings.changes.value, epochs.get()) }
        } else {
            window.observe(manager.classifySmartNetwork(lastHomeHandle, currentProfile), SystemClock.elapsedRealtime())
        }
    }

    private suspend fun consentCurrent(): Boolean {
        val saved = pairings.read() ?: return false
        return try {
            saved.active && requestedPairing == saved.id && routerSmartConsent(preferences.read(saved.id), saved.id)
        } finally { saved.clear() }
    }
    private suspend fun returnHome(profile: RouterConnectedProfile, revision: Long, epoch: Long) {
        val origin = pairings.trustedProfile(profile.id, profile.configSha256) ?: return
        val saved = pairings.read() ?: return
        try {
            val settings = preferences.read(saved.id)
            if (!isCurrent(epoch) || !routerSmartConsent(settings, saved.id)) return
            if (requestedPairing != saved.id || !origin.belongsTo(saved)) return
            fun fence() {
                access()
                requireCurrentRoute(epoch, profile, revision)
            }
            fence()
            val local = RouterWifiConnection.select(manager, saved.identity.endpoint, protection, ::fence)
            withPairingSession(local, saved) { api, session ->
                val provisioner =
                    RouterHttpProvisioner(localAddress = {
                        local.requireCurrent()
                        requireNotNull(local.localAddress.hostAddress)
                    })
                val snapshot = provisioner.snapshot(api, session)
                if (routerVpnServerEnabled(snapshot) != true) return@withPairingSession
                val status = provisioner.phoneStatus(api, session, saved.id)
                if (preferences.read(saved.id) != settings || pairings.trustedProfile(profile.id, profile.configSha256) != origin ||
                    !routerHomeReturnAllowed(profile, currentProfile(), origin, saved, settings, status.proof, SystemClock.elapsedRealtime())
                ) {
                    return@withPairingSession
                }
                if (!manager.routerActiveUsesWifi(local.network, profile)) return@withPairingSession
                local.requireCurrent()
                fence()
                val receipt = phone.pause(profile, local, requireNotNull(status.proof).verifiedAtElapsedMs, revision, saved.id) ?: return@withPairingSession
                lastHomeHandle = local.network.networkHandle
                paused = Paused(receipt, local.network.networkHandle, routerWifiHint(manager, saved, local.network))
                window = RouterSmartTransitionWindow()
            }
        } finally { saved.clear() }
    }
    private fun requireCurrentRoute(epoch: Long, profile: RouterConnectedProfile, revision: Long) {
        if (!isActive || !isCurrent(epoch)) throw RouterHomeVpnRequired()
        val sameRoute = currentProfile() == profile && pairings.changes.value == revision
        if (!sameRoute || phone.manualGeneration() != manual) throw RouterHomeVpnRequired()
    }

    fun canRequestManual(epoch: Long, token: String): Boolean {
        val value = paused ?: return false
        if (!isCurrent(epoch) || mutableManualRequest.value != token || value.owner.token != token) return false
        if (phone.manualGeneration() != manual || !phone.isCurrent(value.owner)) return false
        val local = phone.localFirewallHandle(value.owner)
        if (manager.allNetworks.any {
                it.networkHandle != local &&
                    manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        ) {
            return false
        }
        val physical = manager.routerPhysicalNetwork(local) ?: return false
        return when (manager.routerInternetTransport(physical)) {
            RouterSmartNetwork.CELLULAR -> true
            RouterSmartNetwork.OTHER_WIFI -> value.wifi.mayPromptOn(physical.networkHandle)
            else -> false
        }
    }

    suspend fun manualReconnect(epoch: Long, token: String) = operations.withLock {
        val value = paused ?: return@withLock
        if (canRequestManual(epoch, token)) {
            tryResume(value, manualClick = true)
        }
    }

    private data class ResumeNetwork(val physical: Network, val firewall: Long?)

    private data class AwayEvidence(
        val classification: RouterSmartNetwork,
        val unidentifiedWifi: Boolean,
        val sampledAt: Long,
    )

    private suspend fun tryResume(value: Paused, manualClick: Boolean = false) {
        val network = resumeNetwork(value) ?: return
        val saved = pairings.read() ?: run {
            clearPause()
            return
        }
        try {
            resumeOnNetwork(value, manualClick, network, saved)
        } finally {
            saved.clear()
        }
    }

    private fun resumeNetwork(value: Paused): ResumeNetwork? {
        val owner = value.owner
        if (paused !== value || !phone.isCurrent(owner) || phone.manualGeneration() != manual) {
            clearPause()
            return null
        }
        val firewall = phone.localFirewallHandle(owner)
        val foreign = manager.allNetworks.any {
            it.networkHandle != owner.profile.networkHandle && it.networkHandle != firewall &&
                manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
        if (foreign) {
            mutableManualRequest.value = null
            if (!phone.expectsLocalFirewall(owner)) clearPause()
            return null
        }
        val physical = manager.routerPhysicalNetwork(firewall) ?: run {
            mutableManualRequest.value = null
            window.observe(RouterSmartNetwork.UNKNOWN, SystemClock.elapsedRealtime())
            return null
        }
        return ResumeNetwork(physical, firewall)
    }

    private suspend fun resumeOnNetwork(value: Paused, manualClick: Boolean, network: ResumeNetwork, saved: RouterPairing) {
        val owner = value.owner
        val settings = preferences.read(saved.id)
        val origin = pairings.trustedProfile(owner.profile.id, owner.profile.configSha256)
        val revision = pairings.changes.value
        val evidence = classifyAwayNetwork(value, manualClick, network, saved, settings, revision) ?: return
        val currentAuth = { ownsResume(value, revision) }
        if (!routerSmartResumeAllowed(
                owner,
                origin,
                saved,
                settings,
                evidence.classification,
                true,
                currentAuth(),
                false
            )
        ) {
            clearPause()
            return
        }
        if (manager.routerPhysicalNetwork(network.firewall) != network.physical) {
            mutableManualRequest.value = null
            return
        }
        val autoWindow = window.observe(evidence.classification, evidence.sampledAt)
        when {
            manualClick -> reconnectManually(value, revision, currentAuth, network.physical)
            value.manualOnly -> mutableManualRequest.value = owner.token
            else -> {
                val decision = routerSmartReconnect(
                    evidence.classification,
                    evidence.unidentifiedWifi,
                    network.firewall != null,
                    autoWindow,
                    phone.isIdle()
                )
                when (decision) {
                    RouterSmartReconnect.WAIT -> mutableManualRequest.value = null
                    RouterSmartReconnect.MANUAL -> mutableManualRequest.value = owner.token
                    RouterSmartReconnect.AUTOMATIC -> if (!manager.routerHasActiveVpn()) {
                        resumeAutomatically(value, revision, network.physical, currentAuth)
                    }
                }
            }
        }
    }

    private fun ownsResume(value: Paused, revision: Long): Boolean =
        isActive && requestedPairing == value.owner.pairingId && phone.manualGeneration() == manual &&
            pairings.changes.value == revision && (paused === value || resuming === value) && phone.isCurrent(value.owner)

    private suspend fun classifyAwayNetwork(
        value: Paused,
        manualClick: Boolean,
        network: ResumeNetwork,
        saved: RouterPairing,
        settings: RouterControlPreferences,
        revision: Long,
    ): AwayEvidence? {
        var classification = manager.routerInternetTransport(network.physical)
        val now = SystemClock.elapsedRealtime()
        var unidentifiedWifi = false
        if (classification == RouterSmartNetwork.OTHER_WIFI) {
            val hint = routerWifiHint(manager, saved, network.physical)
            val handle = network.physical.networkHandle
            var evidence = value.wifi.state(handle, hint, now, force = manualClick)
            if (evidence == RouterSmartWifiState.PROBE) {
                val authenticated = manager.verifiesPairing(network.physical, saved, protection, access)
                if (paused !== value || manager.routerPhysicalNetwork(network.firewall) != network.physical || pairings.changes.value != revision) return null
                evidence = value.wifi.result(handle, hint, SystemClock.elapsedRealtime(), authenticated)
            }
            when (evidence) {
                RouterSmartWifiState.HOME -> {
                    lastHomeHandle = handle
                    classification = RouterSmartNetwork.HOME_WIFI
                }
                RouterSmartWifiState.GRACE, RouterSmartWifiState.PROBE -> {
                    mutableManualRequest.value = null
                    return null
                }
                RouterSmartWifiState.UNVERIFIED -> {
                    unidentifiedWifi = routerSmartUncertainWifi(value.wifi.homeHint, hint, settings.homeWifiHashes)
                }
            }
        }
        if (!classification.isAway) {
            mutableManualRequest.value = null
            window.observe(classification, now)
            return null
        }
        return AwayEvidence(classification, unidentifiedWifi, now)
    }

    private suspend fun reconnectManually(
        value: Paused,
        revision: Long,
        currentAuth: () -> Boolean,
        physical: Network
    ) {
        val owner = value.owner
        if (mutableManualRequest.value != owner.token || !currentAuth()) return
        val connected = phone.manualConnect(owner, revision) {
            currentAuth() && manager.routerPhysicalNetwork(phone.localFirewallHandle(owner)) == physical
        }
        if (connected) {
            mutableManualRequest.value = null
            if (paused === value) paused = null
        }
    }

    private suspend fun resumeAutomatically(value: Paused, revision: Long, physical: Network, currentAuth: () -> Boolean) {
        val owner = value.owner
        resuming = value
        if (phone.resume(owner, revision, physical.networkHandle, currentAuth)) {
            if (paused === value) paused = null
            mutableManualRequest.value = null
            manual = phone.manualGeneration()
        } else {
            if (resuming === value) resuming = null
            if (phone.isCurrent(owner)) {
                value.manualOnly = true
                mutableManualRequest.value = owner.token
            }
        }
    }
}

private fun RouterTrustedProfile.belongsTo(pairing: RouterPairing): Boolean =
    marker.pairingId == pairing.id && certificateSha256 == pairing.identity.certificateSha256

private suspend inline fun <T> withPairingSession(
    local: RouterWifiConnection,
    saved: RouterPairing,
    action: (RouterPanelApi, RouterPanelSession) -> T,
): T {
    val api = RouterPanelApi.forWifi(local, saved.identity)
    try {
        val session = api.unlockPairing(saved)
        try {
            return action(api, session)
        } finally {
            session.close()
        }
    } finally {
        api.close()
    }
}

private fun ConnectivityManager.classifySmartNetwork(homeHandle: Long?, currentProfile: () -> RouterConnectedProfile?): RouterSmartNetwork {
    val physical = routerPhysicalNetwork(currentProfile()?.networkHandle) ?: return RouterSmartNetwork.UNKNOWN
    val transport = routerInternetTransport(physical)
    return if (transport == RouterSmartNetwork.OTHER_WIFI && physical.networkHandle == homeHandle) {
        RouterSmartNetwork.HOME_WIFI
    } else {
        transport
    }
}

private suspend fun ConnectivityManager.verifiesPairing(network: Network, saved: RouterPairing, protection: RouterSocketProtection, access: () -> Unit): Boolean = try {
    withTimeoutOrNull(2000) {
        val local = RouterWifiConnection.select(this@verifiesPairing, saved.identity.endpoint, protection, access)
        if (local.network != network) return@withTimeoutOrNull false
        withPairingSession(local, saved) { _, _ ->
            local.requireCurrent()
            true
        }
    } == true
} catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { false }
