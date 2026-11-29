package com.foxhole.guard.router

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

internal class RouterTunnelControls(
    private val operations: RouterConnectedOperations,
    private val mutableState: MutableStateFlow<RouterControlState>,
    private val requireStopConnection: () -> Pair<RouterPanelApi, RouterPanelSession>,
    private val observeSmartServer: suspend (RouterControlSnapshot) -> Unit,
    private val refreshPackageStatus: suspend () -> Unit,
) {
    fun selectServer(id: String) {
        val current = mutableState.value
        if (!current.controlsAvailable || current.snapshot?.servers?.none { it.routerControlText("id") == id } != false) return
        mutableState.value = current.copy(selectedServerId = id)
    }

    suspend fun refreshRuntimeStatus() = operations.owned(indicateBusy = false) {
        if (mutableState.value.vpnChange == null) readRuntimeStatus(null)
    }

    private suspend fun RouterConnectedOperations.readRuntimeStatus(change: RouterVpnChange?) {
        val current = mutableState.value
        val previous = current.snapshot ?: return
        val sameControl = current.vpnChange === change && current.stage == RouterControlStage.CONNECTED &&
            current.preferences?.enabled == true
        if (!sameControl) return
        if (change == null && (current.updates.running || current.vpnServer.running)) return
        val connection = requireConnection(allowUpdates = true)
        val observed = provisioner.snapshot(connection.first, connection.second)
        checkOwner()
        if (observed.revision < previous.revision || mutableState.value.vpnChange !== change) return
        observeSmartServer(observed)
        checkOwner()
        publish(
            mutableState.value.copy(
                snapshot = observed,
                vpnStatusUnknown = false,
                error = current.error.takeUnless { current.vpnStatusUnknown && it == RouterWizardError.UNAVAILABLE },
                vpnChange = change?.takeUnless { it.confirmedBy(observed) }
            )
        )
    }

    suspend fun setVpn(enabled: Boolean) {
        val request = TunnelRequest(mutableState.value)
        try {
            dispatch(request, enabled)
            request.acknowledged?.let { observe(it) }
        } finally {
            retirePending(request.pending)
        }
    }

    private class TunnelRequest(val initial: RouterControlState) {
        fun matchesSelection(current: RouterControlState, enabled: Boolean): Boolean =
            current.selectedRouterId == initial.selectedRouterId && (!enabled || current.selectedServerId == initial.selectedServerId) &&
                (current.vpnChange == null || current.vpnChange === initial.vpnChange)

        var pending: RouterVpnChange? = null
        var acknowledged: RouterVpnChange? = null
    }

    private suspend fun dispatch(request: TunnelRequest, enabled: Boolean) {
        operations.owned {
            val current = mutableState.value
            if (!request.matchesSelection(current, enabled)) return@owned
            val before = current.snapshot ?: throw RouterApiFailure(RouterApiError.UNAVAILABLE)
            val target = if (enabled) current.selectedServerId ?: unsupportedRouterAction() else null
            if (current.alreadyRequested(before, target, enabled)) return@owned
            val connection = if (enabled) requireConnection() else requireStopConnection()
            val dispatch = RouterVpnChange(target, before.revision)
            request.pending = dispatch
            publish(current.copy(vpnChange = dispatch, vpnStatusUnknown = false))
            val ack = provisioner.setRunning(connection.first, connection.second, target, enabled)
            checkOwner()
            if (ack.revision < before.revision || ack.desiredServerId != target) {
                invalidRouterResponse()
            }
            val accepted = RouterVpnChange(target, ack.revision)
            request.pending = accepted
            request.acknowledged = accepted
            publish(
                mutableState.value.copy(
                    snapshot = ack,
                    vpnChange = accepted,
                    updates = if (enabled) {
                        mutableState.value.updates
                    } else {
                        mutableState.value.updates.copy(
                            plan = null
                        )
                    }
                )
            )
            if (!enabled && mutableState.value.updates.supported == true) {
                refreshPackageStatus()
            }
        }
    }

    private suspend fun observe(accepted: RouterVpnChange) {
        // Release the command mutex between observations so a confirmed START can be stopped.
        withTimeoutOrNull(16_000) {
            while (mutableState.value.vpnChange === accepted && mutableState.value.stage == RouterControlStage.CONNECTED &&
                mutableState.value.error == null
            ) {
                operations.owned(indicateBusy = false) { readRuntimeStatus(accepted) }
                if (mutableState.value.vpnChange === accepted) kotlinx.coroutines.delay(1000)
            }
        }
    }

    private fun retirePending(pending: RouterVpnChange?) {
        if (pending != null) {
            mutableState.update { current ->
                if (current.vpnChange !== pending) {
                    current
                } else {
                    current.copy(
                        vpnChange = null,
                        vpnStatusUnknown = true,
                        error = current.error ?: RouterWizardError.UNAVAILABLE,
                        revision = current.revision + 1
                    )
                }
            }
        }
    }
}
