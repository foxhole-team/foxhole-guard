package com.foxhole.guard.router

import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

internal class RouterControlPanelSession(
    private val transport: RouterWizardTransport,
    private val state: StateFlow<RouterControlState>,
    private val checkOwner: suspend () -> Unit,
) : AutoCloseable {
    private var api: RouterPanelApi? = null
    private var session: RouterPanelSession? = null
    val homeBound: Boolean get() = api?.homeVpnBound == true
    val connected: Boolean get() = api != null && session != null

    fun homeTransportError(): RouterWizardError? {
        val client = api?.takeIf { it.homeVpnBound } ?: return null
        return try {
            client.requireTransportCurrent()
            null
        } catch (_: RouterLocalNetworkPermissionRequired) {
            RouterWizardError.LOCAL_NETWORK_PERMISSION
        } catch (_: IOException) {
            RouterWizardError.HOME_VPN
        }
    }

    suspend fun open(
        saved: RouterPairing,
        preferences: RouterControlPreferences,
    ): Pair<RouterPanelApi, RouterPanelSession> {
        val client = transport.openManagement(saved, preferences)
        if (client.identity != saved.identity) {
            client.close()
            throw RouterApiFailure(RouterApiError.IDENTITY)
        }
        retainOwned(client, client::close) { api = it }
        val unlocked = client.unlockPairing(saved)
        retainOwned(unlocked, unlocked::close) { session = it }
        return client to unlocked
    }

    private suspend fun <T> retainOwned(resource: T, close: () -> Unit, attach: (T) -> Unit) {
        try {
            checkOwner()
            attach(resource)
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    fun requireStopConnection(): Pair<RouterPanelApi, RouterPanelSession> {
        val current = state.value
        if (!current.updates.running) return requireConnection()
        if (current.stage != RouterControlStage.CONNECTED || current.preferences?.enabled != true ||
            current.snapshot?.desiredServerId == null
        ) {
            throw RouterUpdateFailure(RouterUpdateFailureReason.BUSY)
        }
        return requireNotNull(api) to requireNotNull(session)
    }

    fun requireConnection(allowUpdates: Boolean = false): Pair<RouterPanelApi, RouterPanelSession> {
        if (!allowUpdates && state.value.updates.running) {
            throw RouterUpdateFailure(
                RouterUpdateFailureReason.BUSY
            )
        }
        if (!allowUpdates && (state.value.vpnServer.running || state.value.vpnServer.requiresRecovery)) {
            conflictingRouterState()
        }
        if (state.value.stage != RouterControlStage.CONNECTED || state.value.preferences?.enabled != true) {
            unsupportedRouterAction()
        }
        return requireNotNull(api) to requireNotNull(session)
    }

    override fun close() {
        session?.close()
        session = null
        api?.close()
        api = null
    }
}
